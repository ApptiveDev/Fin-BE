package apptive.fin.monitoring;

import apptive.fin.global.properties.MonitoringProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

// 운영진 명단(MONITORING_OPERATORS, "이름:이메일,이름:이메일"). 저장소가 공개라 이메일은 코드에 두지 않는다.
@Slf4j
@Component
public class OperatorDirectory {

    // 알림 이메일은 아무 주소나 적을 수 있어, 본인 것으로 확인된 이메일만 쓴다.
    private static final String CONFIRMED_EMAILS = """
            SELECT lower(account_email) FROM users WHERE id = ? AND account_email IS NOT NULL
            UNION
            SELECT lower(email) FROM users WHERE id = ? AND email IS NOT NULL AND email_verified
            """;

    private final Map<String, String> nameByEmail;
    private final JdbcTemplate jdbcTemplate;

    public OperatorDirectory(MonitoringProperties properties, JdbcTemplate jdbcTemplate) {
        this.nameByEmail = parse(properties.operators());
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<String> findName(Long userId) {
        if (nameByEmail.isEmpty()) {
            return Optional.empty();
        }
        return jdbcTemplate.queryForList(CONFIRMED_EMAILS, String.class, userId, userId).stream()
                .map(nameByEmail::get)
                .filter(Objects::nonNull)
                .findFirst();
    }

    Set<String> emails() {
        return nameByEmail.keySet();
    }

    static Map<String, String> parse(String operators) {
        Map<String, String> result = new HashMap<>();
        if (operators == null || operators.isBlank()) {
            return result;
        }
        for (String entry : List.of(operators.split(","))) {
            String[] parts = entry.split(":", 2);
            if (parts.length < 2 || parts[0].isBlank() || !parts[1].contains("@")) {
                // 이메일이 로그에 남지 않게 내용은 찍지 않는다
                log.warn("MONITORING_OPERATORS에 '이름:이메일' 형식이 아닌 항목이 있어 건너뜁니다.");
                continue;
            }
            result.put(parts[1].trim().toLowerCase(Locale.ROOT), parts[0].trim());
        }
        return result;
    }
}
