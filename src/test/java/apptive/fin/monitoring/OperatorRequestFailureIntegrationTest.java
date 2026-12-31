package apptive.fin.monitoring;

import apptive.fin.auth.util.JwtUtil;
import apptive.fin.support.IntegrationTestSupport;
import apptive.fin.user.UserRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 명단은 application-test.yml의 monitoring.operators
@Transactional
class OperatorRequestFailureIntegrationTest extends IntegrationTestSupport {

    private static final String OPERATOR_EMAIL = "operator@example.com";

    @Autowired private WebApplicationContext applicationContext;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private OperatorFailureRecorder recorder;
    @Autowired private DefaultErrorAttributes errorAttributes;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext).apply(springSecurity()).build();
        jdbcTemplate.update("DELETE FROM operator_request_failure");
    }

    @Test
    void 운영진의_실패한_요청을_이름과_요청과_원인으로_남긴다() throws Exception {
        long operator = createUser(OPERATOR_EMAIL, null, false);

        mockMvc.perform(as(operator, UserRole.RECOMMENDATION, get("/calendar/events").param("from", "secret-value")))
                .andExpect(status().isBadRequest());

        Map<String, Object> failure = failures().getFirst();
        assertThat(failure.get("operator_name")).isEqualTo("운영자");
        assertThat(failure.get("request").toString()).contains("GET /calendar/events").doesNotContain("secret-value");
        assertThat(failure.get("status")).isEqualTo(400);
        assertThat(failure.get("error_code")).isNotNull();
        assertThat(failure.get("reason").toString()).isNotBlank();
        assertThat(failure.get("exception").toString()).contains("Exception");
    }

    @Test
    void 권한이_없어_막힌_요청도_남긴다() throws Exception {
        long operator = createUser(OPERATOR_EMAIL, null, false);

        mockMvc.perform(as(operator, UserRole.BEFORE_AGREED, get("/favorites"))).andExpect(status().isForbidden());

        assertThat(failures()).singleElement().satisfies(failure -> {
            assertThat(failure.get("status")).isEqualTo(403);
            assertThat(failure.get("reason")).isNotNull();
        });
    }

    @Test
    void 성공한_요청과_운영진이_아닌_사람의_실패는_남기지_않는다() throws Exception {
        long operator = createUser(OPERATOR_EMAIL, null, false);
        long member = createUser("member@example.com", null, false);
        long impostor = createUser(null, OPERATOR_EMAIL, false);

        mockMvc.perform(as(operator, UserRole.RECOMMENDATION, get("/api/categories"))).andExpect(status().isOk());
        for (long user : new long[]{member, impostor}) {
            mockMvc.perform(as(user, UserRole.RECOMMENDATION, get("/calendar/events").param("from", "x")))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/search/products").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());

        assertThat(failures()).isEmpty();
    }

    @Test
    void 인증한_알림_이메일로도_운영진을_알아본다() throws Exception {
        long kakaoOperator = createUser(null, OPERATOR_EMAIL, true);

        mockMvc.perform(as(kakaoOperator, UserRole.RECOMMENDATION, get("/calendar/events").param("from", "x")))
                .andExpect(status().isBadRequest());

        assertThat(failures()).hasSize(1);
    }

    @Test
    void 서버_오류는_예외_메시지_없이_종류와_위치를_남기고_90일이_지난_기록은_지운다() {
        long operator = createUser(OPERATOR_EMAIL, null, false);
        jdbcTemplate.update("INSERT INTO operator_request_failure (operator_name, request, status, occurred_at) "
                + "VALUES ('운영자', '오래된 요청', 500, now() - interval '91 days')");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/favorites");
        errorAttributes.resolveException(request, new MockHttpServletResponse(), null,
                new IllegalStateException("개인정보가 섞일 수 있는 메시지"));

        recorder.record(operator, request, 500);

        assertThat(failures()).singleElement().satisfies(failure -> {
            assertThat(failure.get("request")).isEqualTo("GET /favorites");
            assertThat(failure.get("exception").toString())
                    .startsWith("IllegalStateException (OperatorRequestFailureIntegrationTest.java:")
                    .doesNotContain("개인정보");
        });
    }

    private MockHttpServletRequestBuilder as(long user, UserRole role, MockHttpServletRequestBuilder request) {
        return request.header(HttpHeaders.AUTHORIZATION,
                "Bearer " + jwtUtil.generateAccessToken(String.valueOf(user), role, role.canUseRecommendation()));
    }

    private List<Map<String, Object>> failures() {
        return jdbcTemplate.queryForList("SELECT * FROM operator_request_failure");
    }

    private long createUser(String accountEmail, String email, boolean verified) {
        return jdbcTemplate.queryForObject("INSERT INTO users (name, provider, provider_id, user_role, account_email, email, email_verified) "
                        + "VALUES ('log', 'google', ?, 'RECOMMENDATION', ?, ?, ?) RETURNING id",
                Long.class, "op-" + System.nanoTime(), accountEmail, email, verified);
    }
}
