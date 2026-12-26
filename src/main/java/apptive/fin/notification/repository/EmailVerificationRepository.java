package apptive.fin.notification.repository;

import apptive.fin.notification.entity.EmailVerification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EmailVerificationRepository extends JpaRepository<EmailVerification, Long> {

    Optional<EmailVerification> findByTokenHash(String tokenHash);

    @Query("SELECT ev FROM EmailVerification ev WHERE ev.user.id = :userId AND ev.email = :email AND ev.usedAt IS NULL ORDER BY ev.createdAt DESC, ev.id DESC LIMIT 1")
    Optional<EmailVerification> findLatestByUserIdAndEmail(@Param("userId") Long userId, @Param("email") String email);

    @Query("SELECT ev FROM EmailVerification ev JOIN FETCH ev.user WHERE ev.tokenPrefix = :prefix")
    List<EmailVerification> findByTokenPrefix(@Param("prefix") String prefix);

    Optional<EmailVerification> findFirstByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    void deleteByUserIdAndUsedAtIsNull(Long userId);

    void deleteByUserId(Long userId);
}
