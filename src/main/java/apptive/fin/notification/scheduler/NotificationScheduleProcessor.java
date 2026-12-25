package apptive.fin.notification.scheduler;

import apptive.fin.notification.adapter.EmailSendPort;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.scheduler.NotificationScheduleTxHelper.EmailSendContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 알림 스케줄 처리 메인 클래스.
 * 트랜잭션 메서드는 NotificationScheduleTxHelper로 분리하여 Spring AOP 프록시 적용.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationScheduleProcessor {

    private final NotificationScheduleTxHelper txHelper;
    private final EmailSendPort emailSendPort;

    /**
     * 한 유저의 같은 날 알림을 처리한다. 보낼 알림이 1건이면 단건 메일, 2건 이상이면 한 통으로 묶는다.
     *
     * [TX 1] SCHEDULED → SENDING 상태 변경으로 작업 선점 (알림마다)
     * [트랜잭션 없음] 외부 서비스(이메일) 호출
     * [TX 2] 결과에 따라 SENT/FAILED/SKIPPED 상태 변경 및 로그 저장 (알림마다)
     */
    public void processUserSchedules(List<Long> scheduleIds) {
        List<EmailSendContext> ready = new ArrayList<>();
        for (Long scheduleId : scheduleIds) {
            // 한 알림의 오류가 같은 유저의 다른 알림을 막지 않게 한다
            try {
                EmailSendContext context = txHelper.claimSchedule(scheduleId);
                if (context == null) {
                    continue; // 이미 다른 프로세스가 처리 중
                }
                if (context.shouldSend()) {
                    ready.add(context);
                } else {
                    txHelper.completeSchedule(context, null, null);
                }
            } catch (Exception e) {
                log.error("Failed to prepare schedule {}", scheduleId, e);
            }
        }
        if (ready.isEmpty()) {
            return;
        }

        String digestKey = ready.size() > 1 ? "digest-" + ready.getFirst().scheduleId() : null;
        EmailSendResult result = send(ready);
        for (EmailSendContext context : ready) {
            try {
                txHelper.completeSchedule(context, result, digestKey);
            } catch (Exception e) {
                log.error("Failed to complete schedule {}", context.scheduleId(), e);
            }
        }
    }

    // 여기서 예외가 나가면 선점한 알림이 SENDING에 멈추므로 실패 결과로 바꾼다
    private EmailSendResult send(List<EmailSendContext> contexts) {
        try {
            EmailSendRequest request = contexts.size() == 1
                    ? contexts.getFirst().toRequest()
                    : txHelper.buildDigest(contexts);
            return emailSendPort.send(request);
        } catch (Exception e) {
            log.error("Failed to send {} notifications", contexts.size(), e);
            return EmailSendResult.failure(e.getMessage());
        }
    }
}
