package apptive.fin.notification.dto;

import apptive.fin.notification.entity.NotificationSetting;
import apptive.fin.notification.entity.SubscriptionRegistration;
import apptive.fin.search.entity.ProductProperty;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * 내 가입 상품.
 *
 * @param productPropertyId 등록할 때 고른 옵션. 수집에서 옵션이 지워지면 null
 * @param providerName      옵션이 지워지면 null
 * @param dday              만기까지 남은 일수. 만기일이 지나면 음수
 * @param matured           만기일이 지났는지(만기 당일은 false)
 * @param depositAmount     예치 금액(적금은 월 납입액). 입력하지 않았으면 null
 * @param notification      만기 알림 설정. 유저가 지웠거나 등록할 때 남은 발송 시점이 없었으면 null
 */
public record JoinedProductResponse(
        Long id,
        Long productId,
        Long productPropertyId,
        String productName,
        String providerName,
        LocalDate startDate,
        int termMonths,
        LocalDate maturityDate,
        long dday,
        boolean matured,
        Long depositAmount,
        NotificationSettingResponse notification
) {
    public static JoinedProductResponse of(SubscriptionRegistration registration, NotificationSetting setting,
                                           LocalDate today) {
        ProductProperty property = registration.getProductProperty();
        return new JoinedProductResponse(
                registration.getId(),
                registration.getProduct().getId(),
                property != null ? property.getId() : null,
                registration.getProduct().getDisplayProductName(),
                property != null ? property.providerName() : null,
                registration.getStartDate(),
                registration.getTermMonths(),
                registration.getMaturityDate(),
                ChronoUnit.DAYS.between(today, registration.getMaturityDate()),
                registration.getMaturityDate().isBefore(today),
                registration.getDepositAmount(),
                setting != null ? NotificationSettingResponse.from(setting) : null
        );
    }
}
