package apptive.fin.notification;

import apptive.fin.notification.entity.SubscriptionRegistration;
import apptive.fin.search.entity.ProductProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class SubscriptionRegistrationTest {

    @ParameterizedTest
    @CsvSource({
            "2025-10-22, 12, 2026-10-22",
            "2026-01-31, 1, 2026-02-28",
            "2024-02-29, 12, 2025-02-28",
            "2023-01-31, 13, 2024-02-29",
    })
    void 만기는_가입일에_개월을_더하고_같은_날짜가_없으면_말일이다(LocalDate startDate, int months, LocalDate expected) {
        SubscriptionRegistration registration = SubscriptionRegistration.builder()
                .productProperty(new ProductProperty())
                .startDate(startDate)
                .termMonths(months)
                .build();

        assertThat(registration.getMaturityDate()).isEqualTo(expected);
    }
}
