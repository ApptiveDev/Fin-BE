package apptive.fin.monitoring;

import apptive.fin.auth.security.AuthUserDetails;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

// 권한 부족처럼 컨트롤러에 닿기 전에 막힌 요청도 잡으려고 보안 필터 체인 안(JwtAuthFilter 뒤)에 둔다.
// 빈으로 등록하면 체인 밖에서도 실행되므로 SecurityConfig가 직접 만든다.
@RequiredArgsConstructor
public class OperatorFailureFilter extends OncePerRequestFilter {

    private final OperatorFailureRecorder recorder;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        chain.doFilter(request, response);

        if (response.getStatus() < HttpStatus.BAD_REQUEST.value()) {
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthUserDetails user) {
            recorder.record(user.getId(), request, response.getStatus());
        }
    }
}
