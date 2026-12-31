-- 운영 대시보드 집계에서 뺄 팀원 계정. MONITORING_OPERATORS 명단에 맞춰 서버가 채운다(TeamMemberMarker).
-- 정의는 docs/implementation/monitoring.md 참고.
ALTER TABLE users ADD COLUMN is_team_member BOOLEAN NOT NULL DEFAULT FALSE;
