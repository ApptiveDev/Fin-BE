# 운영 대시보드 (Grafana)

가입자, 핵심 행동, 서버 상태를 팀이 같은 화면에서 보기 위한 Grafana Cloud(무료 플랜) 대시보드다. 화면 안의 유저 행동(클릭, 이탈)은 GA4에서 본다.

| 데이터 | 경로 |
| --- | --- |
| 가입자, 찜, 알림, 가입 상품 | Grafana Cloud → PDC(`pdc-agent` 컨테이너) → Postgres. 읽기 전용 계정 `grafana_reader` |
| 추천 실행, 응답 시간, 오류율 | Grafana Cloud가 1분마다 `GET /actuator/prometheus`를 Bearer 토큰으로 읽는다 |
| 서버 상태 | Grafana Synthetic Monitoring이 밖에서 1분마다 `GET /api/categories`를 호출한다 |

| 파일 | 내용 |
| --- | --- |
| `deploy/grafana/admin-dashboard.json` | 대시보드. Grafana에서 가져오기(import) 한다 |
| `deploy/grafana/reader-grants.sql` | `grafana_reader`가 읽을 수 있는 컬럼. 배포마다 다시 적용된다 |
| `MetricsSecurityConfig` | `/actuator/**`를 `METRICS_TOKEN`으로 막는다. 토큰이 비어 있으면 모두 거부한다 |
| `RecommendationMetrics` | 추천 실행 횟수. DB에 남지 않아 지표로 센다 |

## 1차 패널

날짜는 모두 한국 시간이다. 회원은 필수 약관까지 동의한 사람(`user_role <> 'BEFORE_AGREED'`)만 센다.

| 패널 | 계산 | 주의점 |
| --- | --- | --- |
| 오늘 신규 가입, 신규 가입 추이 | `users.created_at` | 약관 동의일이 아니라 처음 로그인한 날 기준 |
| 현재 회원 수, 로그인 방식별 | `users`, `provider` | 탈퇴하면 행이 지워져 누적 가입자가 아니라 현재 회원 수다 |
| 추천 실행 | `POST /search/products` 성공 횟수 | 재조회도 한 번으로 센다. 사용자 수가 아니다. 지표에서 계산한 값이라 몇 건 차이 날 수 있다 |
| 현재 찜, 받는 중인 알림, 현재 가입 상품 | `my_fin`, `notification_setting`(`ACTIVE`), `subscription_registration` | 해제하거나 지운 건은 빠지고, 추이의 지난 날짜 값도 줄어든다. 만기 알림은 가입 상품을 등록하면 자동으로 생긴다 |
| 오류율, 요청 수 | 5xx ÷ 전체 요청 | 다운 확인이 호출하는 `/api/categories`는 뺀다. 4xx는 따로 보인다 |
| 응답 시간, 느린 API | p50, p95 | 10초가 넘으면 10초로 보인다 |
| 서버 상태 | `probe_success` | 백엔드가 죽으면 백엔드 지표로는 알 수 없어 밖에서 확인한다 |

패널에 새 컬럼을 쓰면 `reader-grants.sql`에도 추가한다. 빠뜨리면 `AdminDashboardSqlIntegrationTest`가 실패한다.

## 처음 설정

1. Grafana Cloud에서 스택을 만들고 Connections → Private data source connect에서 네트워크와 토큰(`pdc-signing:write`)을 만든다.
2. 아래 GitHub Environment 값을 등록하고 배포한다. Actions 로그에 `Grafana 설정에 실패했습니다` 경고가 없는지 본다.
3. PostgreSQL 데이터 소스를 만든다. 이름 `fin-db-qa`, 호스트 `postgres:5432`, DB `database`, 사용자 `grafana_reader`, TLS 끔(PDC가 암호화한다), Private data source connect에서 1의 네트워크 선택.
4. Connections → Metrics Endpoint에 `https://<SERVER_NAME>/actuator/prometheus`를 등록한다. 인증은 Bearer, 값은 `METRICS_TOKEN`, 간격은 1분.
5. Synthetic Monitoring에 HTTP 확인을 만든다. Job name `fin-api-qa`, 주소 `https://<SERVER_NAME>/api/categories`, 위치 1곳, 간격 1분. 월 약 43,200회로 무료 한도(10만 회) 안이다.
6. Dashboards → Import에 `admin-dashboard.json`을 올리고, 위쪽에서 DB와 지표를 고른 뒤 저장한다.

데이터 소스 이름은 `fin-db-`로 시작해야 선택 목록에 나온다.

### GitHub Environment 값

| 종류 | 이름 | 내용 |
| --- | --- | --- |
| secret | `METRICS_TOKEN` | 지표 주소의 토큰. `openssl rand -hex 32` |
| secret | `GRAFANA_DB_PASSWORD` | `grafana_reader` 비밀번호. 영문·숫자 16자 이상(`openssl rand -hex 24`) |
| secret | `GRAFANA_PDC_TOKEN` | PDC 토큰 |
| var | `GRAFANA_PDC_CLUSTER` | PDC 설정 화면의 `-api-fqdn`에서 `private-datasource-connect-api.`과 `.grafana.net` 사이의 값(예: `aws-ap-northeast-2-0`) |
| var | `GRAFANA_HOSTED_ID` | 같은 화면의 `-gcloud-hosted-grafana-id` 숫자 |

등록하지 않은 값의 기능만 꺼지고 배포는 그대로 된다.

## 비고

- **지금은 QA 서버 기준이다.** 대시보드 숫자에는 팀원의 테스트 계정이 섞여 있다. 정식 서비스가 이 DB를 그대로 쓰면 테스트 계정을 지우거나 집계에서 뺀다.
- **정식 서버로 옮길 때**: `prod` Environment에 위 값을 새로 등록해 배포하고, 3~5를 `fin-db-prod`, `fin-api-prod`로 한 번 더 만든다. 대시보드는 고치지 않고 위쪽에서 환경을 `운영`, DB를 `fin-db-prod`로 바꿔 본다.
- **PDC 토큰 교체**: 지금 토큰은 QA용 임시 토큰이다. 정식 배포 전에 새로 발급해 등록하고, 이전 토큰은 Grafana Cloud Access Policies에서 삭제한다.
- **무료 플랜 한도**: 지표는 14일만 보관하고 활성 사용자는 3명까지다(2026-12 확인). DB에서 읽는 값은 기간 제한이 없다.
- **서버 메모리**: `pdc-agent`는 최대 96MB로 묶었다. 1GB 서버에서 실제 사용량은 아직 재지 않았으니 처음 띄운 뒤 `sudo docker stats`로 확인한다.
- **2차(2027년 1월)**: 메일 발송·실패·수신거부, 상품 수집 성공 여부와 마지막 수집 시각.
