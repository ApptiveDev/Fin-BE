package apptive.fin.auth;

import apptive.fin.auth.oauth.OAuth2UserService;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.RequestEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.web.client.RestOperations;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class OAuth2UserServiceTest {

    private static final String GOOGLE_EMAIL = "google@example.com";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final OAuth2UserService service = new OAuth2UserService(userRepository);

    @BeforeEach
    void setUp() {
        RestOperations rest = mock(RestOperations.class);
        given(rest.exchange(any(RequestEntity.class), any(ParameterizedTypeReference.class)))
                .willReturn(ResponseEntity.ok(Map.of(
                        "sub", "1", "name", "유저", "email", GOOGLE_EMAIL, "email_verified", true)));
        service.setRestOperations(rest);
    }

    @Test
    void 구글_유저는_계정_이메일이_바로_인증된다() {
        User user = user(GOOGLE_EMAIL);

        login(user);

        assertThat(user.isEmailVerified()).isTrue();
        assertThat(user.getAccountEmail()).isEqualTo(GOOGLE_EMAIL);
    }

    @Test
    void 알림_이메일을_바꾼_유저는_계정_이메일만_저장하고_인증하지_않는다() {
        User user = user("other@example.com");

        login(user);

        assertThat(user.isEmailVerified()).isFalse();
        assertThat(user.getEmail()).isEqualTo("other@example.com");
        assertThat(user.getAccountEmail()).isEqualTo(GOOGLE_EMAIL);
    }

    @Test
    void 바뀐_것이_없으면_저장하지_않는다() {
        User user = user(GOOGLE_EMAIL);
        user.verifyEmail();
        user.updateAccountEmail(GOOGLE_EMAIL);

        login(user);

        verify(userRepository, never()).save(any());
    }

    private void login(User user) {
        given(userRepository.findByProviderAndProviderId("google", "1")).willReturn(Optional.of(user));
        Instant now = Instant.now();
        service.loadUser(new OAuth2UserRequest(
                CommonOAuth2Provider.GOOGLE.getBuilder("google").clientId("id").clientSecret("secret").build(),
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "token", now, now.plusSeconds(60))));
    }

    private static User user(String email) {
        return User.builder().provider("google").providerId("1").name("유저").email(email).build();
    }
}
