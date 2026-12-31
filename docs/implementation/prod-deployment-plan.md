# 운영 배포 계획

초안 · 2026-12-28. 기존 dev는 유지하고 별도 GCP 프로젝트에 prod를 만든다. 이 문서는 첫 배포 전 검토할 계획이다. 현재 동작과 공통 변수는 [배포 문서](deployment.md)를 따른다.

**전환 기준**은 운영 DB에 상품과 캘린더를 채우고 운영 API에서 로그인, 추천, 메일, 복구까지 확인하는 것이다. 마지막에 Vercel Production의 API 주소를 바꾼다. 개발 DB의 사용자 정보와 토큰은 복사하지 않는다.

## 먼저 결정할 사항

| 항목 | 제안 | 결정 기준 |
| --- | --- | --- |
| 비용과 가용성 | 서울 리전, VM 1대와 단일 존 DB | 월 예산과 허용 중단 시간, 허용 데이터 손실 범위를 정한다. 단일 존 장애 시 수동 복구가 어렵다면 전용 CPU와 HA, 앱 이중화를 함께 검토한다. |
| Terraform 위치 | 별도 공개 저장소 Fin-Infra | Fin-BE와 Fin-API가 DB와 네트워크를 공유한다. 인프라 변경 권한을 분리하고 싶다면 별도 저장소가 편하다. 공개 범위는 팀에서 확정한다. |
| 운영 담당 | 배포 승인자와 장애 알림 수신자를 정한다 | 첫 전환 전에 복원과 롤백을 직접 해 보고 걸린 시간을 기록한다. |

[가격 계산기](https://cloud.google.com/products/calculator)에서 서울 리전 월 730시간 기준으로 VM, 부팅 디스크, 외부 IPv4, Cloud SQL, SSD, 백업, 외부 전송량을 합산한다. 기존 dev 비용과 크레딧은 따로 표시하고 운영 프로젝트에 예산 알림을 건다.

## 목표 구성

```mermaid
flowchart TB
    User[사용자] --> FE[Frontend / Vercel]
    FE -->|HTTPS| Nginx

    subgraph GCP["GCP · 서울 리전"]
        subgraph VM["Compute Engine · e2-small"]
            Nginx[Nginx] --> BE[Spring Boot]
            Alloy[Grafana Alloy]
            Alloy -.->|Scrape| BE
        end
        BE -->|Private IP| DB[(Cloud SQL PostgreSQL)]
    end

    subgraph Github["GitHub Actions"]
        CD[Backend CI/CD]
        Batch[Fin-API 배치]
        TF[Terraform]
    end

    CD -->|OIDC + IAP| VM
    Batch -->|IAP 터널 경유| DB
    TF -.->|인프라 관리| GCP
    Alloy -->|Remote Write| Grafana[Grafana Cloud]
```

브라우저는 Vercel에서 `www.y-fin.com`을 불러온 뒤 `api.y-fin.com`으로 직접 요청한다. 그림에서 생략한 Cloud SQL Auth Proxy는 VM에서 실행된다. Spring Boot는 Compose 내부에서, Fin-API 배치는 IAP SSH 터널로 VM의 `127.0.0.1:5678`을 통해 같은 프록시에 연결한다.

- **GCE**는 서울(`asia-northeast3`) e2-small(2GB)로 시작한다. DB와 수집기는 VM 밖에서 돈다. [dev의 메모리 측정](deployment.md)은 참고치다. 배포 도중과 검색 부하에서 CPU, 메모리, swap, p95를 재고 자원 부족이 반복되면 e2-medium(4GB)으로 올린다.
- **Cloud SQL**은 PostgreSQL 16 Enterprise, db-g1-small, SSD 10GB부터 검토한다. [공유 CPU는 SLA 대상에서 제외](https://cloud.google.com/sql/pricing)되고 [단일 존은 장애 시 자동 전환되지 않는다](https://cloud.google.com/sql/docs/postgres/high-availability). 자동 백업, 시점 복구(PITR), 삭제 방지, 저장 공간 자동 증가와 상한을 명시한다.
- **네트워크**는 같은 VPC에서 Private Services Access로 DB에 연결한다. 80·443만 인터넷에 열고 SSH는 IAP 대역에만 허용한다. DB와 메트릭 포트는 외부에 열지 않는다. VM 서비스 계정에 Cloud SQL Client 권한을 주고 [Proxy](https://cloud.google.com/sql/docs/postgres/connect-auth-proxy)를 `--private-ip`로 실행한다.

## 1. 인프라와 배포 권한 준비

- [ ] Terraform으로 VPC, 서브넷, 서비스 네트워킹, 방화벽, 리전 고정 IP, GCE, Cloud SQL, 서비스 계정, WIF를 관리한다. 앱 이미지 배포는 기존 GHCR·Compose, 스키마 변경은 Fin-BE의 Flyway가 맡는다.
- [ ] [GCS backend](https://developer.hashicorp.com/terraform/language/backend/gcs)용 버킷을 먼저 만들고 공개 차단, 버전 관리, 최소 접근 권한을 설정한다. 앱 배포·수집 계정은 state에 접근하지 않는다.
- [ ] 공개 저장소에는 `.tf`, `.terraform.lock.hcl`, 예시 변수만 커밋한다. 실제 변수 파일, `.terraform/`, state·백업, 저장한 plan, 인증 파일은 제외한다. [sensitive 값도 state에 남을 수 있어](https://developer.hashicorp.com/terraform/language/manage-sensitive-data) 앱 시크릿은 Terraform에 넣지 않는다.
- [ ] 외부 PR은 운영 인증과 state 없이 격리된 러너에서 fmt와 validate만 수행한다. 보호된 브랜치에서 plan을 검토하고 승인 후 같은 plan을 적용한다. 상세 출력과 파일은 공개 로그, PR 댓글, 공개 아티팩트에 남기지 않는다.
- [ ] 인프라 변경, 앱 배포, 수집 계정을 분리한다. JSON 키 없이 [GitHub OIDC와 WIF](https://cloud.google.com/iam/docs/workload-identity-federation-with-deployment-pipelines)를 사용한다. 저장소·조직 ID와 허용 워크플로, 실행 ref, 환경을 작업별로 제한한다. 수집 계정에는 sudo를 주지 않는다.
- [ ] Fin-BE 운영 배포는 보호된 `release`와 GitHub Environment 승인으로 제한한다. Fin-API Environment `prod`도 `release` 실행만 받는다. 예약 실행은 기본 브랜치에서만 돌기 때문에 main의 예약 실행이 `release` 브랜치 실행을 따로 띄운다(Fin-API#28). 수동 승인을 걸면 예약 수집이 멈추므로 승인자는 두지 않는다.

## 2. 첫 배포 전에 바꿀 코드와 설정

| 대상 | 현재 | 전환 작업 |
| --- | --- | --- |
| [Compose](../../deploy/docker-compose.yml) | backend가 postgres에 의존하고 JDBC 주소와 사용자가 고정됨 | dev의 로컬 DB와 볼륨은 유지한다. prod에서는 postgres를 띄우지 않고 backend가 Compose 내부의 Proxy에 연결하도록 분리한다. Proxy 포트는 호스트의 `127.0.0.1:5678`에만 매핑한다. |
| [배포 워크플로](../../.github/workflows/deploy.yml)와 [원격 스크립트](../../deploy/remote-deploy.sh) | 서버로 기본 Compose 파일과 환경변수를 전송 | 운영용 파일과 DB 설정도 전달하고 pull, up, 상태 확인, 로그에 같은 Compose 구성을 사용한다. 필수 값이 비었으면 배포 전에 실패시킨다. |
| [Fin-API 수집](https://github.com/ApptiveDev/Fin-API/blob/main/.github/workflows/_collect.yml) | 두 잡 모두 DB 사용자와 DB 이름이 고정됨 | 기존 러너 15432 → VM 5678 터널을 유지한다. 두 잡에 수집 전용 계정을 적용하고 상품·캘린더·배치 메타데이터 쓰기 권한을 검증한다. |
| [Nginx](../../deploy/nginx/templates/default.conf.template) | 전체 경로를 백엔드로 프록시 | 인증서 갱신용 경로(`/.well-known/acme-challenge/`)를 준비한다. Actuator는 [운영 대시보드](monitoring.md)대로 `METRICS_TOKEN`으로 막고 Grafana Cloud가 밖에서 읽는다. |
| 모니터링 | Fin-BE main에 Prometheus 설정 없음 | Actuator와 Prometheus 지표는 [운영 대시보드](monitoring.md)에서 구현했다(#76). prod는 같은 방식으로 `fin-db-prod`, `fin-api-prod`를 만든다. |

### 환경별 값

두 저장소의 GitHub Environment를 각각 `dev`와 `prod`로 나눈다. 변수 이름을 유지하고 운영 값을 따로 등록한다. 실제 시크릿은 문서에 기록하지 않는다.

| 위치 | 운영 값 또는 준비 사항 |
| --- | --- |
| 두 저장소 Variables | `GCP_PROJECT`, `GCP_WIF_PROVIDER`, `GCP_SERVICE_ACCOUNT`, `GCE_INSTANCE`, `GCE_ZONE`. 서비스 계정은 저장소별로 다르다. |
| 두 저장소 Secrets | `POSTGRES_PASSWORD`는 각 DB 계정에 맞춰 별도 생성한다. 백엔드는 Flyway 실행 권한도 확인한다. |
| Fin-BE Variables | `SERVER_NAME=api.y-fin.com`, `FRONTEND_URL=https://www.y-fin.com`, `FRONTEND_BASE_URL=https://www.y-fin.com`. Compose가 `APP_BASE_URL`을 만든다. |
| Fin-BE Secrets | `JWT_SECRET`, `UNSUBSCRIBE_SIGNING_SECRET`은 각각 새로 생성한다. 운영용 `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `KAKAO_CLIENT_ID`, `KAKAO_CLIENT_SECRET`, `RESEND_API_KEY`를 등록한다. |
| 메일 | `EMAIL_LOGO_URL=https://www.y-fin.com/email/logo.png`를 워크플로와 Compose에 추가해 QA 기본값을 대체한다. Resend 발신 도메인 인증과 문의 주소 수신을 확인한다. |
| Fin-API Secrets | `GEMINI_API_KEY`는 운영용으로 발급한다. `FSS_API_KEY`, `ONTONG_YOUTH_API_KEY`는 발급 정책과 호출 한도를 확인한다. |
| Vercel Production | 전환 시 `VITE_API_BASE_URL=https://api.y-fin.com`을 설정하고 다시 빌드·배포한다. Preview 설정은 유지한다. |

## 3. 첫 배포와 서비스 전환

1. **도메인과 인증서**. 기존 네임서버에서 `api` A 레코드만 GCE 고정 IP로 추가한다. 루트 → www 리다이렉트, www의 Vercel 연결, 메일 레코드는 유지한다. DNS 확인 후 Nginx 기동 전에 Certbot으로 최초 발급한다. 이후 webroot 갱신과 Nginx reload를 설정하고 갱신 모의 실행을 확인한다.
2. **로그인**. Google과 Kakao에 각각 `https://api.y-fin.com/login/oauth2/code/google`, `https://api.y-fin.com/login/oauth2/code/kakao`를 등록한다. 운영 CORS에는 실제 프론트 출처만 허용한다.
3. **백엔드**. 배포 준비가 끝난 뒤 Fin-BE `release`에 검증된 커밋을 반영한다. 필요하면 해당 브랜치에서 Deploy를 수동 실행한다. `server` 프로필, Flyway 성공, HTTPS `GET /api/categories` 응답을 확인한다. 운영 DB에서 `resetDb`를 실행하지 않는다.
4. **최초 수집**. Fin-API `release`와 운영 권한을 준비한다. 예약 실행과 겹치지 않는 시간에 저장소 변수 `PROD_ENABLED=true`를 설정하고 Collect를 `prod`로 수동 실행한다. 이 변수는 수동 실행에도 필요하다. 상품과 캘린더 잡의 성공, 실제 건수와 최신 일자를 각각 확인한다.
5. **전환 리허설**. 접근을 제한한 프론트 배포로 운영 API를 검증한다. 임시 출처가 필요하면 명시적으로 허용하고 검증 후 제거한다. 아래 점검표를 통과한 뒤 Vercel Production을 전환한다.
6. **전환 직후**. www에서 브라우저 요청 대상이 운영 API인지 확인한다. 두 소셜 로그인과 인증 쿠키, 추천, 찜을 다시 확인하고 첫 예약 수집과 메일 발송까지 관찰한다.

## 4. 오픈 점검표와 장애 대응

- [ ] 비로그인 탐색, Google·Kakao 로그인과 로그아웃, 추천 목록·상세·찜의 값 일치, 캘린더를 확인한다. 테스트 계정으로 메일 인증과 수신거부 링크의 도메인과 동작을 확인한다.
- [ ] 외부에서 Swagger와 DB에 접근할 수 없고, Actuator는 토큰 없이 거부되는지 확인한다. dev와 prod 토큰이 서로 통하지 않고 dev 배포가 운영 DB에 쓰지 않는지 확인한다.
- [ ] Grafana에서 외부 HTTPS 가용성, 5xx, p95, JVM·VM 메모리, swap, 디스크, HikariCP 대기를 확인한다. Cloud SQL의 연결 수와 저장 공간도 점검한다. 알림을 시험 발송한다.
- [ ] 한국 시간 기준 [상품 수집](https://github.com/ApptiveDev/Fin-API/blob/main/.github/workflows/collect.yml)은 매월 2·16일 04:00, [캘린더](https://github.com/ApptiveDev/Fin-API/blob/main/.github/workflows/calendar.yml)는 매일 05:17, 백엔드 메일 발송은 09:00이다. [예약 실행 지연·누락](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#schedule)에 대비해 잡 실패와 별도로 마지막 성공 시각을 점검한다. 08:00까지 당일 캘린더가 갱신되지 않으면 담당자에게 알리고 재실행 여부를 판단한다.
- [ ] 별도 인스턴스에 PITR 복원을 연습하고 데이터와 재연결을 검증한다. 이전 앱 버전과 스키마 호환성, 복구 시간, 복구 가능한 마지막 시각을 기록한다.

**전환 중단과 롤백**. 첫 오픈 전 검증에 실패하면 프론트 전환을 보류한다. 오픈 후에는 운영 사용자를 dev DB로 돌리지 않는다. 프론트는 운영 API를 사용하는 정상 빌드로, 백엔드는 [기존 롤백 절차](deployment.md)로 복구한다. 호환되는 빌드가 없으면 점검 화면으로 전환한다. Flyway 변경은 새 마이그레이션으로 수정한다.

**데이터 이상**. 수집 문제면 `PROD_ENABLED=false`로 후속 실행을 막고 진행 중인 잡도 확인한다. DB 복원이 필요하면 앱과 배치 쓰기를 중지하고 새 인스턴스에 복원한다. 누락될 데이터를 확인한 후 Proxy 연결 대상을 바꾸고 검증을 마친 뒤 쓰기와 예약 수집을 재개한다.
