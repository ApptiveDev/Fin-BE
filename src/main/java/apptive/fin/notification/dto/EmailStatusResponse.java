package apptive.fin.notification.dto;

/**
 * 알림 받을 이메일 상태.
 *
 * @param email        지금 등록된 이메일. 없으면 null
 * @param verified     email이 확인됐는지
 * @param pendingEmail 인증 메일을 보내고 기다리는 이메일. 없으면 null
 */
public record EmailStatusResponse(String email, boolean verified, String pendingEmail) {}
