package apptive.fin.notification.scheduler;

import apptive.fin.calendar.entity.PolicyProductRound;
import apptive.fin.calendar.repository.PolicyProductRoundRepository;
import apptive.fin.notification.NotificationProperties;
import apptive.fin.notification.dto.*;
import apptive.fin.notification.dto.DigestEmailData.DigestItem;
import apptive.fin.notification.entity.*;
import apptive.fin.notification.repository.EmailSendLogRepository;
import apptive.fin.notification.repository.NotificationScheduleRepository;
import apptive.fin.notification.repository.SubscriptionRegistrationRepository;
import apptive.fin.notification.service.EmailTemplateService;
import apptive.fin.notification.service.SendDatePlanner;
import apptive.fin.notification.service.UnsubscribeService;
import apptive.fin.search.entity.Product;
import apptive.fin.search.entity.ProductProperty;
import apptive.fin.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * 트랜잭션이 필요한 스케줄 처리 로직을 분리한 헬퍼 클래스.
 * Spring AOP 프록시가 정상 적용되도록 별도 빈으로 분리.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationScheduleTxHelper {

    private static final DateTimeFormatter DATE_LABEL = DateTimeFormatter.ofPattern("M월 d일(E)", Locale.KOREAN);
    private static final DateTimeFormatter LONG_DATE_LABEL = DateTimeFormatter.ofPattern("yyyy년 M월 d일(E)", Locale.KOREAN);
    private static final DateTimeFormatter SHORT_DATE_LABEL = DateTimeFormatter.ofPattern("MM.dd");
    private static final int DIGEST_MAX_ITEMS = 10;
    private static final List<MailType> DIGEST_ORDER = List.of(MailType.DEADLINE, MailType.START, MailType.MATURITY);
    private static final String MY_PAGE_PATH = "/mypage";

    private final NotificationScheduleRepository scheduleRepository;
    private final EmailSendLogRepository sendLogRepository;
    private final EmailTemplateService templateService;
    private final UnsubscribeService unsubscribeService;
    private final PolicyProductRoundRepository roundRepository;
    private final SubscriptionRegistrationRepository registrationRepository;
    private final NotificationProperties properties;

    /**
     * [TX 1] 작업 선점 - SCHEDULED → SENDING 상태 변경
     */
    @Transactional
    public EmailSendContext claimSchedule(Long scheduleId) {
        int updated = scheduleRepository.updateStatusConditionally(
                scheduleId, ScheduleStatus.SCHEDULED, ScheduleStatus.SENDING);

        if (updated == 0) {
            log.debug("Schedule {} already claimed or processed", scheduleId);
            return null;
        }

        NotificationSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new IllegalStateException("Schedule not found: " + scheduleId));

        NotificationSetting setting = schedule.getSetting();
        User user = setting.getUser();
        String email = user.getEmail();

        SkipReason skipReason = checkSkipConditions(user, email);
        if (skipReason != null) {
            return EmailSendContext.skipped(scheduleId, skipReason);
        }

        String unsubscribeUrl = unsubscribeService.generateUnsubscribeUrl(email);
        EmailContent content = buildContent(schedule, unsubscribeUrl);
        if (content == null) {
            log.warn("Schedule {} target {} {} not found, skipping notification",
                    scheduleId, setting.getTargetType(), setting.getTargetId());
            return EmailSendContext.skipped(scheduleId, SkipReason.TARGET_NOT_FOUND);
        }

        return new EmailSendContext(scheduleId, email, content.subject(), content.htmlBody(),
                toMailType(setting.getNotificationType()), unsubscribeUrl, parseDday(schedule.getOffsetLabel()),
                content.digestItem(), null);
    }

    /**
     * 같은 유저의 같은 날 알림 여러 건을 한 통으로 묶는다. 마감(가까운 순) → 시작 → 만기 순으로 최대 10건을 보여준다.
     */
    public EmailSendRequest buildDigest(List<EmailSendContext> contexts) {
        EmailSendContext first = contexts.getFirst();
        List<DigestItem> items = contexts.stream()
                .sorted(Comparator.comparing((EmailSendContext context) -> DIGEST_ORDER.indexOf(context.mailType()))
                        .thenComparing(EmailSendContext::dday))
                .limit(DIGEST_MAX_ITEMS)
                .map(EmailSendContext::digestItem)
                .toList();
        String htmlBody = templateService.buildDigestEmailV2(DigestEmailData.builder()
                .count(contexts.size())
                .baseDateLabel(DATE_LABEL.format(LocalDate.now(SendDatePlanner.KST)))
                .items(items)
                .moreCount(contexts.size() - items.size())
                .allUrl(frontendUrl(MY_PAGE_PATH))
                .manageUrl(frontendUrl(MY_PAGE_PATH))
                .unsubscribeUrl(first.unsubscribeUrl())
                .build());
        return new EmailSendRequest(first.email(), templateService.buildDigestSubject(contexts.size()), htmlBody,
                MailType.DIGEST, first.unsubscribeUrl());
    }

    /**
     * [TX 2] 결과에 따라 SENT/FAILED/SKIPPED 상태 변경 및 로그 저장
     *
     * @param digestKey 여러 알림을 한 통으로 보냈으면 그 메일의 이력을 묶는 키, 단건이면 null
     */
    @Transactional
    public void completeSchedule(EmailSendContext context, EmailSendResult result, String digestKey) {
        Long scheduleId = context.scheduleId();
        NotificationSchedule schedule = scheduleRepository.findById(scheduleId)
                .orElseThrow(() -> new IllegalStateException("Schedule not found: " + scheduleId));

        if (context.skipReason() != null) {
            schedule.markAsSkipped();
            log.info("Schedule {} skipped: {}", scheduleId, context.skipReason());
            return;
        }

        sendLogRepository.save(EmailSendLog.builder()
                .user(schedule.getSetting().getUser())
                .schedule(schedule)
                .toEmail(context.email())
                .digestKey(digestKey)
                .mailType(digestKey != null ? MailType.DIGEST : context.mailType())
                .resendMessageId(result.messageId())
                .status(result.success() ? EmailSendStatus.SENT : EmailSendStatus.FAILED)
                .errorMessage(result.errorMessage())
                .build());

        if (result.success()) {
            schedule.markAsSent();
            log.info("Notification sent to {} for schedule {}", context.email(), scheduleId);
        } else {
            schedule.markAsFailed();
            log.error("Failed to send notification for schedule {}: {}", scheduleId, result.errorMessage());
        }
    }

    private SkipReason checkSkipConditions(User user, String email) {
        if (email == null || email.isBlank()) {
            log.warn("User {} has no email, skipping notification", user.getId());
            return SkipReason.NO_EMAIL;
        }
        if (!user.isEmailVerified()) {
            log.warn("User {} email not verified, skipping notification", user.getId());
            return SkipReason.NOT_VERIFIED;
        }
        if (unsubscribeService.isUnsubscribed(email)) {
            log.info("Email {} is unsubscribed, skipping notification", email);
            return SkipReason.UNSUBSCRIBED;
        }
        return null;
    }

    private int parseDday(String offsetLabel) {
        if (offsetLabel == null || offsetLabel.isBlank()) {
            return 0;
        }
        String numericPart = offsetLabel.replaceAll("[^0-9]", "");
        try {
            return Integer.parseInt(numericPart);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // 대상이 지워졌거나 회차 날짜가 바뀌어 안내할 내용이 맞지 않으면 null
    private EmailContent buildContent(NotificationSchedule schedule, String unsubscribeUrl) {
        NotificationSetting setting = schedule.getSetting();
        int dday = parseDday(schedule.getOffsetLabel());
        LocalDate baseDate = schedule.getSendDate().plusDays(dday);

        return switch (setting.getNotificationType()) {
            case DEADLINE -> roundRepository.findFirstByProductIdAndApplyEndDate(setting.getTargetId(), baseDate)
                    .map(round -> deadlineContent(schedule, round, dday, unsubscribeUrl))
                    .orElse(null);
            case START -> roundRepository.findFirstByProductIdAndApplyStartDate(setting.getTargetId(), baseDate)
                    .map(round -> startContent(round, dday, unsubscribeUrl))
                    .orElse(null);
            case MATURITY -> registrationRepository.findById(setting.getTargetId())
                    .map(registration -> maturityContent(registration, dday, unsubscribeUrl))
                    .orElse(null);
        };
    }

    private EmailContent deadlineContent(NotificationSchedule schedule, PolicyProductRound round, int dday,
                                         String unsubscribeUrl) {
        Product product = round.getProduct();
        String productName = product.getDisplayProductName();
        Optional<NotificationSchedule> next = schedule.getSetting().getSchedules().stream()
                .filter(other -> other.getSendDate().isAfter(schedule.getSendDate()))
                .min(Comparator.comparing(NotificationSchedule::getSendDate));

        return new EmailContent(
                templateService.buildDeadlineSubject(productName, dday),
                templateService.buildDeadlineEmailV2(DeadlineEmailData.builder()
                        .dday(dday)
                        .urgent(dday <= 3)
                        .title(productName)
                        .startDateLabel(DATE_LABEL.format(round.getApplyStartDate()))
                        .endDateLabel(DATE_LABEL.format(round.getApplyEndDate()))
                        .agency(institutionOf(product))
                        .applyMethod(product.getJoinMethod())
                        .ctaUrl(productUrl(product))
                        .allSchedulesUrl(frontendUrl(MY_PAGE_PATH))
                        .manageUrl(frontendUrl(MY_PAGE_PATH))
                        .unsubscribeUrl(unsubscribeUrl)
                        .nextAlertDate(next.map(other -> SHORT_DATE_LABEL.format(other.getSendDate())).orElse(null))
                        .nextAlertDday(next.map(other -> parseDday(other.getOffsetLabel())).orElse(null))
                        .build()),
                DigestItem.builder()
                        .badgeText("마감 D-" + dday)
                        .urgent(dday <= 3)
                        .title(productName)
                        .subText(DATE_LABEL.format(round.getApplyEndDate()) + " 마감")
                        .linkLabel("상세 보기")
                        .linkUrl(productUrl(product))
                        .build());
    }

    private EmailContent startContent(PolicyProductRound round, int dday, String unsubscribeUrl) {
        Product product = round.getProduct();
        String productName = product.getDisplayProductName();
        return new EmailContent(
                templateService.buildStartSubject(productName, dday == 0),
                templateService.buildStartEmailV2(StartEmailData.builder()
                        .isToday(dday == 0)
                        .title(productName)
                        .startDateLabel(DATE_LABEL.format(round.getApplyStartDate()))
                        .endDateLabel(DATE_LABEL.format(round.getApplyEndDate()))
                        .agency(institutionOf(product))
                        .applyMethod(product.getJoinMethod())
                        .ctaUrl(productUrl(product))
                        .allSchedulesUrl(frontendUrl(MY_PAGE_PATH))
                        .manageUrl(frontendUrl(MY_PAGE_PATH))
                        .unsubscribeUrl(unsubscribeUrl)
                        .build()),
                DigestItem.builder()
                        .badgeText(dday == 0 ? "오늘 시작" : "시작 D-" + dday)
                        .title(productName)
                        .subText(DATE_LABEL.format(round.getApplyStartDate()) + " 신청 시작")
                        .linkLabel("상세 보기")
                        .linkUrl(productUrl(product))
                        .build());
    }

    private EmailContent maturityContent(SubscriptionRegistration registration, int dday, String unsubscribeUrl) {
        String productName = registration.getProduct().getDisplayProductName();
        return new EmailContent(
                templateService.buildMaturitySubject(productName, dday),
                templateService.buildMaturityEmailV2(MaturityEmailData.builder()
                        .dday(dday)
                        .productName(productName)
                        .joinDate(LONG_DATE_LABEL.format(registration.getStartDate()))
                        .termLabel(registration.getTermMonths() + "개월")
                        .maturityDateLabel(LONG_DATE_LABEL.format(registration.getMaturityDate()))
                        .compareUrl(frontendUrl("/recommend"))
                        .manageUrl(frontendUrl(MY_PAGE_PATH))
                        .unsubscribeUrl(unsubscribeUrl)
                        .build()),
                DigestItem.builder()
                        .badgeText("만기 D-" + dday)
                        .title(productName)
                        .subText(DATE_LABEL.format(registration.getMaturityDate()) + " 만기")
                        .linkLabel("선택지 비교")
                        .linkUrl(frontendUrl("/recommend"))
                        .build());
    }

    // 캘린더 카드와 같이 가입 가능한 첫 옵션의 제공기관을 쓴다
    private String institutionOf(Product product) {
        return product.getProperties().stream()
                .filter(ProductProperty::isJoinable)
                .map(ProductProperty::providerName)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    private String productUrl(Product product) {
        return frontendUrl("/products/" + product.getId());
    }

    private String frontendUrl(String path) {
        return properties.frontendBaseUrl() + path;
    }

    private MailType toMailType(NotificationType type) {
        return switch (type) {
            case DEADLINE -> MailType.DEADLINE;
            case START -> MailType.START;
            case MATURITY -> MailType.MATURITY;
        };
    }

    enum SkipReason {
        NO_EMAIL, NOT_VERIFIED, UNSUBSCRIBED, TARGET_NOT_FOUND
    }

    private record EmailContent(String subject, String htmlBody, DigestItem digestItem) {}

    record EmailSendContext(
            Long scheduleId,
            String email,
            String subject,
            String htmlBody,
            MailType mailType,
            String unsubscribeUrl,
            int dday,
            DigestItem digestItem,
            SkipReason skipReason
    ) {
        static EmailSendContext skipped(Long scheduleId, SkipReason reason) {
            return new EmailSendContext(scheduleId, null, null, null, null, null, 0, null, reason);
        }

        EmailSendRequest toRequest() {
            return new EmailSendRequest(email, subject, htmlBody, mailType, unsubscribeUrl);
        }

        boolean shouldSend() {
            return skipReason == null;
        }
    }
}
