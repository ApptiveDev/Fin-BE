package apptive.fin.notification;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.global.error.GlobalExceptionHandler;
import apptive.fin.notification.controller.NotificationSettingController;
import apptive.fin.notification.service.NotificationSettingService;
import apptive.fin.user.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

class NotificationSettingControllerTest {

    private NotificationSettingService notificationSettingService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        notificationSettingService = mock(NotificationSettingService.class);
        mockMvc = standaloneSetup(new NotificationSettingController(notificationSettingService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 알림설정_조회는_로그인한_사용자의_id로_요청한다() throws Exception {
        // given: JwtAuthFilter가 넣는 것과 같은 principal
        AuthUserDetails principal = new AuthUserDetails(7L, UserRole.RECOMMENDATION);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
        given(notificationSettingService.getSettings(7L)).willReturn(List.of());

        // when & then
        mockMvc.perform(get("/notifications/settings"))
                .andExpect(status().isOk());

        verify(notificationSettingService).getSettings(7L);
    }
}
