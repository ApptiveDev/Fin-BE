package apptive.fin.search.service;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.search.enums.KeywordValueEnum;
import apptive.fin.search.enums.ProductCategoryEnum;

import apptive.fin.search.dto.*;
import apptive.fin.search.entity.ProductProperty;
import apptive.fin.search.repository.ProductRepository;

import apptive.fin.search.entity.ProductKeyword;

import lombok.RequiredArgsConstructor;

import org.springframework.security.core.parameters.P;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class SearchService {

    private final EligibilityFilterService eligibilityFilterService;
    private final MatchScoreService matchScoreService;
    private final RateCalculatorService rateCalculatorService;
    private final ResolveKeywordService resolveKeywordService;
    private final ProductRepository productRepository;
    private final SearchRequestPolicy searchRequestPolicy;
    private final ParkingProductService parkingProductService;

    public ProductSearchResultDto search(SearchRequestDto request) {
        return search(request, null);
    }

    /**
     * 통합 검색 (대분류 라우팅).
     * 요청의 대분류(없으면 저축기간)로 파이프라인을 고른다.
     */
    public UnifiedSearchResultDto searchUnified(SearchRequestDto request, AuthUserDetails userDetails) {
        ResolvedKeywords resolvedKeywords = resolveKeywordService.resolveKeywords(request);
        ProductCategoryEnum category = request.category(resolvedKeywords);

        if (category == ProductCategoryEnum.SHORT_TERM) {
            ShortTermResultDto shortTermResult = searchShortTerm(request, userDetails, resolvedKeywords);
            return UnifiedSearchResultDto.fromShortTerm(shortTermResult, request);
        } else {
            ProductSearchResultDto longTermResult = searchLongTerm(request, userDetails, resolvedKeywords);
            return UnifiedSearchResultDto.fromLongTerm(longTermResult, request);
        }
    }

    public UnifiedSearchResultDto searchUnified(SearchRequestDto request) {
        return searchUnified(request, null);
    }

    /**
     * 단기예치 검색 파이프라인.
     * - 파킹통장 탭: 최고금리순, 비로그인 허용
     * - 예적금 탭: 세후 실수령액순, 로그인 필요
     */
    public ShortTermResultDto searchShortTerm(SearchRequestDto request, AuthUserDetails userDetails, ResolvedKeywords resolvedKeywords) {
        // 단기예치 검증 (파킹통장 탭은 예치액만 필수, 은행조건 불필요)
        searchRequestPolicy.validateForShortTerm(request, resolvedKeywords);

        // 가입 가능 상품 필터링
        List<EligibleProductOption> eligible = eligibilityFilterService.filterEligibleOptions(request, resolvedKeywords);

        // 은행 상품만 (단기예치는 은행 예적금 + 파킹통장)
        List<EligibleProductOption> bankList = eligible.stream()
                .filter(option -> option.product().isBank())
                .toList();

        // 저축기간 필터 (선택된 기간과 일치하는 상품만, 기간이 없으면 단기 기간 상품만)
        Integer targetSaveTrm = request.getSaveTrm(resolvedKeywords);
        List<EligibleProductOption> filteredByTerm = bankList.stream()
                .filter(option -> targetSaveTrm != null
                        ? targetSaveTrm.equals(option.property().getSaveTrm())
                        : ProductCategoryEnum.fromSaveTrm(option.property().getSaveTrm()) == ProductCategoryEnum.SHORT_TERM)
                .toList();

        // 파킹통장 목록 (최고금리순, 비로그인 허용)
        List<ParkingProductDto> parkingProducts = parkingProductService.findParkingProducts(request);

        // 실수령액 표시 여부 (로그인 + 우대조건 + 거래이력 + 생년월일 입력 시에만)
        boolean canShowNetReturn = searchRequestPolicy.canUseShortTermPersonalization(request, resolvedKeywords, userDetails);

        // 예적금 탭: 항상 실수령액순 정렬, 비로그인 시 실수령액 필드만 마스킹(null)
        List<ProductRateDto> depositSavingsProducts = filteredByTerm.stream()
                .map(option -> rateCalculatorService.calculate(
                        option.product(),
                        option.property(),
                        request,
                        resolvedKeywords
                ))
                .filter(dto -> dto.netReturn() != null)  // 실수령액 계산 가능한 상품만
                .collect(Collectors.collectingAndThen(
                        Collectors.toMap(
                                ProductRateDto::productId,
                                Function.identity(),
                                (left, right) -> compareNetReturn(left, right) >= 0 ? left : right
                        ),
                        map -> sortedByNetReturn(map.values())
                ))
                .stream()
                .map(dto -> canShowNetReturn ? dto : maskNetReturn(dto))  // 비로그인 시 실수령액 마스킹
                .toList();

        // 탭 활성화 상태 (단기예치: tabC=예적금, tabD=파킹통장)
        // tabC는 항상 활성화, 실수령액 표시 여부만 다름
        TabAvailabilityDto tabs = TabAvailabilityDto.builder()
                .tabCEnabled(true)  // 예적금 탭 (항상 활성화)
                .tabCDisabledReason(canShowNetReturn ? null : "로그인 후 상세 정보를 입력하면 예상 실수령액을 확인할 수 있어요.")
                .tabDEnabled(true)  // 파킹통장 탭 (최고금리순, 비로그인 허용)
                .build();

        return ShortTermResultDto.builder()
                .tabs(tabs)
                .parkingProducts(parkingProducts)
                .depositSavingsProducts(depositSavingsProducts)
                .eligibleProductCount(
                        filteredByTerm.stream()
                                .map(o -> o.product().getId())
                                .distinct()
                                .count()
                        + parkingProducts.stream()  // 파킹통장 포함 (옵션이 아닌 상품 단위)
                                .map(ParkingProductDto::productId)
                                .distinct()
                                .count()
                )
                .build();
    }

    /**
     * 목돈만들기 검색 파이프라인 (기존 search 로직).
     */
    public ProductSearchResultDto searchLongTerm(SearchRequestDto request, AuthUserDetails userDetails, ResolvedKeywords resolvedKeywords) {
        searchRequestPolicy.validateForRecommendation(request, resolvedKeywords);
        return searchInternal(request, userDetails, resolvedKeywords);
    }

    // 상품 검색 결과를 반환하는 메서드 (레거시 호환)
    public ProductSearchResultDto search(SearchRequestDto request, AuthUserDetails userDetails) {
        ResolvedKeywords resolvedKeywords = resolveKeywordService.resolveKeywords(request.options());
        searchRequestPolicy.validateForRecommendation(request, resolvedKeywords);
        return searchInternal(request, userDetails, resolvedKeywords);
    }

    // 내부 검색 로직 (키워드 해석 완료 후 호출)
    private ProductSearchResultDto searchInternal(SearchRequestDto request, AuthUserDetails userDetails, ResolvedKeywords resolvedKeywords) {

        // 사용자가 가입 가능한 목돈 후보 옵션
        List<EligibleProductOption> eligible = eligibilityFilterService.filterLongTermCandidates(
                request,
                resolvedKeywords
        );

        // 선택된 지역 키워드가 빈칸이 아니라면
        if (!resolvedKeywords.regions().isEmpty()) {
            // 은행 상품이거나 해당 지역 키워드를 가진 상품만 필터링하여 eligible한 상품 업데이트
            eligible = eligible.stream()
                    .filter(option -> option.product().isBank() || hasMatchingRegion(option, resolvedKeywords.regions()))
                    .toList();
        }

	// 정부상품 목록
        List<EligibleProductOption> govList = eligible.stream()
                .filter(option -> option.product().isGovernment())
                .toList();

        // 은행상품 목록
        List<EligibleProductOption> bankList = eligible.stream()
                .filter(option -> option.product().isBank())
                .toList();

        // 선택한 저축기간과 같은 기간의 옵션. 탭B 은행은 이 옵션만, 정부와 탭A는 이 옵션을 대표로 먼저 고른다.
        Integer targetSaveTrm = request.getSaveTrm(resolvedKeywords);
        Set<Long> termMatchedPropertyIds = eligible.stream()
                .map(EligibleProductOption::property)
                .filter(property -> targetSaveTrm != null && targetSaveTrm.equals(property.getSaveTrm()))
                .map(ProductProperty::getId)
                .collect(Collectors.toSet());

        // tabB 활성화 여부 판별
        boolean tabBEnabled = searchRequestPolicy.canUsePersonalization(
                request,
                resolvedKeywords,
                userDetails
        );

        // 은행 #최고이율_중심 상위 30% 판정용 임계 금리(결과셋 maxRate 기준). null이면 정적 태그 방식으로 폴백.
        Double bankMaxInterestThreshold = BankMaxInterestPolicy.calculateThresholdOf(bankList);

        // 정부상품 점수 계산 + tieBreaker(기여금총액) 설정 후 정렬
        // PRD 동점 규칙: 적합도 → 기여금총액 → 상품명
        List<ProductMatchDto> govRanked = collapseToBestPerProduct(
                govList.stream()
                        .map(option -> {
                            ProductMatchDto dto = matchScoreService.score(
                                    option.product(),
                                    option.property(),
                                    request,
                                    resolvedKeywords,
                                    false
                            );
                            // tieBreaker = 기여금총액 (정부상품)
                            ProductRateDto rateDto = rateCalculatorService.calculate(
                                    option.product(),
                                    option.property(),
                                    request,
                                    resolvedKeywords
                            );
                            Long tieBreaker = rateDto.expectedTotalContribution();  // 정부: 기여금 총액
                            return withTieBreaker(dto, tieBreaker);
                        }),
                termMatchedPropertyIds
        );

        // 은행상품 점수 계산 + tieBreaker(세후실수령액) 설정 후 정렬
        // PRD 동점 규칙: 적합도 → 실수령액 → 상품명
        List<ProductMatchDto> bankRanked = collapseToBestPerProduct(
                bankList.stream()
                        .map(option -> {
                            ProductMatchDto dto = matchScoreService.score(
                                    option.product(),
                                    option.property(),
                                    request,
                                    resolvedKeywords,
                                    tabBEnabled,
                                    bankMaxInterestThreshold
                            );
                            // tieBreaker = 세후실수령액 (은행상품)
                            ProductRateDto rateDto = rateCalculatorService.calculate(
                                    option.product(),
                                    option.property(),
                                    request,
                                    resolvedKeywords
                            );
                            Long tieBreaker = rateDto.netReturn();
                            return withTieBreaker(dto, tieBreaker);
                        }),
                termMatchedPropertyIds
        );

        // 탭별 활성화여부 계산
        TabAvailabilityDto tabs = TabAvailabilityDto.builder()
                .tabAEnabled(true)
                .tabBEnabled(tabBEnabled)
                .tabBDisabledReason(tabBEnabled ? null : "로그인 후 상세 정보를 입력하면 실수령액순 정렬을 확인할 수 있어요.")
                .build();
				
				
        // tabB가 활성화되어 있으면 정부상품을 선택 기간 상품 먼저, 그 안에서 기여금총액 높은순으로 정렬, 비활성화면 빈 리스트
        // 정부 상품은 선택 기간 옵션이 드물어(1년 1개, 6개월 0개) 거르지 않고 다른 기간 상품을 아래에 둔다.
        // 동점 규칙: 선택 기간 일치 → 기여금총액 → 환산수익률 → 상품명
        List<ProductRateDto> governmentRateRanked = tabBEnabled
                ? govList.stream()
                        .map(option -> rateCalculatorService.calculate(
                                option.product(),
                                option.property(),
                                request,
                                resolvedKeywords
                        ))
                        .filter(r -> !r.isSubscription())
                        .filter(ProductRateDto::rateComparable)
                        .collect(Collectors.collectingAndThen(
                                Collectors.toMap(
                                        ProductRateDto::productId,
                                        Function.identity(),
                                        // 대표 옵션: 선택 기간 옵션 → 환산수익률 높은 옵션
                                        (left, right) -> governmentRepresentativeOrder(termMatchedPropertyIds)
                                                .compare(left, right) <= 0 ? left : right
                                ),
                                map -> sortedByGovernmentRate(map.values(), termMatchedPropertyIds)
                        ))
                : List.of();

        // tabB가 활성화되어 있으면 선택 기간 은행상품만 세후실수령액순 정렬, 비활성화면 빈 리스트
        // 기간이 길수록 실수령액이 커져 기간을 섞으면 장기 상품만 위로 오므로 기간을 거른다.
        // bankList 자체를 거르면 탭A 목록과 #최고이율 상위 30% 기준이 바뀌므로 여기서만 거른다.
        // PRD 동점 규칙: 실수령액 → 최고금리 → 상품명
        List<ProductRateDto> bankRateRanked = tabBEnabled
                ? bankList.stream()
                        .filter(option -> targetSaveTrm == null
                                || termMatchedPropertyIds.contains(option.property().getId()))
                        .map(option -> rateCalculatorService.calculate(
                                option.product(),
                                option.property(),
                                request,
                                resolvedKeywords
                        ))
                        .collect(Collectors.collectingAndThen(
                                Collectors.toMap(
                                        ProductRateDto::productId,
                                        Function.identity(),
                                        // 세후실수령액 기준으로 베스트 선택
                                        (left, right) -> {
                                            long leftReturn = left.netReturn() != null ? left.netReturn() : 0L;
                                            long rightReturn = right.netReturn() != null ? right.netReturn() : 0L;
                                            return leftReturn >= rightReturn ? left : right;
                                        }
                                ),
                                map -> sortedByBankRate(map.values())
                        ))
                : List.of();

        // 청약상품
        List<ProductRateDto> subscriptions = tabBEnabled
                ? govList.stream()
                        .map(option -> rateCalculatorService.calculate(
                                option.product(),
                                option.property(),
                                request,
                                resolvedKeywords
                        ))
                        .filter(ProductRateDto::isSubscription)
                        .collect(Collectors.collectingAndThen(
                                Collectors.toMap(
                                        ProductRateDto::productId,
                                        Function.identity(),
                                        (left, right) -> left // 겹치면 무조건 먼저 들어온 것 선택
                                ),
                                map -> map.values().stream().toList() // 정렬없이 바로 리스트화
                        ))
                : List.of();

        // TOP3 균등 배점 (PRD: 3축 33/33/34)
        List<ProductMatchDto> governmentTop3 = generateTop3(
                govList, request, resolvedKeywords, null
        );
        List<ProductMatchDto> bankTop3 = generateTop3(
                bankList, request, resolvedKeywords, bankMaxInterestThreshold
        );

        return ProductSearchResultDto.builder()
                .tabs(tabs)
                .governmentRanked(govRanked)
                .bankRanked(bankRanked)
                .governmentRateRanked(governmentRateRanked)
                .bankRateRanked(bankRateRanked)
                .subscriptionProducts(subscriptions)
                .eligibleProductCount(
                        Stream.concat(govList.stream(), bankList.stream())
                                .map(o -> o.product().getId())
                                .distinct()
                                .count()
                )
                .governmentTop3(governmentTop3)
                .bankTop3(bankTop3)
                .selectedSaveTrm(targetSaveTrm)
                .build();
    }

    // 이름으로 찾기
    public List<ProductNameSearchDto> searchByName(String searchInput){
        return productRepository.findByProductNameContaining(searchInput)
                .stream()
                .map(p -> {
                    ProductProperty bestProperty = p.getProperties().stream()
                            .max(Comparator.comparingDouble(pp ->
                                    pp.getMaxRate() != null ? pp.getMaxRate().doubleValue(): 0.0 ))
                            .orElse(null);

                    return ProductNameSearchDto.builder()
                            .productId(p.getId())
                            .productName(p.getDisplayProductName())
                            .source(p.getSource().getCode())
                            .providerName(bestProperty != null ? bestProperty.providerName() : null)
                            .baseRate(bestProperty != null && bestProperty.getBaseRate() != null
                                    ? bestProperty.getBaseRate().doubleValue() : null)
                            .maxRate(bestProperty != null && bestProperty.getMaxRate() != null
                                    ? bestProperty.getMaxRate().doubleValue() : null)
                            .build();
                })
                .toList();
    }

    // 상품별로 대표 (Product, ProductProperty) 쌍 하나만 남기고 총점 내림차순 정렬(순수 함수, 테스트 용이하도록 분리).
    // 대표는 선택 기간 옵션(termMatchedPropertyIds)을 먼저 고르고, 그 안에서 탭 A 정렬 규칙(적합도 → tieBreaker → 상품명)을 따른다.
    // 탭B와 같은 기간 옵션을 대표로 두어야 FE가 탭A 대표로 조회한 상세와 탭B 카드의 기간이 어긋나지 않는다. 모두 같으면 먼저 계산된 항목.
    static List<ProductMatchDto> collapseToBestPerProduct(Stream<ProductMatchDto> scored, Set<Long> termMatchedPropertyIds) {
        Comparator<ProductMatchDto> representativeOrder = Comparator
                .comparing((ProductMatchDto dto) -> !termMatchedPropertyIds.contains(dto.productPropertyId()))
                .thenComparing(tabAComparator());
        return scored.collect(Collectors.collectingAndThen(
                Collectors.toMap(
                        ProductMatchDto::productId,
                        Function.identity(),
                        (left, right) -> representativeOrder.compare(left, right) <= 0 ? left : right
                ),
                map -> map.values().stream()
                        .sorted(tabAComparator())
                        .toList()
        ));
    }

    /**
     * 탭A 동점 규칙: 적합도 → tieBreaker(정부:기여금/은행:실수령액) → 상품명
     */
    static Comparator<ProductMatchDto> tabAComparator() {
        return Comparator
                .comparingDouble(ProductMatchDto::totalScore).reversed()
                .thenComparing((dto) -> dto.tieBreaker() != null ? dto.tieBreaker() : 0L, Comparator.reverseOrder())
                .thenComparing(ProductMatchDto::productName, Comparator.nullsLast(Comparator.naturalOrder()));
    }

    /**
     * ProductMatchDto에 tieBreaker 값을 설정한 새 인스턴스 반환
     */
    private static ProductMatchDto withTieBreaker(ProductMatchDto dto, Long tieBreaker) {
        return ProductMatchDto.builder()
                .productId(dto.productId())
                .productPropertyId(dto.productPropertyId())
                .productName(dto.productName())
                .providerName(dto.providerName())
                .source(dto.source())
                .totalScore(dto.totalScore())
                .benefitScore(dto.benefitScore())
                .periodScore(dto.periodScore())
                .identityScore(dto.identityScore())
                .depositScore(dto.depositScore())
                .bankCondScore(dto.bankCondScore())
                .tieBreaker(tieBreaker)
                .build();
    }

    /**
     * TOP3 균등 배점 리스트 생성 (PRD: 3축 33/33/34).
     * 상품별 베스트 property 선택 후 적합도순 상위 3개 반환.
     */
    private List<ProductMatchDto> generateTop3(
            List<EligibleProductOption> options,
            SearchRequestDto request,
            ResolvedKeywords resolvedKeywords,
            Double bankMaxInterestThreshold
    ) {
        return options.stream()
                .map(option -> matchScoreService.scoreForTop3(
                        option.product(),
                        option.property(),
                        request,
                        resolvedKeywords,
                        bankMaxInterestThreshold
                ))
                .collect(Collectors.collectingAndThen(
                        Collectors.toMap(
                                ProductMatchDto::productId,
                                Function.identity(),
                                (left, right) -> left.totalScore() >= right.totalScore() ? left : right
                        ),
                        map -> map.values().stream()
                                .sorted(Comparator.comparingDouble(ProductMatchDto::totalScore).reversed()
                                        .thenComparing(ProductMatchDto::productName, Comparator.nullsLast(Comparator.naturalOrder())))
                                .limit(3)
                                .toList()
                ));
    }

    /**
     * 탭B 정부 상품별 대표 옵션: 선택 기간 옵션 → 환산수익률 DESC
     */
    static Comparator<ProductRateDto> governmentRepresentativeOrder(Set<Long> termMatchedPropertyIds) {
        return Comparator
                .comparing((ProductRateDto dto) -> !termMatchedPropertyIds.contains(dto.productPropertyId()))
                .thenComparing(ProductRateDto::achievableRate, Comparator.reverseOrder());
    }

    /**
     * 탭B 정부 정렬: 선택 기간 일치 → 기여금총액 DESC → 환산수익률 DESC → 상품명 ASC
     */
    static List<ProductRateDto> sortedByGovernmentRate(Collection<ProductRateDto> products, Set<Long> termMatchedPropertyIds) {
        return products.stream()
                .sorted((a, b) -> {
                    // 1순위: 선택 기간 옵션 먼저
                    int cmp = Boolean.compare(
                            !termMatchedPropertyIds.contains(a.productPropertyId()),
                            !termMatchedPropertyIds.contains(b.productPropertyId())
                    );
                    if (cmp != 0) return cmp;

                    // 2순위: 기여금 총액 내림차순
                    long aContribution = a.expectedTotalContribution() != null ? a.expectedTotalContribution() : 0L;
                    long bContribution = b.expectedTotalContribution() != null ? b.expectedTotalContribution() : 0L;
                    cmp = Long.compare(bContribution, aContribution);
                    if (cmp != 0) return cmp;

                    // 3순위: 환산수익률 내림차순
                    cmp = Double.compare(b.achievableRate(), a.achievableRate());
                    if (cmp != 0) return cmp;

                    // 4순위: 상품명 오름차순
                    String aName = a.productName() != null ? a.productName() : "";
                    String bName = b.productName() != null ? b.productName() : "";
                    return aName.compareTo(bName);
                })
                .toList();
    }

    /**
     * 탭B 은행 정렬: 실수령액 → 최고금리(achievableRate) → 상품명
     */
    static List<ProductRateDto> sortedByBankRate(Collection<ProductRateDto> products) {
        return products.stream()
                .sorted(Comparator
                        .comparingLong((ProductRateDto dto) -> dto.netReturn() != null ? dto.netReturn() : 0L).reversed()
                        .thenComparingDouble(dto -> -dto.achievableRate())  // 음수로 DESC 효과 (reversed() 체인 문제 회피)
                        .thenComparing(ProductRateDto::productName, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    // 세후 실수령액 기준 내림차순 정렬 (PRD 동점 규칙: 세후실수령액 → 달성가능금리 → 상품명)
    static List<ProductRateDto> sortedByNetReturn(Collection<ProductRateDto> products) {
        return products.stream()
                .sorted((a, b) -> {
                    // 1순위: 세후 실수령액 내림차순
                    long aReturn = a.netReturn() != null ? a.netReturn() : 0L;
                    long bReturn = b.netReturn() != null ? b.netReturn() : 0L;
                    int cmp = Long.compare(bReturn, aReturn);  // 내림차순
                    if (cmp != 0) return cmp;

                    // 2순위: 달성가능금리 내림차순
                    cmp = Double.compare(b.achievableRate(), a.achievableRate());  // 내림차순
                    if (cmp != 0) return cmp;

                    // 3순위: 상품명 오름차순
                    String aName = a.productName() != null ? a.productName() : "";
                    String bName = b.productName() != null ? b.productName() : "";
                    return aName.compareTo(bName);
                })
                .toList();
    }

    // 세후 실수령액 비교 (null-safe)
    static int compareNetReturn(ProductRateDto left, ProductRateDto right) {
        Long leftReturn = left.netReturn() != null ? left.netReturn() : 0L;
        Long rightReturn = right.netReturn() != null ? right.netReturn() : 0L;
        return Long.compare(leftReturn, rightReturn);
    }

    // 실수령액 마스킹 (비로그인 시 netReturn만 null 처리)
    private ProductRateDto maskNetReturn(ProductRateDto dto) {
        return ProductRateDto.builder()
                .productId(dto.productId())
                .productPropertyId(dto.productPropertyId())
                .productName(dto.productName())
                .providerName(dto.providerName())
                .source(dto.source())
                .baseRate(dto.baseRate())
                .achievableRate(dto.achievableRate())
                .rateComparable(dto.rateComparable())
                .isSubscription(dto.isSubscription())
                .subscriptionNote(dto.subscriptionNote())
                .netReturn(null)  // 마스킹
                .principal(dto.principal())
                .saveTrm(dto.saveTrm())
                .productType(dto.productType())
                .build();
    }

    // 상품에서 매칭되는 지역 있는지 확인하는 함수
    private boolean hasMatchingRegion(EligibleProductOption option, List<KeywordValueEnum> selectedRegions) {
        List<KeywordValueEnum> productRegions = option.property().keywordCodes().stream()
                .filter(keyword -> keyword.name().startsWith("REGION_"))
                .toList();
                
        // 상품에 지역제한이 없거나 맞는 지역이 있으면 true
        return productRegions.isEmpty()
                || selectedRegions.stream().anyMatch(productRegions::contains);
    }

		
}
