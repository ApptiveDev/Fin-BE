package apptive.fin.notification.dto;

/** @param verified 이미 확인된 이메일이라 인증 메일 없이 바로 적용했으면 true, 인증 메일을 보냈으면 false */
public record SendVerificationResponse(boolean verified) {}
