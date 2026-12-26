package apptive.fin.notification.repository;

import apptive.fin.notification.entity.EmailSendLog;
import apptive.fin.notification.entity.MailType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface EmailSendLogRepository extends JpaRepository<EmailSendLog, Long> {

    List<EmailSendLog> findByToEmailOrderBySentAtDesc(String toEmail);

    List<EmailSendLog> findByMailTypeAndSentAtAfter(MailType mailType, Instant after);

    @Query("SELECT max(l.sentAt) FROM EmailSendLog l WHERE l.user.id = :userId AND l.mailType = :mailType")
    Optional<Instant> findLastSentAt(@Param("userId") Long userId, @Param("mailType") MailType mailType);

    long countByUserIdAndMailTypeAndSentAtAfter(Long userId, MailType mailType, Instant after);

    long countByToEmailAndMailTypeAndSentAtAfter(String toEmail, MailType mailType, Instant after);
}
