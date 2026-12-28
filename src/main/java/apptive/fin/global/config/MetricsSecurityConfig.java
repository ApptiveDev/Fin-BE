package apptive.fin.global.config;

import apptive.fin.global.properties.MonitoringProperties;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

// nginx가 모든 경로를 backend로 넘기므로 지표 주소도 외부에서 닿는다.
// 유저 JWT가 아니라 Grafana Cloud에만 준 토큰으로 막는다.
@Configuration
@RequiredArgsConstructor
public class MetricsSecurityConfig {

    private static final String BEARER_PREFIX = "Bearer ";

    private final MonitoringProperties monitoringProperties;

    @Bean
    @Order(1)
    public SecurityFilterChain metricsSecurityFilterChain(HttpSecurity http) {
        http
                .securityMatcher("/actuator/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().access((authentication, context) ->
                        new AuthorizationDecision(hasMetricsToken(context.getRequest()))))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));

        return http.build();
    }

    private boolean hasMetricsToken(HttpServletRequest request) {
        String expected = monitoringProperties.metricsToken();
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (expected == null || expected.isBlank() || header == null || !header.startsWith(BEARER_PREFIX)) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                header.substring(BEARER_PREFIX.length()).getBytes(StandardCharsets.UTF_8));
    }
}
