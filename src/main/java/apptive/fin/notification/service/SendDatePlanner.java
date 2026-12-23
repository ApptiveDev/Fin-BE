package apptive.fin.notification.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;

/** 기준일(시작일, 마감일, 만기일)에서 발송일을 계산한다. 발송 시각은 한국 시간 오전 9시 고정이다. */
public final class SendDatePlanner {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final LocalTime SEND_TIME = LocalTime.of(9, 0);

    private SendDatePlanner() {
    }

    /** 이미 지난 시점은 뺀다. 발송 당일은 오전 9시 전까지만 남은 시점으로 본다. */
    public static List<SendDate> plan(LocalDate baseDate, List<Integer> offsets, LocalDateTime now) {
        return offsets.stream()
                .map(offset -> new SendDate(offset, baseDate.minusDays(offset)))
                .filter(sendDate -> sendDate.date().atTime(SEND_TIME).isAfter(now))
                .toList();
    }

    public record SendDate(int offset, LocalDate date) {
        public String label() {
            return "D-" + offset;
        }
    }
}
