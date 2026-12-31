package apptive.fin.monitoring;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// 그날의 현재 값을 하루 한 줄로 남긴다. 매시 55분에 그날 줄을 덮어써서 23:55 값이 최종값이 되고,
// 그때 서버가 내려가 있어도 직전 시간의 값이 남는다. 같은 날 여러 번 실행해도 한 줄이라 인스턴스가 여럿이어도 된다.
// 앞의 네 값은 대시보드(deploy/grafana/admin-dashboard.json)의 현재 값 패널과 기준이 같아야 한다.
@Component
@RequiredArgsConstructor
public class DailyMetricSnapshotScheduler {

    private static final String RECORD_TODAY = """
            INSERT INTO daily_metric_snapshot (
                snapshot_date, member_count, favorite_count, receiving_notification_count,
                joined_product_count, unsubscribed_user_count, joinable_product_count, recorded_at)
            SELECT
                (now() AT TIME ZONE 'Asia/Seoul')::date,
                (SELECT count(*) FROM users WHERE user_role NOT IN ('BEFORE_AGREED', 'ADMIN') AND NOT is_team_member),
                (SELECT count(*) FROM my_fin f JOIN users u ON u.id = f.user_id WHERE u.user_role <> 'ADMIN' AND NOT u.is_team_member),
                (SELECT count(*) FROM notification_setting s JOIN users u ON u.id = s.user_id
                 WHERE u.user_role <> 'ADMIN' AND NOT u.is_team_member AND s.status = 'ACTIVE'
                   AND EXISTS (SELECT 1 FROM notification_schedule ns
                               WHERE ns.setting_id = s.id
                                 AND ns.status IN ('SCHEDULED', 'SENDING')
                                 AND ns.send_date >= (now() AT TIME ZONE 'Asia/Seoul')::date)),
                (SELECT count(*) FROM subscription_registration r JOIN users u ON u.id = r.user_id
                 WHERE u.user_role <> 'ADMIN' AND NOT u.is_team_member),
                (SELECT count(*) FROM users u WHERE u.user_role <> 'ADMIN' AND NOT u.is_team_member
                   AND EXISTS (SELECT 1 FROM notification_global g WHERE g.email = u.email AND NOT g.enabled)),
                (SELECT count(*) FROM product p
                 WHERE EXISTS (SELECT 1 FROM product_properties pp WHERE pp.product_id = p.id AND pp.is_joinable)),
                now()
            ON CONFLICT (snapshot_date) DO UPDATE SET
                member_count = EXCLUDED.member_count,
                favorite_count = EXCLUDED.favorite_count,
                receiving_notification_count = EXCLUDED.receiving_notification_count,
                joined_product_count = EXCLUDED.joined_product_count,
                unsubscribed_user_count = EXCLUDED.unsubscribed_user_count,
                joinable_product_count = EXCLUDED.joinable_product_count,
                recorded_at = EXCLUDED.recorded_at
            """;

    private final TeamMemberMarker teamMemberMarker;
    private final JdbcTemplate jdbcTemplate;

    @Scheduled(cron = "0 55 * * * *", zone = "Asia/Seoul")
    public void recordToday() {
        teamMemberMarker.mark();
        jdbcTemplate.update(RECORD_TODAY);
    }
}
