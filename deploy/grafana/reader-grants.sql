-- Grafana가 쓰는 읽기 전용 계정. remote-deploy.sh가 배포마다 다시 적용한다(여러 번 실행해도 같다).
-- 이메일, 이름, 소셜 ID는 볼 수 없게 대시보드에 필요한 컬럼만 연다. 패널에 새 컬럼을 쓰면 여기에도 추가한다.
-- 비밀번호와 로그인 권한은 remote-deploy.sh가 따로 준다.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'grafana_reader') THEN
        CREATE ROLE grafana_reader NOLOGIN;
    END IF;
END
$$;

ALTER ROLE grafana_reader CONNECTION LIMIT 5;
ALTER ROLE grafana_reader SET default_transaction_read_only = on;
ALTER ROLE grafana_reader SET statement_timeout = '10s';

REVOKE ALL ON ALL TABLES IN SCHEMA public FROM grafana_reader;
GRANT USAGE ON SCHEMA public TO grafana_reader;
GRANT SELECT (id, provider, user_role, is_team_member, created_at) ON users TO grafana_reader;
GRANT SELECT (id, user_id, created_at) ON my_fin TO grafana_reader;
GRANT SELECT (id, user_id, notification_type, status, created_at) ON notification_setting TO grafana_reader;
GRANT SELECT (id, setting_id, send_date, status) ON notification_schedule TO grafana_reader;
GRANT SELECT (id, user_id, created_at) ON subscription_registration TO grafana_reader;
GRANT SELECT ON daily_metric_snapshot TO grafana_reader;
GRANT SELECT ON operator_request_failure TO grafana_reader;
