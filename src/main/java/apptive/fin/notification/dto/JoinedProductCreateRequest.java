package apptive.fin.notification.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record JoinedProductCreateRequest(
        @NotNull(message = "상품을 선택해 주세요.") Long productPropertyId,
        @NotNull(message = "가입일을 입력해 주세요.") LocalDate startDate,
        @NotNull(message = "저축 기간을 선택해 주세요.") Integer termMonths
) {}
