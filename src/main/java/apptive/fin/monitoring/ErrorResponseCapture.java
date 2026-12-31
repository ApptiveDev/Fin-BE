package apptive.fin.monitoring;

import apptive.fin.global.error.ErrorResponseDto;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

// 유저에게 내려간 오류 코드와 메시지를 OperatorFailureFilter가 읽을 수 있게 요청에 남긴다.
@RestControllerAdvice
public class ErrorResponseCapture implements ResponseBodyAdvice<Object> {

    static final String ATTRIBUTE = ErrorResponseCapture.class.getName();

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public @Nullable Object beforeBodyWrite(
            @Nullable Object body, MethodParameter returnType, MediaType contentType,
            Class<? extends HttpMessageConverter<?>> converterType,
            ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof ErrorResponseDto && request instanceof ServletServerHttpRequest servletRequest) {
            servletRequest.getServletRequest().setAttribute(ATTRIBUTE, body);
        }
        return body;
    }
}
