package apptive.fin.notification.service;

import apptive.fin.global.error.BusinessException;
import apptive.fin.myfin.entity.MyFin;
import apptive.fin.myfin.repository.MyFinRepository;
import apptive.fin.notification.NotificationErrorCode;
import apptive.fin.notification.dto.JoinedProductCreateRequest;
import apptive.fin.notification.dto.JoinedProductResponse;
import apptive.fin.notification.dto.JoinedProductUpdateRequest;
import apptive.fin.notification.entity.NotificationSetting;
import apptive.fin.notification.entity.SubscriptionRegistration;
import apptive.fin.notification.repository.SubscriptionRegistrationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 내 가입 상품(B2-06). 등록하면 만기 알림이 자동으로 설정된다. 찜을 해제해도 가입 상품과 알림은 남는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class JoinedProductService {

    private static final Set<Integer> ALLOWED_TERM_MONTHS = Set.of(1, 3, 6, 12, 24, 36);
    private static final int MAX_START_DATE_AGE_YEARS = 5;

    private final SubscriptionRegistrationRepository registrationRepository;
    private final MyFinRepository myFinRepository;
    private final NotificationSettingService notificationSettingService;

    public List<JoinedProductResponse> getJoinedProducts(Long userId) {
        LocalDate today = today();
        Map<Long, NotificationSetting> settings = notificationSettingService.getMaturitySettings(userId);
        return registrationRepository.findAllByUserIdWithProduct(userId).stream()
                .map(registration -> JoinedProductResponse.of(registration, settings.get(registration.getId()), today))
                .toList();
    }

    @Transactional
    public JoinedProductResponse register(Long userId, JoinedProductCreateRequest request) {
        validatePeriod(request.startDate(), request.termMonths());

        MyFin favorite = myFinRepository.findByUserIdAndProductPropertyId(userId, request.productPropertyId())
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.JOINED_PRODUCT_NOT_FAVORITE));
        Long productId = favorite.getProductProperty().getProduct().getId();
        if (registrationRepository.existsByUserIdAndProductId(userId, productId)) {
            throw new BusinessException(NotificationErrorCode.JOINED_PRODUCT_ALREADY_EXISTS);
        }

        SubscriptionRegistration registration = SubscriptionRegistration.builder()
                .user(favorite.getUser())
                .productProperty(favorite.getProductProperty())
                .startDate(request.startDate())
                .termMonths(request.termMonths())
                .build();
        registration.changeDepositAmount(request.depositAmount());
        try {
            registrationRepository.saveAndFlush(registration);
        } catch (DataIntegrityViolationException e) {
            // 동시에 들어온 같은 요청이 먼저 저장된 경우
            throw new BusinessException(NotificationErrorCode.JOINED_PRODUCT_ALREADY_EXISTS);
        }

        NotificationSetting setting = notificationSettingService.createMaturitySetting(registration);
        return JoinedProductResponse.of(registration, setting, today());
    }

    /** 가입일과 기간을 바꾼다. 만기가 지난 상품을 [다시 등록]할 때도 쓴다. */
    @Transactional
    public JoinedProductResponse update(Long userId, Long id, JoinedProductUpdateRequest request) {
        validatePeriod(request.startDate(), request.termMonths());

        SubscriptionRegistration registration = getOwned(userId, id);
        LocalDate previousMaturityDate = registration.getMaturityDate();
        registration.changePeriod(request.startDate(), request.termMonths());
        registration.changeDepositAmount(request.depositAmount());

        NotificationSetting setting =
                notificationSettingService.rescheduleMaturitySetting(registration, previousMaturityDate);
        return JoinedProductResponse.of(registration, setting, today());
    }

    @Transactional
    public void delete(Long userId, Long id) {
        SubscriptionRegistration registration = getOwned(userId, id);
        notificationSettingService.deleteMaturitySetting(registration);
        registrationRepository.delete(registration);
    }

    private SubscriptionRegistration getOwned(Long userId, Long id) {
        return registrationRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new BusinessException(NotificationErrorCode.JOINED_PRODUCT_NOT_FOUND));
    }

    private void validatePeriod(LocalDate startDate, int termMonths) {
        LocalDate today = today();
        if (startDate.isAfter(today) || startDate.isBefore(today.minusYears(MAX_START_DATE_AGE_YEARS))) {
            throw new BusinessException(NotificationErrorCode.INVALID_START_DATE);
        }
        if (!ALLOWED_TERM_MONTHS.contains(termMonths)) {
            throw new BusinessException(NotificationErrorCode.INVALID_TERM_MONTHS);
        }
    }

    private static LocalDate today() {
        return LocalDate.now(SendDatePlanner.KST);
    }
}
