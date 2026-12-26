package apptive.fin.search.dto;

import lombok.Builder;

import java.util.List;

@Builder
public record ProductSearchResultDto(
        TabAvailabilityDto tabs,
        List<ProductMatchDto> governmentRanked,
        List<ProductMatchDto> bankRanked,
        List<ProductRateDto> governmentRateRanked,
        List<ProductRateDto> bankRateRanked,
        List<ProductRateDto> subscriptionProducts,
        Long eligibleProductCount,

        // TOP3 균등 배점 (PRD: 3축 33/33/34)
        List<ProductMatchDto> governmentTop3,
        List<ProductMatchDto> bankTop3,

        // 요청에서 고른 저축기간(개월). 탭B 정부 상품의 선택 기간 묶음 구분용, 고르지 않았으면 null
        Integer selectedSaveTrm
) {
}
