package apptive.fin.notification.repository;

import apptive.fin.notification.entity.NotificationSetting;
import apptive.fin.notification.entity.NotificationType;
import apptive.fin.notification.entity.TargetType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface NotificationSettingRepository extends JpaRepository<NotificationSetting, Long> {

    List<NotificationSetting> findByUserId(Long userId);

    Optional<NotificationSetting> findByUserIdAndTargetIdAndTargetTypeAndNotificationType(
            Long userId, Long targetId, TargetType targetType, NotificationType notificationType);

    @Query("""
            SELECT DISTINCT s FROM NotificationSetting s
            LEFT JOIN FETCH s.schedules
            WHERE s.user.id = :userId AND s.targetType = :targetType
            """)
    List<NotificationSetting> findByUserIdAndTargetTypeWithSchedules(
            @Param("userId") Long userId, @Param("targetType") TargetType targetType);

    List<NotificationSetting> findByTargetIdAndTargetType(Long targetId, TargetType targetType);
}
