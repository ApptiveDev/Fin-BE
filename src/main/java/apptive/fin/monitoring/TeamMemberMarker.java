package apptive.fin.monitoring;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// 운영진 명단에 있는 계정을 users.is_team_member로 표시해 대시보드 집계에서 뺀다. 권한(user_role)은 바꾸지 않는다.
// Grafana 계정은 이메일을 볼 수 없어 서버가 대신 표시한다. 가입, 이메일 인증, 명단 변경을 모두 반영하도록 1분마다 맞춘다.
@Component
@RequiredArgsConstructor
public class TeamMemberMarker {

    // 본인 것으로 확인된 이메일만 쓴다(OperatorDirectory와 같은 기준). 바뀐 계정만 고친다.
    private static final String MARK = """
            UPDATE users u SET is_team_member = t.matched
            FROM (SELECT id,
                         COALESCE(lower(account_email) = ANY(list.emails), FALSE)
                             OR (email_verified AND COALESCE(lower(email) = ANY(list.emails), FALSE)) AS matched
                  FROM users, (SELECT string_to_array(?, ',') AS emails) list) t
            WHERE u.id = t.id AND u.is_team_member <> t.matched
            """;

    private final OperatorDirectory operatorDirectory;
    private final JdbcTemplate jdbcTemplate;

    @Scheduled(fixedDelay = 60_000)
    public void mark() {
        jdbcTemplate.update(MARK, String.join(",", operatorDirectory.emails()));
    }
}
