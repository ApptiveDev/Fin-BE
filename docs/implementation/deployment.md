# 배포

| 브랜치 | 환경 | 서버 | Spring 프로필 |
| --- | --- | --- | --- |
| `main` | dev | GCP `login-test-488917` / `fin-be-tests` (`test-fin.duckdns.org`) | `dev,server` (Swagger 켜짐) |
| `release` | prod | GCP `y-fin-prod` / `fin-api` (`api.y-fin.com`), DB는 Cloud SQL | `server` |

`main`이나 `release`에 push되면 `.github/workflows/deploy.yml`이 돈다.

1. `ci`: `backend-ci.yml`(test, integrationTest)을 호출한다. 실패하면 여기서 멈춘다.
2. `build`: `bootJar` → `ghcr.io/apptivedev/fin-be:<커밋 SHA>` 이미지 푸시.
3. `deploy`: GCP에 OIDC로 인증하고, IAP 터널 SSH로 서버 `~/fin-be/`에 `deploy/` 파일과 `.env`를 복사한 뒤 `deploy/remote-deploy.sh`를 실행한다. nginx를 거쳐 `GET /api/categories`가 응답해야 성공이다.

운영 배포는 `main` → `release` PR로 한다. `release` 룰셋은 merge commit만 허용한다(`main`은 squash만). squash로 합치면 `release`에 `main`에 없는 커밋이 생겨 다음 PR부터 같은 변경이 다시 보이고 충돌하기 때문이다. `release`에만 있는 커밋은 만들지 않는다. 핫픽스도 `main`에 먼저 머지한 뒤 같은 방식으로 올린다. Fin-API도 같은 규칙이다. Fin-BE `release` 룰셋의 필수 체크(`Unit and integration tests`)는 PR에서만 돌므로, 브랜치를 처음 만들 때는 적용하지 않는다(`do_not_enforce_on_create`).

`docs/**`, `*.md`만 바뀐 push는 배포하지 않는다. 배포 파일을 바꾸는 PR에서는 이미지 빌드까지만 돈다. 수동 실행(`workflow_dispatch`)도 `main`·`release`에서만 배포한다.

## 서버 구성

`deploy/docker-compose.yml` (compose 프로젝트 이름 `fin-be` 고정)

- `nginx`: 80 → 443 리다이렉트, 443에서 backend로 프록시. `deploy/nginx/templates/default.conf.template`의 `${SERVER_NAME}`을 기동 시 치환한다. 인증서는 서버의 `/etc/letsencrypt/live/<SERVER_NAME>/`.
- `backend`: 위 이미지. Flyway가 기동 때 마이그레이션을 적용한다. 배포 때 DB를 초기화하지 않는다.
- `pdc-agent`: Grafana Cloud가 DB를 조회하는 통로. 토큰이 등록된 환경에서만 뜬다([운영 대시보드](monitoring.md)).
- `postgres`: 볼륨 `fin-be_postgres_data`. 포트는 서버 로컬(`127.0.0.1:5678`)에만 열고, 수집기(Fin-API)는 IAP SSH 터널로 접근한다.

prod는 `deploy/docker-compose.prod.yml`을 위에 덮어쓴다. 워크플로가 `.env`에 `COMPOSE_FILE`을 적으므로 서버에서 `docker compose` 명령을 그대로 쳐도 같은 구성이 쓰인다.

- `postgres`: DB 컨테이너 대신 Cloud SQL Auth Proxy(`fin-cloudsql-proxy`)를 같은 서비스 이름으로 띄운다. backend(`postgres:5432`), 수집기 터널(`127.0.0.1:5678`), `pdc-agent`가 dev와 같은 주소로 Cloud SQL에 닿는다. VM 서비스 계정으로 인증하고 VPC 내부 IP로만 연결한다.
- 인프라(VPC, VM, Cloud SQL, 서비스 계정, WIF)는 [Fin-Infra](https://github.com/ApptiveDev/Fin-Infra)의 Terraform이 관리한다.

컨테이너 로그는 컨테이너당 10MB × 3개까지만 남긴다. 배포가 성공하면 실행 중인 컨테이너가 쓰지 않는 이미지를 지운다(SHA 이미지가 배포마다 약 200MB씩 쌓이기 때문).

루트 `docker-compose.yml`은 로컬 개발 DB용이라 배포와 무관하다.

### dev 서버 메모리

dev 서버(e2-micro, RAM 954MB)에는 backend, postgres, nginx, Ops Agent가 함께 돈다. 메모리가 모자라 놀고 있던 JVM 페이지가 swap(pd-standard 디스크)으로 밀려나면, 그 뒤 첫 요청이 10초 넘게 걸린다(2026-11-30 측정, `/api/categories` 11.8초).

swap은 zram(메모리 압축)을 먼저 쓰고 디스크 swap은 예비로 둔다. 서버에 직접 설정한 것이라 배포와 무관하다.

- `apt install systemd-zram-generator` 후 `/etc/systemd/zram-generator.conf`:

  ```ini
  [zram0]
  zram-size = ram / 2
  compression-algorithm = zstd
  swap-priority = 100
  ```

- 설치 직후에는 기본값(lzo-rle)으로 먼저 올라오므로, 설정 파일을 만든 뒤 `sudo systemctl restart systemd-zram-setup@zram0`를 실행한다.
- 기존 `/swapfile`(2GB)은 우선순위 -2로 남긴다.
- 적용 후 14시간 놀린 뒤 첫 요청: 검색 2.8초, 은행 목록 0.7초. 두 번째 요청부터는 0.03~0.27초(2026-12-01).

backend JVM은 메모리를 덜 쓰는 OpenJ9(IBM Semeru)를 쓴다. 같은 jar를 1GB/2CPU 컨테이너에서 300라운드 부하를 준 뒤 잰 java RSS는 다음과 같다(로컬, 2026-12-01).

| JVM, 옵션 | RSS |
| --- | --- |
| Temurin `-Xms256m -Xmx256m` (이전) | 409MB |
| Temurin + SerialGC, C1만, 코드 캐시 32MB, `-Xss512k` | 330MB |
| OpenJ9 `-Xms256m -Xmx256m` | 315MB |
| OpenJ9 + 현재 `Dockerfile` 옵션 | 291MB (5분 idle 후 282MB) |

응답 시간 차이는 오차 범위였고, 기동은 1~3초 느려졌다.

- 공유 클래스 캐시(`-Xshareclasses`, AOT)는 쓰지 않는다. 기동이 약 1초 빨라지지만, 캐시를 처음 채우는 기동은 10초 더 걸린다. fat jar가 배포마다 바뀌므로 매번 다시 채울 것으로 보고, 이를 피하려면 jar를 풀어 라이브러리를 분리하거나 이미지 빌드 때 캐시를 미리 채워야 한다.
- HotSpot 전용 `-XX` 옵션은 OpenJ9에서 효과가 없다. JVM 보안 공지는 IBM Semeru 기준으로 확인한다. 예를 들어 Java4Shell(CVE-2026-114938)은 HotSpot의 Base64 intrinsic 문제라 OpenJ9에는 해당하지 않는다.

## GitHub Environment

Fin-BE 레포의 Environment `dev`, `prod`에 둔다.

| 종류 | 이름 | 내용 |
| --- | --- | --- |
| var | `GCP_PROJECT` | GCP 프로젝트 ID |
| var | `GCP_WIF_PROVIDER` | `projects/<번호>/locations/global/workloadIdentityPools/github/providers/github` |
| var | `GCP_SERVICE_ACCOUNT` | `github-deployer@<프로젝트>.iam.gserviceaccount.com` |
| var | `GCE_INSTANCE`, `GCE_ZONE` | VM 이름, 존 |
| var | `SERVER_NAME` | 도메인. nginx `server_name`과 인증서 경로에 쓴다 |
| var | `FRONTEND_URL` | 프론트 주소. 쉼표로 여러 개(예: dev는 `https://fin-fe-test-phi.vercel.app,http://localhost:5173`). 모두 CORS 허용, OAuth 로그인 후에는 로그인을 시작한 주소로, 알 수 없으면 첫 주소로 리다이렉트 |
| var | `FRONTEND_BASE_URL` | 이메일 인증 후 이동할 프론트 주소(하나) |
| secret | `POSTGRES_PASSWORD` | DB 비밀번호 |
| secret | `JWT_SECRET`, `GOOGLE_CLIENT_ID/SECRET`, `KAKAO_CLIENT_ID/SECRET` | 앱 시크릿 |
| secret | `RESEND_API_KEY` | Resend 메일 발송 키. Environment마다 따로 발급 |
| secret | `UNSUBSCRIBE_SIGNING_SECRET` | 수신거부 링크 서명 키(`openssl rand -base64 32`). Environment마다 다른 값 |
| var | `POSTGRES_USER` | DB 사용자. 없으면 `user`(dev). prod는 `fin_backend` |
| var | `CLOUD_SQL_INSTANCE` | prod만. Cloud SQL 연결 이름(`<프로젝트>:<리전>:<인스턴스>`, Fin-Infra의 `sql_connection_name`) |
| var | `MAIL_FROM`, `EMAIL_LOGO_URL` | 메일 발신자와 로고 주소. 없으면 `application.yml`과 같은 기본값. prod 로고는 `https://www.y-fin.com/email/logo.png` |

배포 job은 `.env`를 쓰기 전에 필수 값(도메인, 프론트 주소, DB 비밀번호, JWT, OAuth, 메일 셋, prod는 `POSTGRES_USER`와 `CLOUD_SQL_INSTANCE`까지)이 비었는지 확인하고, 비었으면 서버를 건드리지 않고 실패한다.

운영 대시보드용 값(`METRICS_TOKEN`, `GRAFANA_*`)은 [운영 대시보드](monitoring.md#github-environment-값)에 따로 적었다. 없어도 배포된다.

메일 변수 셋(`FRONTEND_BASE_URL`, `RESEND_API_KEY`, `UNSUBSCRIBE_SIGNING_SECRET`)은 등록하지 않아도 앱이 떠서 배포 health check를 통과한다. 빈 값이 넘어가면 `application.yml` 기본값도 쓰이지 않으므로, 발송이 실패하고 인증 후 이동 주소가 깨진다. Environment를 새로 만들면 셋 다 등록한다.

메일 링크의 백엔드 주소(`APP_BASE_URL`)는 따로 두지 않고 `deploy/docker-compose.yml`에서 `https://<SERVER_NAME>`으로 만든다.

OAuth 콘솔(Google, Kakao)에는 `https://<SERVER_NAME>/login/oauth2/code/{google,kakao}`가 리다이렉트 URI로 등록돼 있어야 한다.

## GCP 1회 설정

GitHub Actions는 서비스 계정 키 없이 Workload Identity Federation(OIDC)으로 인증하고, VM에는 OS Login + IAP 터널로 SSH 한다. 공개 SSH 포트를 열 필요가 없다.

```bash
P=login-test-488917; PN=$(gcloud projects describe $P --format='value(projectNumber)')
SA=github-deployer@$P.iam.gserviceaccount.com
gcloud services enable iam.googleapis.com iamcredentials.googleapis.com sts.googleapis.com iap.googleapis.com --project $P

# GitHub OIDC 신뢰. ApptiveDev 조직 레포만 받는다.
gcloud iam workload-identity-pools create github --location=global --project $P
gcloud iam workload-identity-pools providers create-oidc github --location=global --workload-identity-pool=github --project $P \
  --issuer-uri=https://token.actions.githubusercontent.com \
  --attribute-mapping="google.subject=assertion.sub,attribute.repository=assertion.repository,attribute.repository_owner=assertion.repository_owner" \
  --attribute-condition="assertion.repository_owner=='ApptiveDev'"

# 배포용 서비스 계정. IAP 터널·VM 조회는 프로젝트, OS Login(sudo)은 배포 대상 VM에만 준다.
gcloud iam service-accounts create github-deployer --project $P
for r in roles/iap.tunnelResourceAccessor roles/compute.viewer; do
  gcloud projects add-iam-policy-binding $P --member=serviceAccount:$SA --role=$r --condition=None; done
gcloud compute instances add-iam-policy-binding <VM> --zone=<ZONE> --project $P \
  --member=serviceAccount:$SA --role=roles/compute.osAdminLogin
gcloud iam service-accounts add-iam-policy-binding $PN-compute@developer.gserviceaccount.com --project $P \
  --member=serviceAccount:$SA --role=roles/iam.serviceAccountUser

# Fin-BE(배포)와 Fin-API(수집)만 이 계정을 쓸 수 있다.
for repo in Fin-BE Fin-API; do
  gcloud iam service-accounts add-iam-policy-binding $SA --project $P --role=roles/iam.workloadIdentityUser \
    --member="principalSet://iam.googleapis.com/projects/$PN/locations/global/workloadIdentityPools/github/attribute.repository/ApptiveDev/$repo"; done

# SSH는 IAP 대역에서, iap-ssh 태그가 붙은 VM으로만
gcloud compute instances add-tags <VM> --zone=<ZONE> --project $P --tags=iap-ssh
gcloud compute firewall-rules create allow-ssh-from-iap --project $P --network=default \
  --direction=INGRESS --allow=tcp:22 --source-ranges=35.235.240.0/20 --target-tags=iap-ssh
# 도메인이 가리키는 IP가 VM 재시작으로 바뀌지 않게 현재 IP를 고정 IP로 전환
gcloud compute addresses create <이름> --addresses=<현재 외부 IP> --region=<REGION> --project $P
gcloud compute instances add-metadata <VM> --zone=<ZONE> --project $P --metadata=enable-oslogin=TRUE
```

GCP에는 AWS SSM Run Command처럼 VM이 바깥으로 연결해 명령을 받는 방식이 없어서, IAP 프록시 대역에서 22번으로 들어오는 규칙 하나는 필요하다. 공인 IP의 22번은 그 외 대역에 닫혀 있고, IAM(IAP)과 OS Login을 둘 다 통과해야 접속된다. 워크플로가 등록하는 SSH 키는 1시간 뒤 만료된다(`--ssh-key-expire-after=1h`).

OS Login을 켜면 메타데이터 SSH 키로는 접속할 수 없다. 사람도 `gcloud compute ssh <VM> --zone <ZONE> --tunnel-through-iap`로 접속한다. 배포는 서비스 계정의 OS Login 사용자 홈(`~/fin-be/`)에서 돈다.

## 새 서버 준비 (prod)

전환 순서는 [운영 배포 계획](prod-deployment-plan.md)을 따른다.

1. 인프라: Fin-Infra의 Terraform으로 만든다. VM에는 Docker, Compose, certbot이 `startup.sh`로 설치된다. 방화벽(80·443, 22는 IAP 대역만), OS Login, 배포 계정(`github-deploy`) 권한도 Terraform에 있다.
2. DB 계정: Cloud SQL에 `fin_backend`를 만들고(비밀번호는 state에 남지 않게 Terraform 밖에서) Environment `prod`의 `POSTGRES_PASSWORD`에 넣는다.
3. 인증서: DNS가 VM 고정 IP를 가리키는지 확인한 뒤, nginx가 뜨기 전에 80 포트로 처음 발급한다.

   ```bash
   sudo certbot certonly --standalone -d api.y-fin.com --agree-tos -m <연락 메일> --no-eff-email
   ```

   이어서 갱신을 webroot 방식으로 바꾼다. standalone 갱신은 nginx가 80 포트를 잡고 있으면 실패하기 때문이다. 아직 nginx가 없으므로 `/var/www/certbot`을 내보내는 임시 서버를 띄워 검증하고 내린다. 갱신은 certbot 패키지의 systemd 타이머가 돌리고, 갱신되면 nginx가 인증서를 다시 읽는다.

   ```bash
   sudo mkdir -p /var/www/certbot
   sudo python3 -m http.server 80 --directory /var/www/certbot &
   sudo certbot reconfigure --cert-name api.y-fin.com --webroot -w /var/www/certbot \
     --deploy-hook "docker exec fin-nginx nginx -s reload"
   sudo pkill -f "http.server 80"
   ```

4. Fin-BE Environment `prod`에 위 값을 등록하고 `main`의 커밋으로 `release` 브랜치를 만든다. 브랜치 생성 push로는 배포가 돌지 않았다(2026-12-31 첫 배포. `main`과 바뀐 파일이 없어 `paths-ignore`에 걸린 것으로 보인다). Actions에서 `Deploy`를 `release`로 수동 실행(`gh workflow run deploy.yml --ref release`)해 첫 배포를 낸다. Flyway가 빈 Cloud SQL에 스키마와 기준 데이터를 만든다.
5. 첫 배포 뒤 `sudo certbot renew --dry-run`으로 nginx를 거치는 갱신 경로를 확인한다.
6. 수집기도 돌리려면 Fin-API의 `prod` Environment와 `PROD_ENABLED` 변수를 설정한다. 수집 계정 `fin_collector`는 테이블 소유자가 아니라서 첫 배포로 테이블이 생긴 뒤 `deploy/collector-grants.sql`을 `fin_backend`로 적용해야 한다. 수집기가 쓰는 테이블만 열고 회원, 찜, 알림 테이블은 열지 않는다. 수집기가 쓰는 테이블이 바뀌면 파일을 고쳐 다시 적용한다. 서버에서는 Proxy가 연 `127.0.0.1:5678`로 붙는다.

   ```bash
   # 배포 계정 홈의 ~/fin-be/.env에서 fin_backend 비밀번호를 읽는다
   sudo bash -c 'set -a; . /home/<배포 계정>/fin-be/.env; export PGPASSWORD="$POSTGRES_PASSWORD";
     docker run --rm -i --network host -e PGPASSWORD postgres:16-alpine \
       psql -h 127.0.0.1 -p 5678 -U fin_backend -d database -v ON_ERROR_STOP=1' < collector-grants.sql
   ```

## 롤백

문제 커밋을 `main`(또는 `release`)에서 revert하면 일반 배포로 이전 코드가 나간다. 급할 때는 Actions에서 마지막으로 정상이던 커밋의 `Deploy` 실행을 다시 실행(re-run)한다. 재실행은 그 실행의 SHA로 배포하므로 GHCR에 남아 있는 이전 이미지를 받아 띄운다. 서버에는 배포가 끝날 때 실행 중인 이미지만 남기므로(디스크 용량 때문), 서버에서 `IMAGE_TAG`만 바꿔 `up -d`하려면 GHCR 패키지가 비공개라 `read:packages` 권한 토큰으로 `docker login ghcr.io`부터 해야 한다. 이미 적용된 Flyway 마이그레이션은 되돌리지 않으므로, 스키마를 바꾼 배포는 새 마이그레이션으로 고친다.

## 문제 확인

- Actions 로그의 `Deploy` 단계 끝에 헬스체크 실패 시 backend 로그 200줄이 찍힌다.
- 서버에서: `cd ~/fin-be && sudo docker compose ps`, `sudo docker compose logs -f backend` (배포 계정 홈이므로 `sudo -i` 후 해당 사용자 홈으로 이동해야 할 수 있다).
