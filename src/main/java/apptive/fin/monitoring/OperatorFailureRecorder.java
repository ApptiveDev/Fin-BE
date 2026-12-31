package apptive.fin.monitoring;

import apptive.fin.auth.AuthErrorCode;
import apptive.fin.global.error.ErrorResponseDto;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.util.Arrays;

// 운영진의 실패한 요청을 "누가 - 무슨 요청 - 실패 원인 - 에러 종류"로 남긴다.
@Slf4j
@Component
@RequiredArgsConstructor
public class OperatorFailureRecorder {

    private static final String BASE_PACKAGE = "apptive.fin.";
    private static final int KEEP_DAYS = 90;

    private final OperatorDirectory operatorDirectory;
    private final ErrorAttributes errorAttributes;
    private final JdbcTemplate jdbcTemplate;

    // 기록에 실패해도 유저 응답에는 영향을 주지 않는다
    public void record(Long userId, HttpServletRequest request, int status) {
        try {
            operatorDirectory.findName(userId).ifPresent(name -> save(name, request, status));
        } catch (RuntimeException e) {
            log.warn("운영진 요청 실패를 기록하지 못했습니다.", e);
        }
    }

    private void save(String operatorName, HttpServletRequest request, int status) {
        ErrorResponseDto error = (ErrorResponseDto) request.getAttribute(ErrorResponseCapture.ATTRIBUTE);
        if (error == null && status == AuthErrorCode.FORBIDDEN.getHttpStatus().value()) {
            // 컨트롤러에 닿기 전에 막힌 요청
            error = ErrorResponseDto.of(AuthErrorCode.FORBIDDEN);
        }
        jdbcTemplate.update("""
                        INSERT INTO operator_request_failure
                            (operator_name, request, status, error_code, reason, exception)
                        VALUES (left(?, 100), left(?, 300), ?, left(?, 50), left(?, 500), left(?, 300))
                        """,
                operatorName, describeRequest(request), status,
                error == null ? null : error.code(),
                error == null ? null : error.message(),
                describeException(errorAttributes.getError(new ServletWebRequest(request))));
        jdbcTemplate.update("DELETE FROM operator_request_failure WHERE occurred_at < now() - make_interval(days => ?)",
                KEEP_DAYS);
    }

    // 주소의 쿼리 값에는 토큰이나 개인정보가 있을 수 있어 경로만 남긴다
    private String describeRequest(HttpServletRequest request) {
        Object handler = request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE);
        if (!(handler instanceof HandlerMethod method)) {
            return request.getMethod() + " " + request.getRequestURI();
        }
        String path = request.getMethod() + " " + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        Operation operation = method.getMethodAnnotation(Operation.class);
        return operation == null || operation.summary().isBlank() ? path : operation.summary() + " (" + path + ")";
    }

    // 예외 메시지에는 입력값이 섞일 수 있어 종류와 코드 위치만 남긴다
    private String describeException(Throwable exception) {
        if (exception == null) {
            return null;
        }
        String type = exception.getClass().getSimpleName();
        return Arrays.stream(exception.getStackTrace())
                .filter(frame -> frame.getClassName().startsWith(BASE_PACKAGE) && frame.getLineNumber() > 0)
                .findFirst()
                .map(frame -> type + " (" + frame.getFileName() + ":" + frame.getLineNumber() + ")")
                .orElse(type);
    }
}
