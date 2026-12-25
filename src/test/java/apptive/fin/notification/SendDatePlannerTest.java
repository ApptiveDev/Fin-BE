package apptive.fin.notification;

import apptive.fin.notification.service.SendDatePlanner;
import apptive.fin.notification.service.SendDatePlanner.SendDate;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SendDatePlannerTest {

    private static final LocalDate MATURITY = LocalDate.of(2026, 10, 22);
    private static final List<Integer> OFFSETS = List.of(30, 7);

    @Test
    void 이미_지난_시점은_건너뛴다() {
        assertThat(SendDatePlanner.plan(MATURITY, OFFSETS, LocalDateTime.of(2026, 10, 5, 12, 0)))
                .containsExactly(new SendDate(7, LocalDate.of(2026, 10, 15)));
    }

    @Test
    void 발송_당일은_오전_9시_전까지만_남은_시점이다() {
        assertThat(SendDatePlanner.plan(MATURITY, OFFSETS, LocalDateTime.of(2026, 10, 15, 8, 59))).hasSize(1);
        assertThat(SendDatePlanner.plan(MATURITY, OFFSETS, LocalDateTime.of(2026, 10, 15, 9, 0))).isEmpty();
    }
}
