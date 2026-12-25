package apptive.fin.notification;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.global.error.BusinessException;
import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.dto.EmailStatusResponse;
import apptive.fin.notification.scheduler.UnverifiedSettingCleanupScheduler;
import apptive.fin.notification.service.EmailVerificationService;
import apptive.fin.support.IntegrationTestSupport;
import apptive.fin.user.UserErrorCode;
import apptive.fin.user.UserRole;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import apptive.fin.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EmailVerificationIntegrationTest extends IntegrationTestSupport {

    private static final Pattern TOKEN = Pattern.compile("verify\\?token(?:=|&#x3D;)([\\w-]+)");
    private static final String NEW_EMAIL = "verify-new@example.com";

    @Autowired private EmailVerificationService emailVerificationService;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserService userService;
    @Autowired private UnverifiedSettingCleanupScheduler cleanupScheduler;
    @Autowired private WebApplicationContext applicationContext;
    @MockitoBean private EmailSendPort emailSendPort;

    private Long userId;

    @BeforeEach
    void setUp() {
        given(emailSendPort.send(any())).willReturn(EmailSendResult.success("message-id"));
        userId = saveUser("verify-1", null);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM users WHERE provider_id LIKE 'verify-%'");
        jdbcTemplate.update("DELETE FROM email_send_log WHERE to_email = ?", NEW_EMAIL);
    }

    @Test
    void 이미_인증한_링크를_다시_눌러도_인증_완료다() {
        String token = sendAndGetToken();
        emailVerificationService.verifyEmail(token);
        // 24시간이 지난 뒤에 눌러도 같다
        jdbcTemplate.update("UPDATE email_verification SET expires_at = now() - interval '1 day' WHERE user_id = ?", userId);

        emailVerificationService.verifyEmail(token);

        assertVerified(NEW_EMAIL, true);
    }

    @Test
    void 이메일을_바꾼_뒤_예전_링크를_누르면_실패하고_이메일은_그대로다() {
        String token = sendAndGetToken();
        emailVerificationService.verifyEmail(token);
        jdbcTemplate.update("UPDATE users SET email = 'verify-other@example.com' WHERE id = ?", userId);

        assertError(() -> emailVerificationService.verifyEmail(token), NotificationErrorCode.INVALID_TOKEN);
        assertVerified("verify-other@example.com", true);
    }

    @Test
    void 다른_계정이_쓰는_이메일로는_인증_메일을_보내지_않는다() {
        saveUser("verify-2", NEW_EMAIL);

        assertError(() -> emailVerificationService.sendVerificationEmail(userId, NEW_EMAIL),
                UserErrorCode.EMAIL_ALREADY_EXISTS);
        verify(emailSendPort, never()).send(any());
    }

    @Test
    void 인증_메일을_보낸_뒤_다른_계정이_등록한_이메일은_인증되지_않는다() {
        String token = sendAndGetToken();
        saveUser("verify-2", NEW_EMAIL);

        assertError(() -> emailVerificationService.verifyEmail(token), UserErrorCode.EMAIL_ALREADY_EXISTS);
        assertVerified(null, false);
    }

    @Test
    void 대소문자만_다른_이메일도_다른_계정이_쓰면_막는다() {
        saveUser("verify-2", NEW_EMAIL.toUpperCase());

        assertError(() -> emailVerificationService.sendVerificationEmail(userId, NEW_EMAIL),
                UserErrorCode.EMAIL_ALREADY_EXISTS);
    }

    @Test
    void 구글_계정_이메일로_되돌리면_메일_없이_바로_적용하고_대기_중이던_인증은_취소한다() {
        jdbcTemplate.update("""
                UPDATE users SET email = 'verify-other@example.com', email_verified = TRUE,
                account_email = 'verify-google@example.com' WHERE id = ?""", userId);
        String pendingToken = sendAndGetToken();
        assertThat(emailVerificationService.getEmailStatus(userId))
                .isEqualTo(new EmailStatusResponse("verify-other@example.com", true, NEW_EMAIL));

        assertThat(emailVerificationService.sendVerificationEmail(userId, "Verify-Google@example.com")).isTrue();

        verify(emailSendPort, times(1)).send(any());
        assertThat(emailVerificationService.getEmailStatus(userId))
                .isEqualTo(new EmailStatusResponse("verify-google@example.com", true, null));
        assertError(() -> emailVerificationService.verifyEmail(pendingToken), NotificationErrorCode.INVALID_TOKEN);
    }

    @Test
    void 새_이메일을_인증하기_전까지는_기존_이메일을_그대로_쓴다() {
        jdbcTemplate.update("UPDATE users SET email = 'verify-other@example.com', email_verified = TRUE WHERE id = ?", userId);
        String token = sendAndGetToken();
        assertVerified("verify-other@example.com", true);

        emailVerificationService.verifyEmail(token);

        assertThat(emailVerificationService.getEmailStatus(userId))
                .isEqualTo(new EmailStatusResponse(NEW_EMAIL, true, null));
    }

    @Test
    void 만료된_링크와_7일이_지나_취소된_링크를_구분한다() {
        String token = sendAndGetToken();
        age(2);
        assertError(() -> emailVerificationService.verifyEmail(token), NotificationErrorCode.VERIFICATION_LINK_EXPIRED);

        // 만료된 링크로 로그인 없이 다시 받을 수 있다
        assertThat(emailVerificationService.resendByToken(token)).isEqualTo("ve***@example.com");
        verify(emailSendPort, times(2)).send(any());
        assertError(() -> emailVerificationService.resendByToken(token), NotificationErrorCode.RESEND_COOLDOWN);

        age(8);
        assertError(() -> emailVerificationService.verifyEmail(token), NotificationErrorCode.VERIFICATION_CANCELED);
        assertError(() -> emailVerificationService.resendByToken(token), NotificationErrorCode.VERIFICATION_CANCELED);
    }

    @Test
    void 재발송은_로그인_없이_되고_상태_조회는_로그인이_필요하다() throws Exception {
        String token = sendAndGetToken();
        age(2);
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext).apply(springSecurity()).build();

        mockMvc.perform(post("/notifications/email/resend-verification").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\": \"" + token + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.maskedEmail").value("ve***@example.com"));
        mockMvc.perform(get("/notifications/email")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/notifications/email").with(user(new AuthUserDetails(userId, UserRole.RECOMMENDATION))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.pendingEmail").value(NEW_EMAIL));
    }

    @Test
    void 칠일간_한_번도_인증하지_않은_유저의_알림만_취소한다() {
        saveOldSetting(userId);
        cleanupScheduler.cancelUnverifiedSettings();
        assertThat(settingCount(userId)).as("인증 메일을 보낸 적 없음").isEqualTo(1);

        String token = sendAndGetToken();
        age(6);
        cleanupScheduler.cancelUnverifiedSettings();
        assertThat(settingCount(userId)).as("6일째").isEqualTo(1);

        Long verifiedBefore = saveUser("verify-2", null);
        saveOldSetting(verifiedBefore);
        jdbcTemplate.update("""
                INSERT INTO email_verification (user_id, email, token_hash, expires_at, used_at, last_sent_at, created_at)
                VALUES (?, 'verify-old@example.com', 'x', now(), now(), now(), now() - interval '20 day')""", verifiedBefore);
        age(8);
        cleanupScheduler.cancelUnverifiedSettings();
        assertThat(settingCount(userId)).as("8일째").isZero();
        assertThat(settingCount(verifiedBefore)).as("인증한 적 있음").isEqualTo(1);
        assertError(() -> emailVerificationService.verifyEmail(token), NotificationErrorCode.VERIFICATION_CANCELED);
    }

    @Test
    void 탈퇴하면_발송_이력도_지운다() {
        sendAndGetToken();
        assertThat(sendLogCount()).isEqualTo(1);

        userService.deleteUser(userId);

        assertThat(sendLogCount()).isZero();
    }

    private void age(int days) {
        jdbcTemplate.update("""
                UPDATE email_verification SET created_at = now() - make_interval(days => ?),
                last_sent_at = now() - make_interval(days => ?), expires_at = now() - make_interval(days => ?)
                WHERE user_id = ?""", days, days, days - 1, userId);
    }

    private void saveOldSetting(Long id) {
        jdbcTemplate.update("""
                INSERT INTO notification_setting (user_id, target_id, target_type, notification_type, status, created_at)
                VALUES (?, 1, 'ROUND', 'DEADLINE', 'ACTIVE', now() - interval '10 day')""", id);
    }

    private int settingCount(Long id) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM notification_setting WHERE user_id = ?", Integer.class, id);
    }

    private int sendLogCount() {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM email_send_log WHERE to_email = ?", Integer.class, NEW_EMAIL);
    }

    private Long saveUser(String providerId, String email) {
        return userRepository.save(User.builder().name("유저").email(email)
                .provider("kakao").providerId(providerId).userRole(UserRole.RECOMMENDATION).build()).getId();
    }

    private String sendAndGetToken() {
        emailVerificationService.sendVerificationEmail(userId, NEW_EMAIL);
        ArgumentCaptor<EmailSendRequest> captor = ArgumentCaptor.forClass(EmailSendRequest.class);
        verify(emailSendPort).send(captor.capture());
        Matcher matcher = TOKEN.matcher(captor.getValue().htmlBody());
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }

    private void assertVerified(String email, boolean verified) {
        User user = userRepository.findById(userId).orElseThrow();
        assertThat(user.getEmail()).isEqualTo(email);
        assertThat(user.isEmailVerified()).isEqualTo(verified);
    }

    private static void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable call,
                                    apptive.fin.global.error.ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
