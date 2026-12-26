package apptive.fin.search.service;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.global.config.CacheConfig;
import apptive.fin.global.error.BusinessException;
import apptive.fin.search.SearchErrorCode;
import apptive.fin.search.dto.ApplyLink;
import apptive.fin.search.dto.BankDetailDto;
import apptive.fin.search.dto.DetailedOptionsDto;
import apptive.fin.search.dto.GovernmentDetailDto;
import apptive.fin.search.dto.PreferentialConditionDto;
import apptive.fin.search.dto.ProductDetailRequestDto;
import apptive.fin.search.dto.ProductDetailResponseDto;
import apptive.fin.search.dto.ProductDetailsRequestDto;
import apptive.fin.search.dto.RateTableRowDto;
import apptive.fin.search.dto.ResolvedKeywords;
import apptive.fin.search.dto.SearchRequestDto;
import apptive.fin.search.entity.Product;
import apptive.fin.search.entity.ProductProperty;
import apptive.fin.search.entity.ProductSource;
import apptive.fin.search.enums.ProductCategoryEnum;
import apptive.fin.search.enums.ProductType;
import apptive.fin.search.repository.ProductRepository;
import apptive.fin.search.util.ApplyLinkResolver;
import apptive.fin.search.util.ProductAvailability;
import apptive.fin.search.dto.OptionRequestDto;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProductDetailService {

    private static final String ONTONG = "ONTONG";
    private static final String METRICS_LOCK_MESSAGE =
            "내가 받을 수 있는 금리·기여금 환산 수익률·예상 만기 기여금 총액은 로그인 후 1·2단계 필수 정보를 입력하면 확인할 수 있어요.";

    private final ProductRepository productRepository;
    private final ResolveKeywordService resolveKeywordService;
    private final RateCalculatorService rateCalculatorService;
    private final MatchScoreService matchScoreService;
    private final ProductDisplayKeywordService productDisplayKeywordService;
    private final SearchRequestPolicy searchRequestPolicy;
    private final EligibilityFilterService eligibilityFilterService;
    private final CacheManager cacheManager;

    public ProductDetailResponseDto getProductDetail(
            Long productId,
            ProductDetailRequestDto request,
            AuthUserDetails userDetails
    ) {
        ProductDetailRequestDto req = request != null
                ? request
                : new ProductDetailRequestDto(null, null, null);

        // properties/keywords/preferentialRates 모두 @BatchSize라 lazy 접근으로 충분 (커스텀 fetch 쿼리 불필요)
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new BusinessException(SearchErrorCode.PRODUCT_NOT_FOUND));
        if (!hasProperty(product, req.productPropertyId())) {
            throw new BusinessException(SearchErrorCode.PRODUCT_NOT_FOUND);
        }

        SearchRequestDto calcRequest = calcRequest(req.options(), req.detailedOptions(), req.category());
        ResolvedKeywords keywords = resolveKeywordService.resolveKeywords(calcRequest);
        return detailOf(
                product,
                req.productPropertyId(),
                calcRequest,
                keywords,
                canUsePersonalization(calcRequest, keywords, userDetails),
                useCandidates -> bankMaxInterestThreshold(calcRequest, keywords, useCandidates)
        );
    }

    // 단건 상세와 같은 값을 요청한 순서대로 돌려준다. 없는 상품이나 다른 상품의 옵션은 뺀다.
    public List<ProductDetailResponseDto> getProductDetails(
            ProductDetailsRequestDto request,
            AuthUserDetails userDetails
    ) {
        SearchRequestDto calcRequest = calcRequest(request.options(), request.detailedOptions(), request.category());
        ResolvedKeywords keywords = resolveKeywordService.resolveKeywords(calcRequest);
        boolean personalizable = canUsePersonalization(calcRequest, keywords, userDetails);

        Map<Long, Product> products = productRepository.findAllByIdWithProperties(
                        request.items().stream().map(ProductDetailsRequestDto.Item::productId).distinct().toList()
                ).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
        // 컷은 요청 조건에만 달려 있으므로 한 요청에서 한 번씩만 구한다.
        Map<Boolean, Double> thresholds = new HashMap<>();

        return request.items().stream()
                .filter(item -> products.containsKey(item.productId())
                        && hasProperty(products.get(item.productId()), item.productPropertyId()))
                .map(item -> detailOf(
                        products.get(item.productId()),
                        item.productPropertyId(),
                        calcRequest,
                        keywords,
                        personalizable,
                        useCandidates -> thresholds.computeIfAbsent(useCandidates,
                                key -> bankMaxInterestThreshold(calcRequest, keywords, key))
                ))
                .toList();
    }

    private SearchRequestDto calcRequest(
            List<OptionRequestDto> options,
            DetailedOptionsDto detailedOptions,
            ProductCategoryEnum category
    ) {
        return new SearchRequestDto(options != null ? options : List.of(), detailedOptions, category);
    }

    private boolean canUsePersonalization(
            SearchRequestDto calcRequest,
            ResolvedKeywords keywords,
            AuthUserDetails userDetails
    ) {
        return searchRequestPolicy.canUsePersonalization(
                calcRequest, keywords, userDetails, calcRequest.category(keywords));
    }

    private boolean hasProperty(Product product, Long productPropertyId) {
        return productPropertyId == null
                || product.getProperties().stream()
                .anyMatch(property -> productPropertyId.equals(property.getId()));
    }

    // productPropertyId는 null이거나 product의 옵션이어야 한다.
    private ProductDetailResponseDto detailOf(
            Product product,
            Long productPropertyId,
            SearchRequestDto calcRequest,
            ResolvedKeywords keywords,
            boolean personalizable,
            Function<Boolean, Double> bankMaxInterestThreshold
    ) {
        boolean subscription = product.getType() == ProductType.SUBSCRIPTION;
        boolean government = ONTONG.equals(product.getSource().getCode()) && !subscription;
        boolean requestedProperty = productPropertyId != null;
        List<ProductProperty> joinableProperties = product.getProperties().stream()
                .filter(ProductProperty::isJoinable)
                .toList();
        boolean archivedProduct = joinableProperties.isEmpty();
        List<ProductProperty> detailCandidates = archivedProduct
                ? product.getProperties()
                : joinableProperties;
        ProductProperty selected = selectProperty(
                product,
                detailCandidates,
                productPropertyId
        );
        List<ProductProperty> detailProperties = requestedProperty
                && selected != null
                && !selected.isJoinable()
                ? List.of(selected)
                : detailCandidates;

        return buildProductDetail(
                product,
                calcRequest,
                keywords,
                selected,
                detailProperties,
                government,
                subscription,
                requestedProperty,
                !requestedProperty || !personalizable,
                product.isBank()
                        ? bankMaxInterestThreshold.apply(requestedProperty && !calcRequest.options().isEmpty())
                        : null
        );
    }

    private ProductDetailResponseDto buildProductDetail(
            Product product,
            SearchRequestDto calcRequest,
            ResolvedKeywords keywords,
            ProductProperty selected,
            List<ProductProperty> detailProperties,
            boolean government,
            boolean subscription,
            boolean requestedProperty,
            boolean metricsLocked,
            Double bankMaxInterestThreshold
    ) {
        boolean showMetrics = !metricsLocked && !subscription && selected != null;

        // 적합도(리스트 탭A totalScore)는 잠금과 무관 — property/옵션이 있으면 계산.
        // includeTx는 리스트의 SearchRequestPolicy 판정과 동일하게 맞춰 값 일관성 보장.
        Double matchScore = null;
        if (requestedProperty && selected != null && !calcRequest.options().isEmpty()) {
            boolean includeTx = !metricsLocked;
            // 임계 금리도 리스트와 같은 값을 넘긴다 — 빠뜨리면 #최고이율 판정이 정적 태그 폴백으로
            // 떨어져서 같은 응답 안에서 카드 totalScore와 상세 matchScore가 갈린다.
            matchScore = matchScoreService
                    .score(product, selected, calcRequest, keywords, includeTx, bankMaxInterestThreshold)
                    .totalScore();
        }

        GovernmentDetailDto governmentDetail = null;
        BankDetailDto bankDetail = !government && !subscription && selected != null
                ? new BankDetailDto(
                        selected.getBaseRate() != null ? selected.getBaseRate().doubleValue() : null,
                        selected.getMaxRate() != null ? selected.getMaxRate().doubleValue() : null,
                        null,
                        List.of(),
                        List.of()
                )
                : null;
        List<RateTableRowDto> rateTable = subscription
                ? null
                : buildRateTable(detailProperties, government);
        if (showMetrics) {
            if (government) {
                governmentDetail = rateCalculatorService.governmentDetail(selected, calcRequest);
            } else {
                bankDetail = rateCalculatorService.bankDetail(selected, calcRequest, keywords);
            }
        }

        ApplyLink applyLink = ApplyLinkResolver.resolve(selected);

        return ProductDetailResponseDto.builder()
                .productId(product.getId())
                .productPropertyId(selected != null ? selected.getId() : null)
                .productType(product.getType())
                .sourceCode(product.getSource().getCode())
                .productName(product.getDisplayProductName())
                .providerName(providerName(selected))
                // 태그는 카드에 표시된 옵션 기준이다. 다른 기간 옵션의 #최고이율·기간 태그가 붙지 않게 한다(Y3-2-007).
                // 옵션을 지정하지 않은 조회만 전체 옵션을 합친다. 금리표와 saveTrms는 전체 옵션을 유지한다.
                .keywords(productDisplayKeywordService.resolve(
                        product,
                        requestedProperty && selected != null ? List.of(selected) : detailProperties,
                        bankMaxInterestThreshold
                ))
                .content(product.getContent())
                .contentSummary(product.getContentSummary())
                .saveTrms(saveTrms(detailProperties))
                .saveTrm(selected != null ? selected.getSaveTrm() : null)
                .matchScore(matchScore)
                .minAge(selected != null ? selected.getMinAge() : null)
                .maxAge(selected != null ? selected.getMaxAge() : null)
                .minMonthlyLimit(selected != null ? selected.getMinMonthlyLimit() : null)
                .maxMonthlyLimit(selected != null ? selected.getMaxMonthlyLimit() : null)
                .minDepositAmount(selected != null ? selected.getMinDepositAmount() : null)
                .maxDepositAmount(selected != null ? selected.getMaxDepositAmount() : null)
                .requiresHomeless(selected != null ? selected.getRequiresHomeless() : null)
                .requiresHouseholder(selected != null ? selected.getRequiresHouseholder() : null)
                .joinMethod(product.getJoinMethod())
                .eligibilityText(product.getEligibilityText())
                .cautionText(product.getCautionText())
                .recruitmentPeriod(product.getRecruitmentPeriod())
                .reserveType(selected != null ? selected.getReserveType() : null)
                .reserveTypeName(selected != null && selected.getReserveType() != null
                        ? selected.getReserveType().getLabel() : null)
                .applyStatus(ProductAvailability.applyStatus(selected))
                .applyUrl(applyLink.applyUrl())
                // 상세는 버튼 문구용 기관명으로 providerName을 쓰므로 officialChannelName은 노출하지 않는다.
                .officialChannelUrl(applyLink.officialChannelUrl())
                .metricsLocked(metricsLocked)
                .lockMessage(metricsLocked ? METRICS_LOCK_MESSAGE : null)
                .government(governmentDetail)
                .bank(bankDetail)
                .rateTable(rateTable)
                .build();
    }

    private ProductProperty selectProperty(
            Product product,
            List<ProductProperty> detailCandidates,
            Long productPropertyId
    ) {
        if (productPropertyId != null) {
            return product.getProperties().stream()
                    .filter(property -> productPropertyId.equals(property.getId()))
                    .findFirst()
                    .orElseThrow(() -> new BusinessException(SearchErrorCode.PRODUCT_NOT_FOUND));
        }
        return detailCandidates.stream()
                .sorted(publishedRateOrder())
                .findFirst()
                .orElse(null);
    }

    private Comparator<ProductProperty> publishedRateOrder() {
        Comparator<BigDecimal> rateOrder = Comparator.nullsLast(Comparator.reverseOrder());
        return Comparator
                .comparing(ProductProperty::getMaxRate, rateOrder)
                .thenComparing(ProductProperty::getBaseRate, rateOrder)
                .thenComparing(ProductProperty::getId, Comparator.nullsLast(Comparator.naturalOrder()));
    }

    // 정부형은 기본/최고금리 공시 상품만 금리표 노출, 은행형은 전체 옵션.
    private List<RateTableRowDto> buildRateTable(List<ProductProperty> properties, boolean government) {
        return properties.stream()
                .filter(property -> !government || property.getBaseRate() != null || property.getMaxRate() != null)
                .map(property -> new RateTableRowDto(
                        property.getSaveTrm(),
                        property.getBaseRate() != null ? property.getBaseRate().doubleValue() : null,
                        property.getMaxRate() != null ? property.getMaxRate().doubleValue() : null,
                        property.getIntrRateType(),
                        property.getPreferentialRates().stream()
                                .map(rate -> new PreferentialConditionDto(
                                        rate.getKeywordCode(),
                                        rate.getRate() != null ? rate.getRate().doubleValue() : null,
                                        rate.getDescription()))
                                .toList()))
                .toList();
    }

    private Double bankMaxInterestThreshold(
            SearchRequestDto request,
            ResolvedKeywords keywords,
            boolean useRecommendationCandidates
    ) {
        if (!useRecommendationCandidates) {
            return BankMaxInterestPolicy.calculateThreshold(
                    productRepository.findJoinableMaxRatesBySourceCode(ProductSource.BANK_CODE).stream()
                            .map(BigDecimal::doubleValue)
                            .toList());
        }
        // 추천 모집단은 검색 한 번만큼 읽어야 해서 조건별로 캐시한다(#52). keywords는 request.options()로 정해지므로 키는 request다.
        return cacheManager.getCache(CacheConfig.BANK_MAX_INTEREST_THRESHOLD).get(request, () ->
                BankMaxInterestPolicy.calculateThresholdOf(
                        eligibilityFilterService.filterLongTermCandidates(request, keywords)));
    }

    private List<Integer> saveTrms(List<ProductProperty> properties) {
        return properties.stream()
                .map(ProductProperty::getSaveTrm)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
    }

    private String providerName(ProductProperty property) {
        return property != null && property.getProvider() != null
                ? property.getProvider().getName()
                : null;
    }
}
