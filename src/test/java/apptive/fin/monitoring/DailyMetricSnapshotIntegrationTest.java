package apptive.fin.monitoring;

import apptive.fin.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

// 지표 정의서의 제외 대상과 받는 중인 알림 기준을 확인하고, 저장한 값과 대시보드 패널의 값이 어긋나지 않는지 본다.
@Transactional
class DailyMetricSnapshotIntegrationTest extends IntegrationTestSupport {

    private static final Path DASHBOARD = Path.of("deploy/grafana/admin-dashboard.json");
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @Autowired private DailyMetricSnapshotScheduler scheduler;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ScheduledTaskHolder scheduledTaskHolder;

    private long joinableProduct;
    private long joinableOption;

    @Test
    void 팀원과_약관_미동의_계정을_빼고_저장하며_대시보드_값과_같다() throws IOException {
        Map<String, Object> before = record();
        createProducts();
        for (String role : new String[]{"RECOMMENDATION", "ADMIN", "BEFORE_AGREED"}) {
            long user = createUser(role);
            if (!role.equals("BEFORE_AGREED")) {
                createActivity(user);
            }
        }
        // 명단(application-test.yml의 monitoring.operators)에 있는 구글 계정
        long teamMember = createUser("RECOMMENDATION");
        jdbcTemplate.update("UPDATE users SET account_email = 'operator@example.com' WHERE id = ?", teamMember);
        createActivity(teamMember);

        Map<String, Object> after = record();

        assertThat(increase(before, after, "member_count")).isEqualTo(1);
        assertThat(increase(before, after, "favorite_count")).isEqualTo(1);
        assertThat(increase(before, after, "receiving_notification_count")).isEqualTo(1);
        assertThat(increase(before, after, "joined_product_count")).isEqualTo(1);
        assertThat(increase(before, after, "unsubscribed_user_count")).isEqualTo(1);
        assertThat(increase(before, after, "joinable_product_count")).isEqualTo(1);

        assertThat(panelValue("현재 회원 수")).isEqualTo(after.get("member_count"));
        assertThat(panelValue("현재 찜")).isEqualTo(after.get("favorite_count"));
        assertThat(panelValue("받는 중인 알림")).isEqualTo(after.get("receiving_notification_count"));
        assertThat(panelValue("현재 가입 상품")).isEqualTo(after.get("joined_product_count"));
    }

    @Test
    void 받는_중인_알림은_켜져_있고_오늘_이후_보낼_일정이_남은_것만_센다() {
        Map<String, Object> before = record();
        long user = createUser("RECOMMENDATION");
        createSetting(user, 1, "ACTIVE", TODAY, "SCHEDULED");
        createSetting(user, 2, "ACTIVE", TODAY.plusDays(3), "SCHEDULED");
        createSetting(user, 3, "ACTIVE", TODAY, "SENT");
        createSetting(user, 4, "ACTIVE", TODAY.minusDays(1), "SCHEDULED");
        createSetting(user, 5, "INACTIVE", TODAY.plusDays(3), "SCHEDULED");

        assertThat(increase(before, record(), "receiving_notification_count")).isEqualTo(2);
    }

    @Test
    void 매시_55분_작업으로_등록된다() {
        assertThat(scheduledTaskHolder.getScheduledTasks())
                .extracting(ScheduledTask::getTask)
                .filteredOn(task -> task.toString().endsWith("DailyMetricSnapshotScheduler.recordToday"))
                .singleElement()
                .isInstanceOfSatisfying(CronTask.class,
                        task -> assertThat(task.getExpression()).isEqualTo("0 55 * * * *"));
    }

    // 같은 날 다시 저장하면 그날 줄을 덮어쓰므로 항상 한 줄이다
    private Map<String, Object> record() {
        scheduler.recordToday();
        return jdbcTemplate.queryForMap("SELECT * FROM daily_metric_snapshot WHERE snapshot_date = ?", TODAY);
    }

    private long increase(Map<String, Object> before, Map<String, Object> after, String column) {
        return (long) after.get(column) - (long) before.get(column);
    }

    private Object panelValue(String title) throws IOException {
        JsonNode panels = JsonMapper.shared().readTree(Files.readString(DASHBOARD)).get("panels");
        String query = StreamSupport.stream(panels.spliterator(), false)
                .filter(panel -> title.equals(panel.path("title").asString()))
                .findFirst().orElseThrow()
                .findValue("rawSql").asString();
        return jdbcTemplate.queryForObject(query, Long.class);
    }

    private long createUser(String role) {
        String key = role + System.nanoTime();
        return insert("INSERT INTO users (email, name, provider, provider_id, user_role) VALUES (?, 'metric', 'google', ?, ?) RETURNING id",
                key + "@example.com", key, role);
    }

    private void createActivity(long user) {
        insert("INSERT INTO my_fin (user_id, product_property_id) VALUES (?, ?) RETURNING id", user, joinableOption);
        insert("INSERT INTO subscription_registration (user_id, product_id, start_date, term_months, maturity_date) "
                + "VALUES (?, ?, current_date, 12, current_date + 365) RETURNING id", user, joinableProduct);
        createSetting(user, 1, "ACTIVE", TODAY, "SCHEDULED");
        insert("INSERT INTO notification_global (email, enabled, paused_reason) "
                + "SELECT email, FALSE, 'MYPAGE' FROM users WHERE id = ? RETURNING id", user);
    }

    private void createSetting(long user, long target, String status, LocalDate sendDate, String scheduleStatus) {
        long setting = insert("INSERT INTO notification_setting (user_id, target_id, target_type, notification_type, status) "
                + "VALUES (?, ?, 'PRODUCT', 'DEADLINE', ?) RETURNING id", user, target, status);
        insert("INSERT INTO notification_schedule (setting_id, send_date, offset_label, status) VALUES (?, ?, 'D-0', ?) RETURNING id",
                setting, sendDate, scheduleStatus);
    }

    // 옵션이 둘인 상품도 한 개로 세고, 가입할 수 없는 상품은 세지 않는다
    private void createProducts() {
        long provider = insert("INSERT INTO provider (source_id, name) SELECT id, '지표 은행' FROM product_source WHERE code = 'FSS' RETURNING id");
        joinableProduct = createProduct();
        joinableOption = createOption(joinableProduct, provider, true);
        createOption(joinableProduct, provider, true);
        createOption(createProduct(), provider, false);
    }

    private long createProduct() {
        return insert("INSERT INTO product (source_id, type, product_name, original_name) "
                + "SELECT id, 'DEPOSIT', '지표 예금', '지표 예금' FROM product_source WHERE code = 'FSS' RETURNING id");
    }

    private long createOption(long product, long provider, boolean joinable) {
        return insert("INSERT INTO product_properties (product_id, provider_id, is_joinable) VALUES (?, ?, ?) RETURNING id",
                product, provider, joinable);
    }

    private long insert(String sql, Object... args) {
        return jdbcTemplate.queryForObject(sql, Long.class, args);
    }
}
