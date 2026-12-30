package apptive.fin.monitoring;

import apptive.fin.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 스키마를 바꿨을 때 대시보드가 조용히 깨지지 않도록, 배포할 권한 SQL을 적용한 계정으로 패널 쿼리를 실행해 본다.
@Transactional
class AdminDashboardSqlIntegrationTest extends IntegrationTestSupport {

    private static final Path GRANTS = Path.of("deploy/grafana/reader-grants.sql");
    private static final Path DASHBOARD = Path.of("deploy/grafana/admin-dashboard.json");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void 읽기_전용_계정으로_모든_패널_쿼리가_실행된다() throws IOException {
        List<String> queries = JsonMapper.shared().readTree(Files.readString(DASHBOARD))
                .findValues("rawSql").stream()
                .map(JsonNode::asString)
                .toList();
        assertThat(queries).isNotEmpty();

        becomeGrafanaReader();

        assertThat(queries).allSatisfy(query -> assertThatCode(() -> jdbcTemplate.queryForList(expandMacros(query)))
                .doesNotThrowAnyException());
    }

    @Test
    void 읽기_전용_계정은_이메일을_볼수없다() throws IOException {
        becomeGrafanaReader();

        assertThatThrownBy(() -> jdbcTemplate.queryForList("SELECT email FROM users"))
                .rootCause().hasMessageContaining("permission denied");
    }

    private void becomeGrafanaReader() throws IOException {
        jdbcTemplate.execute(Files.readString(GRANTS));
        jdbcTemplate.execute("SET LOCAL ROLE grafana_reader");
    }

    // Grafana가 실행 전에 바꿔 주는 부분
    private String expandMacros(String query) {
        return query.replace("${unit}", "week")
                .replace("$__timeFrom()", "'2026-12-01T00:00:00Z'")
                .replace("$__timeTo()", "'2026-12-31T00:00:00Z'")
                .replaceAll("\\$__timeFilter\\((\\w+)\\)", "$1 >= now() - interval '7 days'");
    }
}
