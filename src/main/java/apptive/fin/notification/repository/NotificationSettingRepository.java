package apptive.fin.notification.repository;

import apptive.fin.notification.entity.NotificationSetting;
import apptive.fin.notification.entity.NotificationType;
import apptive.fin.notification.entity.TargetType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface NotificationSettingRepository extends JpaRepository<NotificationSetting, Long> {

    @Query("""
            SELECT DISTINCT s FROM NotificationSetting s
            LEFT JOIN FETCH s.schedules
            WHERE s.user.id = :userId
            ORDER BY s.id
            """)
    List<NotificationSetting> findByUserIdWithSchedules(@Param("userId") Long userId);

    Optional<NotificationSetting> findByUserIdAndTargetIdAndTargetTypeAndNotificationType(
            Long userId, Long targetId, TargetType targetType, NotificationType notificationType);

    @Query("""
            SELECT DISTINCT s FROM NotificationSetting s
            LEFT JOIN FETCH s.schedules
            WHERE s.user.id = :userId AND s.targetType = :targetType
            """)
    List<NotificationSetting> findByUserIdAndTargetTypeWithSchedules(
            @Param("userId") Long userId, @Param("targetType") TargetType targetType);

    // 인증한 적이 있는 유저(이메일을 바꾸는 중 등)와 최근에 인증 메일을 다시 받은 유저는 제외한다
    @Modifying
    @Query("""
            DELETE FROM NotificationSetting s
            WHERE s.createdAt < :cutoff
              AND s.user.id IN (
                SELECT u.id FROM User u
                WHERE u.emailVerified = FALSE
                  AND EXISTS (SELECT 1 FROM EmailVerification sent WHERE sent.user.id = u.id)
                  AND NOT EXISTS (
                    SELECT 1 FROM EmailVerification ev
                    WHERE ev.user.id = u.id AND (ev.usedAt IS NOT NULL OR ev.createdAt >= :cutoff)))
            """)
    int deleteUnverifiedBefore(@Param("cutoff") Instant cutoff);

    List<NotificationSetting> findByTargetIdAndTargetType(Long targetId, TargetType targetType);
}
