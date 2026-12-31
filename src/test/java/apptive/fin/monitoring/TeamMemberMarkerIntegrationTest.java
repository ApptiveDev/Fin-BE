package apptive.fin.monitoring;

import apptive.fin.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

// 명단은 application-test.yml의 monitoring.operators
@Transactional
class TeamMemberMarkerIntegrationTest extends IntegrationTestSupport {

    @Autowired private TeamMemberMarker marker;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ScheduledTaskHolder scheduledTaskHolder;

    @Test
    void 명단에_있는_확인된_이메일의_계정만_팀원으로_표시하고_권한은_그대로_둔다() {
        long google = createUser("Operator@Example.com", null, false);
        long kakaoVerified = createUser(null, "operator@example.com", true);
        long unverified = createUser(null, "operator@example.com", false);
        long member = createUser("member@example.com", "member@example.com", true);
        long noEmail = createUser(null, null, false);

        marker.mark();

        assertThat(isTeamMember(google)).isTrue();
        assertThat(isTeamMember(kakaoVerified)).isTrue();
        assertThat(isTeamMember(unverified)).isFalse();
        assertThat(isTeamMember(member)).isFalse();
        assertThat(isTeamMember(noEmail)).isFalse();
        assertThat(jdbcTemplate.queryForObject("SELECT user_role FROM users WHERE id = ?", String.class, google))
                .isEqualTo("RECOMMENDATION");
    }

    @Test
    void 명단에서_빠진_계정은_표시를_지운다() {
        long former = createUser("former@example.com", null, false);
        jdbcTemplate.update("UPDATE users SET is_team_member = TRUE WHERE id = ?", former);

        marker.mark();

        assertThat(isTeamMember(former)).isFalse();
    }

    @Test
    void 주기_작업으로_등록된다() {
        assertThat(scheduledTaskHolder.getScheduledTasks())
                .extracting(ScheduledTask::getTask)
                .anyMatch(task -> task.toString().endsWith("TeamMemberMarker.mark"));
    }

    private boolean isTeamMember(long user) {
        return jdbcTemplate.queryForObject("SELECT is_team_member FROM users WHERE id = ?", Boolean.class, user);
    }

    private long createUser(String accountEmail, String email, boolean verified) {
        return jdbcTemplate.queryForObject("INSERT INTO users (name, provider, provider_id, user_role, account_email, email, email_verified) "
                        + "VALUES ('team', 'google', ?, 'RECOMMENDATION', ?, ?, ?) RETURNING id",
                Long.class, "team-" + System.nanoTime(), accountEmail, email, verified);
    }
}
