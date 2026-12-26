package apptive.fin.notification.service;

import apptive.fin.global.error.BusinessException;
import apptive.fin.notification.NotificationErrorCode;
import apptive.fin.notification.NotificationProperties;
import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.dto.EmailStatusResponse;
import apptive.fin.notification.entity.EmailSendLog;
import apptive.fin.notification.entity.EmailSendStatus;
import apptive.fin.notification.entity.EmailVerification;
import apptive.fin.notification.entity.MailType;
import apptive.fin.notification.repository.EmailSendLogRepository;
import apptive.fin.notification.repository.EmailVerificationRepository;
import apptive.fin.user.UserErrorCode;
import apptive.fin.user.entity.User;
import apptive.fin.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Locale;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final int TOKEN_EXPIRY_HOURS = 24;
    private static final int TOKEN_PREFIX_LENGTH = 8;
    private static final int RESEND_COOLDOWN_SECONDS = 60;
    // 인증 메일은 유저당, 주소당 24시간 동안 이 수까지만 보낸다 (자정 초기화 대신 이동 구간)
    private static final int DAILY_SEND_LIMIT = 5;
    private static final Duration SEND_LIMIT_WINDOW = Duration.ofHours(24);

    private final EmailVerificationRepository emailVerificationRepository;
    private final UserRepository userRepository;
    private final EmailSendLogRepository emailSendLogRepository;
    private final EmailSendPort emailSendPort;
    private final EmailTemplateService emailTemplateService;
    private final PasswordEncoder passwordEncoder;
    private final NotificationProperties properties;

    /**
     * 알림 받을 이메일을 등록한다. 새 주소는 인증 메일을 보내고, 인증할 때까지 기존 이메일을 그대로 쓴다.
     *
     * @return 이미 확인된 이메일(소셜 계정 이메일, 지금 인증된 이메일)이라 인증 메일 없이 끝났으면 true
     */
    @Transactional
    public boolean sendVerificationEmail(Long userId, String requestedEmail) {
        // 발송 이력을 주소로 세므로 대소문자만 다른 주소를 하나로 맞춘다
        String email = normalize(requestedEmail);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.USER_NOT_FOUND));

        validateNotUsedByOther(user, email);

        if (applyConfirmedEmail(user, email)) {
            return true;
        }

        issueAndSend(user, email);
        return false;
    }

    /**
     * 만료된 인증 링크 화면에서 로그인 없이 다시 보낸다. 받은 링크의 토큰이 있어야 하고, 그 링크의 주소로만 보낸다.
     * 로그인하지 않은 요청이므로 메일만 다시 보내고 알림 이메일이나 대기 중인 인증은 바꾸지 않는다.
     */
    @Transactional
    public String resendByToken(String rawToken) {
        EmailVerification verification = findByToken(rawToken);
        if (verification.isUsed()) {
            throw new BusinessException(NotificationErrorCode.ALREADY_VERIFIED);
        }
        if (verification.isCanceled()) {
            throw new BusinessException(NotificationErrorCode.VERIFICATION_CANCELED);
        }
        // 새 링크는 받은 메일함으로만 가므로, 가장 최근 링크로만 다시 보내게 하면 유출된 링크 하나로는 한 번만 보낼 수 있다
        boolean latest = emailVerificationRepository
                .findLatestByUserIdAndEmail(verification.getUser().getId(), verification.getEmail())
                .map(found -> found.getId().equals(verification.getId()))
                .orElse(false);
        if (!latest) {
            throw new BusinessException(NotificationErrorCode.INVALID_TOKEN);
        }

        User user = verification.getUser();
        String email = normalize(verification.getEmail());
        validateNotUsedByOther(user, email);
        issueAndSend(user, email);
        return mask(email);
    }

    // 인증 메일 발송은 모두 여기를 거친다. 쿨다운과 상한은 지워지지 않는 발송 이력으로 센다.
    private void issueAndSend(User user, String email) {
        // 잠그지 않으면 동시에 들어온 요청이 서로의 발송 이력을 보지 못하고 모두 검사를 통과한다
        userRepository.findByIdForUpdate(user.getId());
        // 주소를 바꿔 가며 보내지 못하게 주소와 상관없이 유저 단위로 본다
        Instant now = Instant.now();
        emailSendLogRepository.findLastSentAt(user.getId(), MailType.VERIFICATION)
                .filter(lastSentAt -> lastSentAt.plusSeconds(RESEND_COOLDOWN_SECONDS).isAfter(now))
                .ifPresent(lastSentAt -> {
                    throw new BusinessException(NotificationErrorCode.RESEND_COOLDOWN);
                });
        // 여러 계정으로 한 주소에 몰아 보내는 것도 막는다. 두 경우 같은 오류라 다른 계정의 발송 여부는 드러나지 않는다.
        Instant since = now.minus(SEND_LIMIT_WINDOW);
        if (emailSendLogRepository.countByUserIdAndMailTypeAndSentAtAfter(user.getId(), MailType.VERIFICATION, since)
                >= DAILY_SEND_LIMIT
                || emailSendLogRepository.countByToEmailAndMailTypeAndSentAtAfter(email, MailType.VERIFICATION, since)
                >= DAILY_SEND_LIMIT) {
            throw new BusinessException(NotificationErrorCode.VERIFICATION_SEND_LIMIT);
        }

        String rawToken = generateSecureToken();
        String tokenHash = passwordEncoder.encode(rawToken);
        String tokenPrefix = rawToken.substring(0, TOKEN_PREFIX_LENGTH);

        EmailVerification verification = EmailVerification.builder()
                .user(user)
                .email(email)
                .tokenHash(tokenHash)
                .tokenPrefix(tokenPrefix)
                .expiresAt(Instant.now().plus(TOKEN_EXPIRY_HOURS, ChronoUnit.HOURS))
                .build();

        emailVerificationRepository.save(verification);

        String verifyUrl = properties.appBaseUrl() + "/notifications/email/verify?token=" + rawToken;
        String htmlBody = emailTemplateService.buildVerificationEmail(verifyUrl);

        EmailSendRequest request = EmailSendRequest.of(
                email,
                emailTemplateService.buildVerificationSubject(),
                htmlBody,
                MailType.VERIFICATION
        );

        EmailSendResult result = emailSendPort.send(request);

        emailSendLogRepository.save(EmailSendLog.builder()
                .user(user)
                .toEmail(email)
                .mailType(MailType.VERIFICATION)
                .resendMessageId(result.messageId())
                .status(result.success() ? EmailSendStatus.SENT : EmailSendStatus.FAILED)
                .errorMessage(result.errorMessage())
                .build());

        if (!result.success()) {
            throw new BusinessException(NotificationErrorCode.EMAIL_SEND_FAILED);
        }

        log.info("Verification email sent to {} for user {}", email, user.getId());
    }

    @Transactional(readOnly = true)
    public EmailStatusResponse getEmailStatus(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.USER_NOT_FOUND));
        String pendingEmail = emailVerificationRepository.findFirstByUserIdOrderByCreatedAtDescIdDesc(userId)
                .filter(latest -> !latest.isUsed() && !latest.isCanceled())
                .map(EmailVerification::getEmail)
                .filter(email -> !(user.isEmailVerified() && email.equalsIgnoreCase(user.getEmail())))
                .orElse(null);
        return new EmailStatusResponse(user.getEmail(), user.isEmailVerified(), pendingEmail);
    }

    @Transactional
    public void verifyEmail(String rawToken) {
        EmailVerification verification = findByToken(rawToken);
        User user = verification.getUser();
        if (verification.isUsed()) {
            // 이미 인증한 링크를 다시 누른 경우도 인증 완료로 안내한다. 그 사이 이메일을 바꿨으면 해당하지 않는다.
            if (user.isEmailVerified() && verification.getEmail().equals(user.getEmail())) {
                return;
            }
            throw new BusinessException(NotificationErrorCode.INVALID_TOKEN);
        }
        if (verification.isExpired()) {
            throw new BusinessException(verification.isCanceled() && !user.isEmailVerified()
                    ? NotificationErrorCode.VERIFICATION_CANCELED
                    : NotificationErrorCode.VERIFICATION_LINK_EXPIRED);
        }

        // 인증 메일을 보낸 뒤 다른 계정이 같은 이메일을 등록했을 수 있다
        validateNotUsedByOther(user, verification.getEmail());
        verification.markAsUsed();
        user.updateEmail(verification.getEmail());
        user.verifyEmail();

        log.info("Email verified for user {}: {}", user.getId(), verification.getEmail());
    }

    private EmailVerification findByToken(String rawToken) {
        if (rawToken.length() < TOKEN_PREFIX_LENGTH) {
            throw new BusinessException(NotificationErrorCode.INVALID_TOKEN);
        }
        return emailVerificationRepository.findByTokenPrefix(rawToken.substring(0, TOKEN_PREFIX_LENGTH)).stream()
                .filter(v -> passwordEncoder.matches(rawToken, v.getTokenHash()))
                .findFirst()
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.INVALID_TOKEN));
    }

    private boolean applyConfirmedEmail(User user, String email) {
        boolean current = user.isEmailVerified() && email.equalsIgnoreCase(user.getEmail());
        if (!current && !email.equalsIgnoreCase(user.getAccountEmail())) {
            return false;
        }
        if (!current) {
            user.updateEmail(user.getAccountEmail());
            user.verifyEmail();
        }
        // 다른 주소로 바꾸려던 인증 대기는 취소한다
        emailVerificationRepository.deleteByUserIdAndUsedAtIsNull(user.getId());
        return true;
    }

    // 수신거부가 이메일 주소 단위라 한 주소를 여러 계정이 쓰지 못하게 한다
    private void validateNotUsedByOther(User user, String email) {
        if (userRepository.existsByEmailIgnoreCaseAndIdNot(email, user.getId())) {
            throw new BusinessException(UserErrorCode.EMAIL_ALREADY_EXISTS);
        }
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    // ab***@example.com
    private String mask(String email) {
        int at = email.indexOf('@');
        return email.substring(0, Math.min(2, at)) + "***" + email.substring(at);
    }

    private String generateSecureToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
