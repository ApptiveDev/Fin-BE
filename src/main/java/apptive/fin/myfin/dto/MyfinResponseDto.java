package apptive.fin.myfin.dto;

import apptive.fin.search.enums.ProductApplyStatus;

import java.util.List;
import java.time.LocalDate;

public record MyfinResponseDto() {

    // GET/Myfin : 전체 찜핀 모두 응답
    public record List_(
            List<Item> items,
            boolean showComparisonNotice
    ) {}

    public record Item(
            Long MyfinId,
            Long productPropertyId,
            String sourceCode,  // "ONTONG" | "FSS"

            String productCode,
            String productName,
            String saveTrm, // product_properties.save_trm (FSS만 값 존재)

            Integer fitScore,            // 프로필 기준 재산출
            List<String> keywords,
            String summaryLine,          // 카드 중앙에 표기 ex) 정부 지원 · 3년 만기 · 월 1만~50만원 / NH농협은행 · 1년 만기 · 월 1천~30만원

            Metrics metrics,
            String calcBasisCaption,

            boolean excludeFromRateComparison,
            ProductApplyStatus applyStatus,

            // 상품 자체 신청 URL. 없으면 null이고 아래 officialChannel*로 대체 안내. (applyUrl과 상호배타)
            String applyUrl,
            String officialChannelUrl,
            String officialChannelName,
            // 가입 상품으로 등록했으면 그 정보, 아니면 null. 상품 단위라 같은 상품의 다른 옵션 카드에도 같은 값이 들어간다.
            JoinedInfo joinedProduct
    ) {}

    // 찜 카드의 "가입함 · 만기 D-n"
    public record JoinedInfo(
            Long id,
            LocalDate maturityDate,
            long dday,
            boolean matured
    ) {}

    public record Metrics(
            // 정부(ONTONG) - product_properties 컬럼 기반 계산
            Double contributionYieldRate, // gov_contribution_rate/matching_ratio 등으로 계산
            Long expectedMaturityAmount,

            // 은행(FSS) - product_properties 컬럼
            Double baseRate,
            Double maxRate,
            Double achievableRate   // 우대금리(product_preferential_rates) 반영
    ) {}

}
