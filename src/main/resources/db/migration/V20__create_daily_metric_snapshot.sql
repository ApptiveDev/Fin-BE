-- 운영 대시보드용 하루 단위 합계. 탈퇴하거나 해제한 기록은 지워져서 그날 남기지 않으면 지난 값을 다시 셀 수 없다.
-- 개인정보 없이 합계만 둔다. 정의는 docs/implementation/monitoring.md 참고.
CREATE TABLE daily_metric_snapshot (
    snapshot_date DATE PRIMARY KEY,
    member_count BIGINT NOT NULL,
    favorite_count BIGINT NOT NULL,
    receiving_notification_count BIGINT NOT NULL,
    joined_product_count BIGINT NOT NULL,
    unsubscribed_user_count BIGINT NOT NULL,
    joinable_product_count BIGINT NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL
);
