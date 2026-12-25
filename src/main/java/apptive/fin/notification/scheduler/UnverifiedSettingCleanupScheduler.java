package apptive.fin.notification.scheduler;

import apptive.fin.notification.entity.EmailVerification;
import apptive.fin.notification.repository.NotificationSettingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

// 이메일을 한 번도 인증하지 않은 유저의 알림 설정은 마지막 인증 메일을 보낸 지 7일이 지나면 취소한다.
@Slf4j
@Component
@RequiredArgsConstructor
public class UnverifiedSettingCleanupScheduler {

    private final NotificationSettingRepository settingRepository;

    @Scheduled(cron = "0 50 8 * * *", zone = "Asia/Seoul")
    @Transactional
    public void cancelUnverifiedSettings() {
        int deleted = settingRepository.deleteUnverifiedBefore(
                Instant.now().minus(EmailVerification.CANCEL_AFTER));
        log.info("7일간 이메일을 인증하지 않은 알림 설정 {}건 취소", deleted);
    }
}
