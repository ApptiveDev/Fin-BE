package apptive.fin.notification.scheduler;

import apptive.fin.notification.entity.NotificationSchedule;
import apptive.fin.notification.entity.ScheduleStatus;
import apptive.fin.notification.repository.NotificationScheduleRepository;
import apptive.fin.notification.service.SendDatePlanner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationScheduler {

    private final NotificationScheduleRepository scheduleRepository;
    private final NotificationScheduleProcessor scheduleProcessor;

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Seoul")
    public void sendScheduledNotifications() {
        LocalDate today = LocalDate.now(SendDatePlanner.KST);
        log.info("Starting scheduled notification job for date: {}", today);

        List<NotificationSchedule> schedules = scheduleRepository.findByDateAndStatus(today, ScheduleStatus.SCHEDULED);
        log.info("Found {} scheduled notifications", schedules.size());

        Map<Long, List<Long>> scheduleIdsByUser = schedules.stream().collect(Collectors.groupingBy(
                schedule -> schedule.getSetting().getUser().getId(),
                LinkedHashMap::new,
                Collectors.mapping(NotificationSchedule::getId, Collectors.toList())));
        scheduleIdsByUser.forEach((userId, scheduleIds) -> {
            try {
                scheduleProcessor.processUserSchedules(scheduleIds);
            } catch (Exception e) {
                log.error("Failed to process schedules {} of user {}", scheduleIds, userId, e);
            }
        });

        log.info("Completed scheduled notification job");
    }
}
