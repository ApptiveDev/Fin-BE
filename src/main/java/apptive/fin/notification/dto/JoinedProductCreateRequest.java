package apptive.fin.notification.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;

/** @param depositAmount 예치 금액(적금은 월 납입액). 선택 입력 */
public record JoinedProductCreateRequest(
        @NotNull(message = "상품을 선택해 주세요.") Long productPropertyId,
        @NotNull(message = "가입일을 입력해 주세요.") LocalDate startDate,
        @NotNull(message = "저축 기간을 선택해 주세요.") Integer termMonths,
        @Positive(message = "예치 금액은 0보다 커야 합니다.") Long depositAmount
) {}
