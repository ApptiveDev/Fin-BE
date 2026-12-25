package apptive.fin.notification.dto;

/** @param maskedEmail 인증 메일을 다시 보낸 주소. 로그인 없이 열리는 화면이라 가려서 준다. */
public record ResendVerificationResponse(String maskedEmail) {}
