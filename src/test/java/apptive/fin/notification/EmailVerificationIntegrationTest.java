package apptive.fin.notification;

import apptive.fin.global.error.BusinessException;
import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.service.EmailVerificationService;
import apptive.fin.support.IntegrationTestSupport;
import apptive.fin.user.UserErrorCode;
import apptive.fin.user.UserRole;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class EmailVerificationIntegrationTest extends IntegrationTestSupport {

    private static final Pattern TOKEN = Pattern.compile("verify\\?token(?:=|&#x3D;)([\\w-]+)");
    private static final String NEW_EMAIL = "verify-new@example.com";

    @Autowired private EmailVerificationService emailVerificationService;
    @Autowired private UserRepository userRepository;
    @Autowired private JdbcTemplate jdbcTemplate;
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
