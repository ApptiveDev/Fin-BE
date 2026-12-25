package apptive.fin.user;

import apptive.fin.user.entity.User;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class UserEmailVerificationTest {

    @Test
    void 이메일을_바꾸면_인증이_풀리고_같은_주소면_유지된다() {
        User user = User.builder().name("유저").email("old@example.com").provider("google").providerId("1").build();
        user.verifyEmail();

        user.updateEmail("old@example.com");
        assertThat(user.isEmailVerified()).isTrue();

        user.updateEmail("new@example.com");
        assertThat(user.isEmailVerified()).isFalse();
    }
}
