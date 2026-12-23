package apptive.fin.notification.service;

import apptive.fin.global.error.BusinessException;
import apptive.fin.notification.NotificationErrorCode;
import apptive.fin.notification.NotificationProperties;
import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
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
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final int TOKEN_EXPIRY_HOURS = 24;
    private static final int RESEND_COOLDOWN_SECONDS = 60;

    private final EmailVerificationRepository emailVerificationRepository;
    private final UserRepository userRepository;
    private final EmailSendLogRepository emailSendLogRepository;
    private final EmailSendPort emailSendPort;
    private final EmailTemplateService emailTemplateService;
    private final PasswordEncoder passwordEncoder;
    private final NotificationProperties properties;

    @Transactional
    public void sendVerificationEmail(Long userId, String email) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.USER_NOT_FOUND));

        validateNotUsedByOther(user, email);

        emailVerificationRepository.findLatestByUserIdAndEmail(userId, email)
                .ifPresent(existing -> {
                    if (!existing.canResend()) {
                        throw new BusinessException(NotificationErrorCode.RESEND_COOLDOWN);
                    }
                });

        String rawToken = generateSecureToken();
        String tokenHash = passwordEncoder.encode(rawToken);
        String tokenPrefix = rawToken.substring(0, 8);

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
                .toEmail(email)
                .mailType(MailType.VERIFICATION)
                .resendMessageId(result.messageId())
                .status(result.success() ? EmailSendStatus.SENT : EmailSendStatus.FAILED)
                .errorMessage(result.errorMessage())
                .build());

        if (!result.success()) {
            throw new BusinessException(NotificationErrorCode.EMAIL_SEND_FAILED);
        }

        log.info("Verification email sent to {} for user {}", email, userId);
    }

    @Transactional
    public void verifyEmail(String rawToken) {
        String prefix = rawToken.substring(0, 8);
        Optional<EmailVerification> valid =
                findMatching(emailVerificationRepository.findValidByTokenPrefix(prefix), rawToken);
        if (valid.isEmpty()) {
            // 이미 인증한 링크를 다시 누른 경우도 인증 완료로 안내한다. 그 사이 이메일을 바꿨으면 해당하지 않는다.
            findMatching(emailVerificationRepository.findUsedByTokenPrefix(prefix), rawToken)
                    .filter(used -> used.getUser().isEmailVerified()
                            && used.getEmail().equals(used.getUser().getEmail()))
                    .orElseThrow(() -> new BusinessException(NotificationErrorCode.INVALID_TOKEN));
            return;
        }

        EmailVerification verification = valid.get();
        User user = verification.getUser();
        // 인증 메일을 보낸 뒤 다른 계정이 같은 이메일을 등록했을 수 있다
        validateNotUsedByOther(user, verification.getEmail());
        verification.markAsUsed();
        user.updateEmail(verification.getEmail());
        user.verifyEmail();

        log.info("Email verified for user {}: {}", user.getId(), verification.getEmail());
    }

    private Optional<EmailVerification> findMatching(List<EmailVerification> candidates, String rawToken) {
        return candidates.stream()
                .filter(v -> passwordEncoder.matches(rawToken, v.getTokenHash()))
                .findFirst();
    }

    // 수신거부가 이메일 주소 단위라 한 주소를 여러 계정이 쓰지 못하게 한다
    private void validateNotUsedByOther(User user, String email) {
        if (!email.equals(user.getEmail()) && userRepository.existsByEmail(email)) {
            throw new BusinessException(UserErrorCode.EMAIL_ALREADY_EXISTS);
        }
    }

    private String generateSecureToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
