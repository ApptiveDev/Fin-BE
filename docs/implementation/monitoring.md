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
| `DailyMetricSnapshotScheduler` | 하루 한 줄씩 현재 값을 `daily_metric_snapshot`에 남긴다 |

## 1차 패널

날짜는 모두 한국 시간이다. 회원은 필수 약관까지 동의한 사람만 센다. [팀원 계정](#팀원-계정-제외)과 `ADMIN` 계정은 회원, 찜, 알림, 가입 상품에서 모두 뺀다. 추천 실행은 기능 점검용이라 빼지 않는다.

| 패널 | 계산 | 주의점 |
| --- | --- | --- |
| 오늘 신규 가입, 신규 가입 추이 | `users.created_at` | 약관 동의일이 아니라 처음 로그인한 날 기준 |
| 현재 회원 수, 로그인 방식별 | `users`, `provider` | 탈퇴하면 행이 지워져 누적 가입자가 아니라 현재 회원 수다 |
| 추천 실행 | `POST /search/products` 성공 횟수 | 재조회도 한 번으로 센다. 사용자 수가 아니다. 지표에서 계산한 값이라 몇 건 차이 날 수 있다 |
| 현재 찜, 받는 중인 알림, 현재 가입 상품 | `my_fin`, `notification_setting`, `subscription_registration` | 받는 중인 알림은 켜져 있고(`ACTIVE`) 오늘을 포함해 앞으로 보낼 일정(`SCHEDULED`, `SENDING`)이 남은 것만 센다. 추이의 알림은 발송이 끝난 것도 센다. 해제하거나 지운 건은 빠지고, 추이의 지난 날짜 값도 줄어든다. 만기 알림은 가입 상품을 등록하면 자동으로 생긴다 |
| 오류율, 요청 수 | 5xx ÷ 전체 요청 | 다운 확인이 호출하는 `/api/categories`는 뺀다. 4xx는 따로 보인다 |
| 응답 시간, 느린 API | p50, p95 | p95가 1초를 넘으면 점검한다. 10초가 넘으면 10초로 보인다 |
| 서버 상태 | `probe_success` | 백엔드가 죽으면 백엔드 지표로는 알 수 없어 밖에서 확인한다 |

패널에 새 컬럼을 쓰면 `reader-grants.sql`에도 추가한다. 빠뜨리면 `AdminDashboardSqlIntegrationTest`가 실패한다.

## 매일 남기는 값

탈퇴하거나 해제한 기록은 지워져서, 그날 남기지 않으면 지난 값을 다시 셀 수 없다. `DailyMetricSnapshotScheduler`가 `daily_metric_snapshot`에 날짜별 합계 6개를 남기고, 개인정보는 넣지 않는다. 매시 55분에 그날 줄을 덮어써 23:55 값이 최종값이 되고, 그때 서버가 내려가 있으면 그 전에 저장한 값이 남는다.

| 값 | 기준 |
| --- | --- |
| 현재 회원 수, 현재 찜, 받는 중인 알림, 현재 가입 상품 | 1차 패널과 같다. 어긋나면 `DailyMetricSnapshotIntegrationTest`가 실패한다 |
| 수신거부 유저 | 전체 수신을 끈(`notification_global.enabled = false`) 유저. 팀원과 `ADMIN` 제외 |
| 가입 가능한 상품 수 | 가입 가능한 옵션이 하나 이상인 상품 |

이미 저장한 날짜는 다시 계산하지 않는다. 나중에 명단에 넣거나 `ADMIN`으로 바꿔도 그 전 날짜의 값에는 남아 있다.

## 팀원 계정 제외

secret `MONITORING_OPERATORS` 명단에 있는 사람이 가입하면 집계에서 자동으로 뺀다. 아래 요청 실패 로그와 같은 명단이다.

- `TeamMemberMarker`가 1분마다, 그리고 매일 남기는 값을 저장하기 직전에 `users.is_team_member`를 명단에 맞춘다. 가입 직후 최대 1분은 집계에 보일 수 있다. 명단에서 빼고 다시 배포하면 다시 집계된다.
- 권한(`user_role`)은 바꾸지 않으므로 팀원도 일반 회원과 같은 화면으로 테스트한다.
- 로그인 이메일을 저장하기 전(V19 이전)에 가입한 구글 계정은 한 번 다시 로그인하면 빠진다.
- 카카오로 가입한 계정은 명단의 이메일을 알림 이메일로 인증해야 빠진다. 명단으로 뺄 수 없는 테스트 계정은 역할을 `ADMIN`으로 바꾼다.
- 대시보드가 아닌 GA4 집계에는 영향이 없다.

## 운영진 요청 실패 로그

운영진이 서비스를 쓰다 실패한 요청을 "누가 - 무슨 요청 - 실패 원인 - 에러 종류"로 남긴다. 대시보드 맨 아래 표에서 보고, 90일이 지나면 지운다.

- **명단**: secret `MONITORING_OPERATORS`에 `이름:이메일,이름:이메일`로 적고 다시 배포한다. 저장소가 공개라 이메일은 코드와 문서에 적지 않는다. 비어 있으면 아무것도 기록하지 않는다.
- **사람 확인**: 구글 로그인 이메일(`users.account_email`)이나 인증을 마친 알림 이메일(`users.email`)이 명단과 같으면 운영진으로 본다. 카카오는 로그인할 때 이메일을 받지 않으므로 알림 이메일을 인증해야 기록된다.
- **남기는 값**: 이름, 요청 이름과 경로, 상태 코드, 에러 코드, 유저에게 보인 메시지, 예외 종류와 코드 위치. 이메일, 입력값, 쿼리 값은 남기지 않는다.
- **안 잡히는 것**: 로그인 전이나 로그인이 만료된 요청(401)은 누구인지 알 수 없다. 서버까지 오지 못한 요청(인터넷 끊김, 화면 오류)도 남지 않는다.

`OperatorFailureFilter`가 보안 필터 안에서 응답 코드 400 이상을 잡고, `OperatorFailureRecorder`가 `operator_request_failure`에 저장한다.

## 처음 설정

1. Grafana Cloud에서 스택을 만들고 Connections → Private data source connect에서 네트워크와 토큰(`pdc-signing:write`)을 만든다.
2. 아래 GitHub Environment 값을 등록하고 배포한다. Actions 로그에 `Grafana 설정에 실패했습니다` 경고가 없는지 본다.
3. PostgreSQL 데이터 소스를 만든다. 이름 `fin-db-qa`, 호스트 `postgres:5432`, DB `database`, 사용자 `grafana_reader`, TLS 끔(PDC가 암호화한다), Private data source connect에서 1의 네트워크 선택.
4. Connections → Metrics Endpoint에 `https://<SERVER_NAME>/actuator/prometheus`를 등록한다. 인증은 Bearer, 값은 `METRICS_TOKEN`, 간격은 1분.
5. Synthetic Monitoring에 HTTP 확인을 만든다. Job name `fin-api-qa`, 주소 `https://<SERVER_NAME>/api/categories`, 위치 1곳, 간격 1분. 월 약 43,200회로 무료 한도(10만 회) 안이다.
6. Dashboards → Import에 `admin-dashboard.json`을 올리고, 위쪽에서 환경과 지표를 고른 뒤 저장한다.

데이터 소스 이름은 `fin-db-qa`, `fin-db-prod`로 정확히 맞춘다. 대시보드에서 환경을 바꾸면 그 이름의 DB가 자동으로 선택된다.

### GitHub Environment 값

| 종류 | 이름 | 내용 |
| --- | --- | --- |
| secret | `METRICS_TOKEN` | 지표 주소의 토큰. `openssl rand -hex 32` |
| secret | `MONITORING_OPERATORS` | 집계에서 빼고 요청 실패를 기록할 팀원. `이름:이메일,이름:이메일` |
| secret | `GRAFANA_DB_PASSWORD` | `grafana_reader` 비밀번호. 영문·숫자 16자 이상(`openssl rand -hex 24`) |
| secret | `GRAFANA_PDC_TOKEN` | PDC 토큰 |
| var | `GRAFANA_PDC_CLUSTER` | PDC 설정 화면의 `-api-fqdn`에서 `private-datasource-connect-api.`과 `.grafana.net` 사이의 값(예: `aws-ap-northeast-2-0`) |
| var | `GRAFANA_HOSTED_ID` | 같은 화면의 `-gcloud-hosted-grafana-id` 숫자 |

등록하지 않은 값의 기능만 꺼지고 배포는 그대로 된다.

## 정식 서버 연결

코드와 대시보드는 고치지 않는다. 값을 등록하고 Grafana에 정식 서버를 한 번 더 연결하면 된다.

1. Environment `prod`에 위 표의 값을 등록한다. `GRAFANA_DB_PASSWORD`와 `METRICS_TOKEN`은 QA와 다른 값을 쓴다. `GRAFANA_PDC_CLUSTER`, `GRAFANA_HOSTED_ID`는 같은 Grafana 스택이면 QA와 같다. PDC는 정식 서버용 네트워크를 새로 만들어 그 토큰을 `GRAFANA_PDC_TOKEN`에 넣는다. 네트워크를 같이 쓰면 두 서버의 DB 주소가 모두 `postgres:5432`라 어느 DB에 연결될지 알 수 없다.
2. `release`에 배포한다. 값은 배포할 때 서버로 전달된다.
3. [처음 설정](#처음-설정)의 3~5를 아래 값으로 한 번 더 한다.

| 항목 | QA | 정식 |
| --- | --- | --- |
| DB 데이터 소스 이름 | `fin-db-qa` | `fin-db-prod` |
| PDC 네트워크 | QA용 | 정식용 |
| 지표 주소 | `https://<QA SERVER_NAME>/actuator/prometheus` | `https://api.y-fin.com/actuator/prometheus` |
| 서버 확인 Job name | `fin-api-qa` | `fin-api-prod` |
| 서버 확인 주소 | `https://<QA SERVER_NAME>/api/categories` | `https://api.y-fin.com/api/categories` |

4. 대시보드 위쪽의 환경을 `운영`으로 바꾼다. DB, 지표, 서버 상태가 함께 바뀐다.

prod의 `postgres` 서비스는 Cloud SQL Auth Proxy라 `psql`이 없다. 그래서 `remote-deploy.sh`가 `docker-compose.prod.yml`의 `psql` 컨테이너를 잠깐 띄워 `reader-grants.sql`을 적용한다.

## 비고

- **지금은 QA 서버 기준이다.** 정식 서버에서도 팀원이 빠지려면 `prod` Environment에 `MONITORING_OPERATORS`를 따로 등록한다.
- **1/1 전환 뒤 집계 기준**: 정식 서버의 데이터만 새로 집계하고, QA의 지난 데이터는 옮기지 않는다. 팀원 계정은 명단으로 뺀다(추천 실행과 서버 지표에는 포함된다). QA DB를 정식 서버로 이어 쓰게 되면 `daily_metric_snapshot`을 포함해 지울 데이터를 먼저 정하고 백업한 뒤 지운다.
- **정식 서버로 옮길 때**: 위의 [정식 서버 연결](#정식-서버-연결)을 따른다.
- **PDC 토큰 교체**: 지금 토큰은 QA용 임시 토큰이다. 정식 배포 전에 새로 발급해 등록하고, 이전 토큰은 Grafana Cloud Access Policies에서 삭제한다.
- **무료 플랜 한도**: 지표는 14일만 보관하고 활성 사용자는 3명까지다(2026-12 확인). DB에서 읽는 값은 기간 제한이 없다.
- **서버 메모리**: `pdc-agent`는 최대 96MB로 묶었다. 1GB 서버에서 실제 사용량은 아직 재지 않았으니 처음 띄운 뒤 `sudo docker stats`로 확인한다.

## 2차 패널 (2027년 1월)

- 메일 발송·실패·수신거부, 상품 수집 성공 여부와 마지막 수집 시각
- 못 보낸 알림: 발송일이 지났는데 보내지 못한 알림. 팀원, `ADMIN`과 꺼진 알림은 뺀다
- 캘린더 수집 시각: 마지막으로 정책을 수집한 시각. 상품 수집과 따로 돌아 나눠 보고, 오늘 09:00(알림 발송) 이전인지 함께 본다
- 가입 가능한 상품 수: 직전 수집과 비교한다
- 신청 링크 없는 상품 수: 가입 가능한 상품 중 상품 링크와 기관 링크가 모두 없는 것
- 알림 설정 유저 비율: 받는 중인 마감·시작 알림이 1건 이상인 회원 ÷ 현재 회원. 목표 15%
- 찜 보유 유저 비율: 찜이 1개 이상인 회원 ÷ 현재 회원. 목표 20%
