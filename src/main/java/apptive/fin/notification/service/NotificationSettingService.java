package apptive.fin.notification.service;

import apptive.fin.calendar.entity.PolicyProductRound;
import apptive.fin.calendar.repository.PolicyProductRoundRepository;
import apptive.fin.global.error.BusinessException;
import apptive.fin.notification.NotificationErrorCode;
import apptive.fin.notification.dto.NotificationSettingRequest;
import apptive.fin.notification.dto.NotificationSettingResponse;
import apptive.fin.notification.entity.NotificationSchedule;
import apptive.fin.notification.entity.NotificationSetting;
import apptive.fin.notification.entity.NotificationType;
import apptive.fin.notification.entity.SubscriptionRegistration;
import apptive.fin.notification.entity.TargetType;
import apptive.fin.notification.repository.NotificationSettingRepository;
import apptive.fin.notification.repository.SubscriptionRegistrationRepository;
import apptive.fin.notification.service.SendDatePlanner.SendDate;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationSettingService {

    private static final int MAX_RECEIVING_SETTINGS = 30;
    private static final List<Integer> DEADLINE_OFFSETS = List.of(7, 3, 1);
    private static final List<Integer> START_OFFSETS = List.of(1, 0);
    private static final List<Integer> MATURITY_OFFSETS = List.of(30, 7);

    private final NotificationSettingRepository settingRepository;
    private final SubscriptionRegistrationRepository registrationRepository;
    private final PolicyProductRoundRepository roundRepository;
    private final UserRepository userRepository;

    @Transactional
    public NotificationSettingResponse createSetting(Long userId, NotificationSettingRequest original) {
        NotificationSettingRequest request = replaceMissedStartWithDeadline(original);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.USER_NOT_FOUND));

        // 중복 체크
        settingRepository.findByUserIdAndTargetIdAndTargetTypeAndNotificationType(
                userId, request.targetId(), request.targetType(), request.notificationType()
        ).ifPresent(existing -> {
            if (existing.hasRemaining(today())) {
                throw new BusinessException(NotificationErrorCode.SETTING_ALREADY_EXISTS);
            }
            // 지난 회차의 끝난 알림이 남아 있으면 다음 회차를 설정할 수 있게 지운다
            settingRepository.delete(existing);
            settingRepository.flush();
        });
        validateLimit(userId);

        List<SendDate> sendDates = planSendDates(userId, request);
        if (sendDates.isEmpty()) {
            throw new BusinessException(NotificationErrorCode.NO_REMAINING_SEND_DATE);
        }

        NotificationSetting setting = saveSetting(
                user, request.targetId(), request.targetType(), request.notificationType(), sendDates);
        return NotificationSettingResponse.from(setting);
    }

    /** 가입 상품의 만기 알림(D-30, D-7)을 설정한다. 남은 발송 시점이 없으면 설정하지 않고 null을 돌려준다. */
    @Transactional
    public NotificationSetting createMaturitySetting(SubscriptionRegistration registration) {
        List<SendDate> sendDates = planMaturity(registration.getMaturityDate());
        if (sendDates.isEmpty()) {
            return null;
        }
        return saveSetting(registration.getUser(), registration.getId(),
                TargetType.SUBSCRIPTION, NotificationType.MATURITY, sendDates);
    }

    /**
     * 만기일이 바뀐 가입 상품의 발송 일정을 다시 잡는다. 꺼 둔 알림은 꺼진 상태를 유지한다.
     * 설정이 없으면 유저가 지웠거나 보낼 시점이 이미 모두 지났던 것이다. 지운 알림은 되살리지 않고, 후자만 새로 설정한다.
     */
    @Transactional
    public NotificationSetting rescheduleMaturitySetting(SubscriptionRegistration registration,
                                                         LocalDate previousMaturityDate) {
        NotificationSetting setting = findMaturitySetting(registration).orElse(null);
        if (previousMaturityDate.equals(registration.getMaturityDate())) {
            return setting;
        }
        if (setting == null) {
            boolean deletedByUser = !planMaturity(previousMaturityDate).isEmpty();
            return deletedByUser ? null : createMaturitySetting(registration);
        }

        List<SendDate> sendDates = planMaturity(registration.getMaturityDate());
        if (sendDates.isEmpty()) {
            settingRepository.delete(setting);
            return null;
        }
        // (setting_id, send_date)가 유니크라 이전 일정을 먼저 지우고 새 일정을 넣는다
        setting.getSchedules().removeIf(NotificationSchedule::isScheduled);
        settingRepository.flush();
        addSchedules(setting, sendDates);
        settingRepository.flush();
        return setting;
    }

    @Transactional
    public void deleteMaturitySetting(SubscriptionRegistration registration) {
        findMaturitySetting(registration).ifPresent(settingRepository::delete);
    }

    /** 가입 상품 ID별 만기 알림 설정 */
    @Transactional(readOnly = true)
    public Map<Long, NotificationSetting> getMaturitySettings(Long userId) {
        return settingRepository.findByUserIdAndTargetTypeWithSchedules(userId, TargetType.SUBSCRIPTION).stream()
                .collect(Collectors.toMap(NotificationSetting::getTargetId, Function.identity()));
    }

    @Transactional(readOnly = true)
    public List<NotificationSettingResponse> getSettings(Long userId) {
        return settingRepository.findByUserIdWithSchedules(userId).stream()
                .filter(setting -> setting.hasRemaining(today()))
                .map(NotificationSettingResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public NotificationSettingResponse getSetting(Long userId, Long settingId) {
        NotificationSetting setting = settingRepository.findById(settingId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.SETTING_NOT_FOUND));

        if (!setting.getUser().getId().equals(userId)) {
            throw new BusinessException(NotificationErrorCode.SETTING_NOT_FOUND);
        }

        return NotificationSettingResponse.from(setting);
    }

    @Transactional
    public void deleteSetting(Long userId, Long settingId) {
        NotificationSetting setting = settingRepository.findById(settingId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.SETTING_NOT_FOUND));

        if (!setting.getUser().getId().equals(userId)) {
            throw new BusinessException(NotificationErrorCode.SETTING_NOT_FOUND);
        }

        settingRepository.delete(setting);
        log.info("Deleted notification setting {} for user {}", settingId, userId);
    }

    @Transactional
    public NotificationSettingResponse toggleSetting(Long userId, Long settingId) {
        NotificationSetting setting = settingRepository.findById(settingId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.SETTING_NOT_FOUND));

        if (!setting.getUser().getId().equals(userId)) {
            throw new BusinessException(NotificationErrorCode.SETTING_NOT_FOUND);
        }

        if (setting.isActive()) {
            setting.deactivate();
        } else {
            validateLimit(userId);
            setting.activate();
        }

        log.info("Toggled notification setting {} to {} for user {}", settingId, setting.getStatus(), userId);
        return NotificationSettingResponse.from(setting);
    }

    /** 시작 알림 시점이 모두 지났으면 같은 회차의 마감 알림으로 바꾼다. 그 밖의 요청은 그대로 돌려준다. */
    private NotificationSettingRequest replaceMissedStartWithDeadline(NotificationSettingRequest request) {
        if (request.notificationType() != NotificationType.START || request.targetType() != TargetType.ROUND) {
            return request;
        }
        if (request.startDate() == null) {
            throw new BusinessException(NotificationErrorCode.START_DATE_REQUIRED);
        }
        PolicyProductRound round = roundRepository
                .findFirstByProductIdAndApplyStartDate(request.targetId(), request.startDate())
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.TARGET_NOT_FOUND));
        if (!planStart(request.startDate()).isEmpty()) {
            return request;
        }
        return new NotificationSettingRequest(
                request.targetId(), TargetType.ROUND, NotificationType.DEADLINE, round.getApplyEndDate(), null);
    }

    // 지금은 1계층 정책상품의 시작·마감 알림과 가입 상품의 만기 알림만 보낼 수 있다.
    // ROUND의 targetId는 회차 ID가 아니라 상품 ID이고, 회차는 시작일이나 마감일로 구분한다.
    private List<SendDate> planSendDates(Long userId, NotificationSettingRequest request) {
        if (request.notificationType() == NotificationType.DEADLINE && request.targetType() == TargetType.ROUND) {
            validateDeadlineDate(request.deadlineDate());
            if (!roundRepository.existsByProductIdAndApplyEndDate(request.targetId(), request.deadlineDate())) {
                throw new BusinessException(NotificationErrorCode.TARGET_NOT_FOUND);
            }
            return SendDatePlanner.plan(request.deadlineDate(), DEADLINE_OFFSETS, now());
        }
        if (request.notificationType() == NotificationType.START && request.targetType() == TargetType.ROUND) {
            return planStart(request.startDate());
        }
        if (request.notificationType() == NotificationType.MATURITY && request.targetType() == TargetType.SUBSCRIPTION) {
            SubscriptionRegistration registration = registrationRepository.findByIdAndUserId(request.targetId(), userId)
                    .orElseThrow(() -> new BusinessException(NotificationErrorCode.TARGET_NOT_FOUND));
            return planMaturity(registration.getMaturityDate());
        }
        throw new BusinessException(NotificationErrorCode.UNSUPPORTED_NOTIFICATION);
    }

    private NotificationSetting saveSetting(User user, Long targetId, TargetType targetType,
                                            NotificationType notificationType, List<SendDate> sendDates) {
        NotificationSetting setting = NotificationSetting.builder()
                .user(user)
                .targetId(targetId)
                .targetType(targetType)
                .notificationType(notificationType)
                .build();
        addSchedules(setting, sendDates);
        settingRepository.save(setting);
        log.info("Created notification setting {} with {} schedules for user {}",
                setting.getId(), sendDates.size(), user.getId());
        return setting;
    }

    private void addSchedules(NotificationSetting setting, List<SendDate> sendDates) {
        sendDates.forEach(sendDate -> setting.getSchedules().add(NotificationSchedule.builder()
                .setting(setting)
                .sendDate(sendDate.date())
                .offsetLabel(sendDate.label())
                .build()));
    }

    private Optional<NotificationSetting> findMaturitySetting(SubscriptionRegistration registration) {
        return settingRepository.findByUserIdAndTargetIdAndTargetTypeAndNotificationType(
                registration.getUser().getId(), registration.getId(), TargetType.SUBSCRIPTION, NotificationType.MATURITY);
    }

    private List<SendDate> planStart(LocalDate startDate) {
        return SendDatePlanner.plan(startDate, START_OFFSETS, now());
    }

    private List<SendDate> planMaturity(LocalDate maturityDate) {
        return SendDatePlanner.plan(maturityDate, MATURITY_OFFSETS, now());
    }

    // 가입 상품을 등록할 때 자동으로 만드는 만기 알림은 한도와 상관없이 설정한다
    private void validateLimit(Long userId) {
        long receiving = settingRepository.findByUserIdWithSchedules(userId).stream()
                .filter(setting -> setting.isActive() && setting.hasRemaining(today()))
                .count();
        if (receiving >= MAX_RECEIVING_SETTINGS) {
            throw new BusinessException(NotificationErrorCode.NOTIFICATION_LIMIT_EXCEEDED);
        }
    }

    private void validateDeadlineDate(LocalDate deadlineDate) {
        if (deadlineDate == null || !deadlineDate.isAfter(now().toLocalDate())) {
            throw new BusinessException(NotificationErrorCode.INVALID_DEADLINE_DATE);
        }
    }

    private static LocalDate today() {
        return now().toLocalDate();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(SendDatePlanner.KST);
    }
}
