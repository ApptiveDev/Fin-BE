package apptive.fin.notification.entity;

import apptive.fin.global.entity.BaseTimeEntity;
import apptive.fin.user.entity.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "notification_setting",
        uniqueConstraints = @UniqueConstraint(
                columnNames = {"user_id", "target_id", "target_type", "notification_type"}
        ))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationSetting extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "target_id", nullable = false)
    private Long targetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 30)
    private TargetType targetType;

    @Enumerated(EnumType.STRING)
    @Column(name = "notification_type", nullable = false, length = 30)
    private NotificationType notificationType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SettingStatus status = SettingStatus.ACTIVE;

    @OneToMany(mappedBy = "setting", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<NotificationSchedule> schedules = new ArrayList<>();

    @Builder
    public NotificationSetting(User user, Long targetId, TargetType targetType, NotificationType notificationType) {
        this.user = user;
        this.targetId = targetId;
        this.targetType = targetType;
        this.notificationType = notificationType;
    }

    public void activate() {
        this.status = SettingStatus.ACTIVE;
    }

    public void deactivate() {
        this.status = SettingStatus.INACTIVE;
    }

    /** 앞으로 보낼 알림이 남아 있는지. 없으면 끝난 알림이라 목록에서 빠지고 같은 대상으로 다시 설정할 수 있다. */
    public boolean hasRemaining(LocalDate today) {
        return schedules.stream().anyMatch(schedule -> !schedule.getSendDate().isBefore(today)
                && (schedule.getStatus() == ScheduleStatus.SCHEDULED || schedule.getStatus() == ScheduleStatus.SENDING));
    }

    public boolean isActive() {
        return this.status == SettingStatus.ACTIVE;
    }
}
