package apptive.fin.notification.dto;

import apptive.fin.notification.entity.MailType;

/** @param unsubscribeUrl 메일 앱의 원클릭 수신거부 주소. 인증 메일처럼 수신거부가 없으면 null */
public record EmailSendRequest(
        String to,
        String subject,
        String htmlBody,
        MailType mailType,
        String unsubscribeUrl
) {
    public static EmailSendRequest of(String to, String subject, String htmlBody, MailType mailType) {
        return new EmailSendRequest(to, subject, htmlBody, mailType, null);
    }
}
