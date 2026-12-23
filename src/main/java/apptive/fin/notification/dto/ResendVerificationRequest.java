package apptive.fin.notification.dto;

import jakarta.validation.constraints.NotBlank;

/** @param token 받은 인증 링크의 토큰 */
public record ResendVerificationRequest(@NotBlank String token) {}
