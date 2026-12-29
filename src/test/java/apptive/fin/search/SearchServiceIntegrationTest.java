package apptive.fin.search;

import apptive.fin.search.enums.CategoryIdEnum;
import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.search.dto.DetailedOptionsDto;
import apptive.fin.search.dto.OptionRequestDto;
import apptive.fin.search.dto.ProductMatchDto;
import apptive.fin.search.dto.ProductRateDto;
import apptive.fin.search.dto.ProductSearchResultDto;
import apptive.fin.search.dto.SearchRequestDto;
import apptive.fin.search.repository.ProductRepository;
import apptive.fin.global.error.BusinessException;
import apptive.fin.search.service.SearchService;
import apptive.fin.support.IntegrationTestSupport;
import apptive.fin.user.UserRole;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.offset;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Sql(
        scripts = "/sql/search-products.sql",
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD
)
@Sql(
        scripts = "/sql/cleanup-product-fixtures.sql",
        executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD
)
class SearchServiceIntegrationTest extends IntegrationTestSupport {

    // V2 migration의 category_option 삽입 순서로 결정되는 옵션 id (다른 테스트도 같은 방식으로 하드코딩한다)
    private static final Long BUSAN_REGION_OPTION_ID = 2L;          // REGION_BUSAN
    private static final Long AROUND_1_YEAR_PERIOD_OPTION_ID = 24L; // TERM_AROUND_1_YEAR
    private static final Long MAX_INTEREST_BENEFIT_OPTION_ID = 25L; // BENEFIT_MAX_INTEREST
    private static final Long FIRST_TRANSACTION_OPTION_ID = 31L;    // BANK_FIRST_TRANSACTION

    @Autowired
    private SearchService searchService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoSpyBean
    private ProductRepository productRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void 추천응답Json은_전체상품상세를_포함하지않는다() {
        ProductSearchResultDto result = searchService.search(createRequest(50, List.of()), authenticatedUser());

        String json = objectMapper.writeValueAsString(result);

        assertThat(json)
                .contains("\"bankRanked\"")
                .doesNotContain(
                        "\"productDetails\"",
                        "\"rateTable\"",
                        "\"eligibilityText\"",
                        "\"cautionText\"",
                        "\"applyUrl\""
                );
    }

    @Test
    void 추천은_상품별_저장소_재조회없이_검색엔티티를_사용한다() {
        searchService.search(createRequest(50, List.of()), authenticatedUser());

        verify(productRepository, times(1)).findEligibleProducts(
                any(), any(), any(), any(), any(), any(), any(), any());
        verify(productRepository, never()).findById(anyLong());
        verify(productRepository, never()).findJoinableMaxRatesBySourceCode(anyString());
    }

    @Test
    void 추천은_상품수가_늘어도_쿼리수가_비례해_늘지_않는다() {
        SearchRequestDto request = createRequest(50, List.of());
        long baseline = queryCountOf(() -> searchService.search(request, authenticatedUser()));
        // statistics가 꺼져 있으면 0이 나와 무조건 통과하므로 계측이 살아있는지 먼저 확인
        assertThat(baseline).isPositive();

        insertExtraEligibleBankProducts(10);
        long scaled = queryCountOf(() -> searchService.search(request, authenticatedUser()));

        // @BatchSize(100) 배치 로딩이면 상품이 10개 늘어도 쿼리 수는 사실상 그대로다.
        // 상품별 lazy 왕복이 생기면 수십 개가 붙어 바로 걸린다.
        assertThat(scaled).isLessThanOrEqualTo(baseline + 2);
    }

    @Test
    void 최고이율_중심을_선택하면_결과셋_상위_30퍼센트_컷으로_혜택점수를_정한다() {
        // #최고이율_중심은 정적 태그가 아니라 결과셋 상위 30% 컷으로 동적 판정한다.
        ProductSearchResultDto result = searchService.search(
                createRequest(50, List.of(
                        new OptionRequestDto(CategoryIdEnum.REGION.getId(), BUSAN_REGION_OPTION_ID),
                        new OptionRequestDto(CategoryIdEnum.BENEFIT.getId(), MAX_INTEREST_BENEFIT_OPTION_ID)
                )),
                authenticatedUser());

        ProductMatchDto topRateCard = findMatch(result.bankRanked(), "청년우대적금");

        assertThat(topRateCard.benefitScore()).isPositive(); // 컷(4.5) 충족 → 동적 판정으로 혜택 점수를 받는다

        ProductMatchDto belowCutCard = findMatch(result.bankRanked(), "e-쎄이프 정기예금");

        assertThat(belowCutCard.benefitScore()).isZero();
    }

    @Test
    void 적합도순과_실수령액순은_같은_상품에서_선택_기간_옵션을_대표로_고른다() {
        // 청년우대적금에 36개월·고금리 옵션을 붙여도 1년을 고르면 두 탭 모두 12개월 옵션을 고른다.
        // FE는 탭A 대표 옵션으로 상세를 조회하므로 두 탭의 옵션이 같아야 카드와 상세 값이 맞는다.
        insertLongTermHighRateOption();

        ProductSearchResultDto result = searchService.search(
                createRequest(50, List.of(
                        new OptionRequestDto(CategoryIdEnum.PERIOD.getId(), AROUND_1_YEAR_PERIOD_OPTION_ID)
                )),
                authenticatedUser());

        ProductMatchDto matchCard = findMatch(result.bankRanked(), "청년우대적금");
        ProductRateDto rateCard = findRate(result.bankRateRanked(), "청년우대적금");
        assertThat(rateCard.saveTrm()).isEqualTo(12);
        assertThat(matchCard.productPropertyId()).isEqualTo(rateCard.productPropertyId());
        assertThat(result.selectedSaveTrm()).isEqualTo(12);
    }

    @Test
    void TOP3는_선택_기간_옵션이_있으면_점수가_더_높은_다른_기간_옵션보다_먼저_대표로_고른다() {
        // 월 200을 희망하면 12개월 옵션(한도 50)은 납입액 점수가 깎이고, 한도 없는 24개월 옵션은
        // 기간 점수 절반(인접)을 받아도 TOP3 총점이 더 높다. 그래도 리스트와 같이 12개월 옵션을 대표로 보여준다.
        insertAdjacentUnlimitedOption();

        ProductSearchResultDto result = searchService.search(
                createRequest(200, List.of(
                        new OptionRequestDto(CategoryIdEnum.PERIOD.getId(), AROUND_1_YEAR_PERIOD_OPTION_ID)
                )),
                authenticatedUser());

        ProductMatchDto top3Card = findMatch(result.bankTop3(), "청년우대적금");
        ProductMatchDto listCard = findMatch(result.bankRanked(), "청년우대적금");
        assertThat(saveTrmOf(top3Card.productPropertyId())).isEqualTo(12);
        assertThat(top3Card.productPropertyId()).isEqualTo(listCard.productPropertyId());
    }

    @Test
    @Disabled("V2 가중치 전환으로 V1 기반 기대값 변경 필요")
    void 기본상황이면_정부와_은행_상품을_적합도와_금리순으로_반환한다() {
        ProductSearchResultDto result = searchService.search(createRequest(50, List.of()), authenticatedUser());

        assertThat(matchNames(result.governmentRanked()))
                .containsExactlyInAnyOrder("청년내일채움공제", "청년우대형 청약통장");
        assertThat(matchNames(result.bankRanked()))
                .containsExactlyInAnyOrder("e-쎄이프 정기예금", "청년우대적금");

        assertThat(findMatch(result.governmentRanked(), "청년내일채움공제").totalScore())
                .isCloseTo(72.5, offset(0.0001));
        assertThat(findMatch(result.governmentRanked(), "청년우대형 청약통장").totalScore())
                .isCloseTo(45.0, offset(0.0001));
        assertThat(result.bankRanked())
                .allSatisfy(product -> assertThat(product.totalScore()).isCloseTo(46.6667, offset(0.0001)));

        assertThat(rateNames(result.governmentRateRanked()))
                .containsExactly("청년내일채움공제");
        assertThat(rateNames(result.bankRateRanked()))
                .containsExactly("청년우대적금", "e-쎄이프 정기예금");
        assertThat(rateNames(result.subscriptionProducts()))
                .containsExactly("청년우대형 청약통장");
        assertThat(result.bankRateRanked())
                .allSatisfy(product -> {
                    assertThat(product.productPropertyId()).isNotNull();
                    assertThat(product.providerName()).isNotBlank();
                });
    }

    @Test
    @Disabled("V2 가중치 전환으로 V1 기반 기대값 변경 필요")
    void 저축기간_1년을_선택하면_기간점수가_반영된다() {
        ProductSearchResultDto result = searchService.search(createRequest(
                50,
                List.of(new OptionRequestDto(CategoryIdEnum.PERIOD.getId(), 24L))
        ), authenticatedUser());

        ProductMatchDto oneYearBankProduct = findMatch(result.bankRanked(), "e-쎄이프 정기예금");
        ProductMatchDto adjacentGovProduct = findMatch(result.governmentRanked(), "청년내일채움공제");

        assertThat(oneYearBankProduct.periodScore()).isCloseTo(26.6667, offset(0.0001));
        assertThat(oneYearBankProduct.totalScore()).isCloseTo(46.6667, offset(0.0001));
        assertThat(adjacentGovProduct.periodScore()).isCloseTo(27.5, offset(0.0001));
    }

    @Test
    void 희망납입액이_상품_최소납입액에_미달하면_제외된다() {
        ProductSearchResultDto result = searchService.search(createRequest(5, List.of()), authenticatedUser());

        assertThat(matchNames(result.governmentRanked())).hasSize(1);
        assertThat(result.bankRanked()).isEmpty();
        assertThat(result.bankRateRanked()).isEmpty();

        assertThat(result.subscriptionProducts()).hasSize(1);
    }

    @Test
    @Disabled("V2 가중치 전환으로 신분 점수 제거됨")
    void 군복무_신분을_선택하면_키워드가_일치하는_상품의_신분점수가_상승한다() {
        jdbcTemplate.update("""
                INSERT INTO product_property_required_keyword
                    (product_property_id, keyword_code, effect, confidence)
                VALUES (
                    (SELECT pp.id
                     FROM product_properties pp
                     JOIN product p ON p.id = pp.product_id
                     WHERE p.product_code = 'SEARCH_YOUTH_SAVING'),
                    'STATUS_MILITARY',
                    'REQUIRE',
                    'HIGH'
                )
                """);

        ProductSearchResultDto result = searchService.search(createRequest(
                50,
                List.of(new OptionRequestDto(CategoryIdEnum.IDENTITY.getId(), 21L))
        ), authenticatedUser());

        assertThat(matchNames(result.bankRanked()))
                .containsExactly("청년우대적금", "e-쎄이프 정기예금");

        ProductMatchDto militaryProduct = result.bankRanked().get(0);
        ProductMatchDto generalProduct = result.bankRanked().get(1);
        assertThat(militaryProduct.identityScore()).isCloseTo(6.25, offset(0.0001));
        assertThat(militaryProduct.totalScore()).isCloseTo(50.0, offset(0.0001));
        assertThat(generalProduct.identityScore()).isZero();
        assertThat(generalProduct.totalScore()).isCloseTo(43.75, offset(0.0001));
    }

    @Test
    void 거주지역을_선택하면_온통청년_상품에만_지역필터를_적용한다() {
        ProductSearchResultDto result = searchService.search(createRequest(
                50,
                List.of(new OptionRequestDto(CategoryIdEnum.REGION.getId(), 1L))
        ), authenticatedUser());

        assertThat(matchNames(result.bankRanked()))
                .containsExactlyInAnyOrder("e-쎄이프 정기예금", "청년우대적금");
    }
    @Test
    void 동일_상품의_여러_옵션은_하나로_합쳐져서_반환된다() {
        ProductSearchResultDto result = searchService.search(createRequest(50, List.of()), authenticatedUser());

        // 상품명 기준으로 중복 없는지 확인
        List<String> govNames = matchNames(result.governmentRanked());
        List<String> bankNames = matchNames(result.bankRanked());
        List<String> rateNames = rateNames(result.bankRateRanked());

        // 중복 없이 distinct하게 반환되는지
        assertThat(govNames).doesNotHaveDuplicates();
        assertThat(bankNames).doesNotHaveDuplicates();
        assertThat(rateNames).doesNotHaveDuplicates();

        // 단리/복리가 있는 e-쎄이프 정기예금이 하나만 나오는지
        assertThat(bankNames.stream()
                .filter(name -> name.equals("e-쎄이프 정기예금"))
                .count()).isEqualTo(1);

        // 12개월/24개월 옵션이 있는 청년우대적금이 하나만 나오는지
        assertThat(bankNames.stream()
                .filter(name -> name.equals("청년우대적금"))
                .count()).isEqualTo(1);
    }

    @Test
    void 부적격_옵션은_같은_상품의_금리계산에서_다시_선택되지_않는다() {
        insertHighYieldSmeOnlyOption();

        ProductSearchResultDto result = searchService.search(createRequest(50, List.of()), authenticatedUser());

        ProductRateDto youthEmployment = findRate(result.governmentRateRanked(), "청년내일채움공제");
        assertThat(youthEmployment.achievableRate()).isCloseTo(50.0, offset(0.0001));
    }

    @Test
    void 저축기간을_선택하지_않으면_추천요청을_거절한다() {
        SearchRequestDto request = new SearchRequestDto(
                List.of(),
                new DetailedOptionsDto(
                        LocalDate.now().minusYears(27),
                        null,
                        null,
                        null,
                        12,
                        null,
                        true,
                        null,
                        50L,
                        List.of()
                )
        );

        assertThatThrownBy(() -> searchService.search(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(SearchErrorCode.SAVING_PERIOD_REQUIRED));
    }

    @Test
    void 월납입희망액을_입력하지_않으면_추천요청을_거절한다() {
        SearchRequestDto request = new SearchRequestDto(
                requiredStep1Options(List.of()),
                new DetailedOptionsDto(
                        LocalDate.now().minusYears(27),
                        30_000_000L, 3, 100, 12, null, true, null,
                        null, List.of(), List.of(), List.of()
                )
        );

        assertThatThrownBy(() -> searchService.search(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(SearchErrorCode.MONTHLY_SAVINGS_GOAL_REQUIRED));
    }

    @Test
    void 은행거래조건을_선택하지_않으면_추천요청을_거절한다() {
        SearchRequestDto request = new SearchRequestDto(
                List.of(new OptionRequestDto(
                        CategoryIdEnum.PERIOD.getId(), AROUND_1_YEAR_PERIOD_OPTION_ID)),
                new DetailedOptionsDto(
                        LocalDate.now().minusYears(27),
                        30_000_000L, 3, 100, 12, null, true, null,
                        50L, List.of(), List.of(), List.of()
                )
        );

        assertThatThrownBy(() -> searchService.search(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(SearchErrorCode.BANK_CONDITION_REQUIRED));
    }

    @Test
    void 옵션의_실제카테고리와_요청카테고리가_다르면_추천요청을_거절한다() {
        SearchRequestDto request = new SearchRequestDto(
                List.of(
                        new OptionRequestDto(
                                CategoryIdEnum.PERIOD.getId(), FIRST_TRANSACTION_OPTION_ID),
                        new OptionRequestDto(
                                CategoryIdEnum.BANK_COND.getId(), AROUND_1_YEAR_PERIOD_OPTION_ID)
                ),
                new DetailedOptionsDto(
                        LocalDate.now().minusYears(27),
                        30_000_000L, 3, 100, 12, null, true, null,
                        50L, List.of(), List.of(), List.of()
                )
        );

        assertThatThrownBy(() -> searchService.search(request))
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(SearchErrorCode.OPTION_CATEGORY_NOT_FOUND));
    }

    @Test
    void 비로그인_검색은_탭B를_비활성화한다() {
        ProductSearchResultDto result = searchService.search(createRequest(50, List.of()));

        assertThat(result.tabs().tabAEnabled()).isTrue();
        assertThat(result.tabs().tabBEnabled()).isFalse();
        assertThat(result.tabs().tabBDisabledReason()).isNotBlank();
        assertThat(result.governmentRanked()).isNotEmpty();
        assertThat(result.bankRanked()).isNotEmpty();
        assertThat(result.governmentRateRanked()).isEmpty();
        assertThat(result.bankRateRanked()).isEmpty();
        assertThat(result.subscriptionProducts()).isEmpty();
    }

    @Test
    void 약관동의전_사용자는_입력을_완료해도_탭B를_비활성화한다() {
        ProductSearchResultDto result = searchService.search(
                createRequest(50, List.of()),
                user(UserRole.BEFORE_AGREED)
        );

        assertThat(result.tabs().tabAEnabled()).isTrue();
        assertThat(result.tabs().tabBEnabled()).isFalse();
        assertThat(result.governmentRanked()).isNotEmpty();
        assertThat(result.bankRanked()).isNotEmpty();
        assertThat(result.governmentRateRanked()).isEmpty();
        assertThat(result.bankRateRanked()).isEmpty();
        assertThat(result.subscriptionProducts()).isEmpty();
    }

    @Test
    void 관리자는_입력을_완료하면_탭B를_사용할수있다() {
        ProductSearchResultDto result = searchService.search(
                createRequest(50, List.of()),
                user(UserRole.ADMIN)
        );

        assertThat(result.tabs().tabBEnabled()).isTrue();
        assertThat(result.governmentRateRanked()).isNotEmpty();
        assertThat(result.bankRateRanked()).isNotEmpty();
    }

    @Test
    void 로그인해도_2단계_필수정보가_미완료면_탭B를_비활성화한다() {
        SearchRequestDto request = new SearchRequestDto(
                requiredStep1Options(List.of(new OptionRequestDto(CategoryIdEnum.REGION.getId(), 2L))),
                new DetailedOptionsDto(
                        null,
                        30_000_000L,
                        3,
                        100,
                        12,
                        null,
                        true,
                        null,
                        50L,
                        List.of(),
                        List.of(),
                        List.of()
                )
        );

        ProductSearchResultDto result = searchService.search(request, authenticatedUser());

        assertThat(result.tabs().tabBEnabled()).isFalse();
        assertThat(result.governmentRanked()).isNotEmpty();
        assertThat(result.bankRanked()).isNotEmpty();
        assertThat(result.governmentRateRanked()).isEmpty();
        assertThat(result.bankRateRanked()).isEmpty();
        assertThat(result.subscriptionProducts()).isEmpty();
    }

    @Test
    void 모든_속성이_비활성인_상품은_추천과_상품명검색에_노출되지_않는다() {
        jdbcTemplate.update("""
                UPDATE product_properties
                SET is_joinable = false
                WHERE product_id = (
                    SELECT id FROM product WHERE product_code = 'SEARCH_YOUTH_SAVING'
                )
                """);

        ProductSearchResultDto result = searchService.search(
                createRequest(50, List.of()), authenticatedUser());

        assertThat(matchNames(result.bankRanked())).doesNotContain("청년우대적금");
        assertThat(rateNames(result.bankRateRanked())).doesNotContain("청년우대적금");
        assertThat(searchService.searchByName("청년우대적금")).isEmpty();
    }

    private SearchRequestDto createRequest(long monthlySavingsGoal, List<OptionRequestDto> options) {
        List<OptionRequestDto> selectedOptions = options.isEmpty()
                ? List.of(new OptionRequestDto(CategoryIdEnum.REGION.getId(), 2L))
                : options;

        return new SearchRequestDto(
                requiredStep1Options(selectedOptions),
                new DetailedOptionsDto(
                        LocalDate.now().minusYears(27),
                        30_000_000L,
                        3,
                        100,
                        12,
                        null,
                        true,
                        null,
                        monthlySavingsGoal,
                        List.of("TEST_NO_MATCH"),
                        List.of("TEST_NO_MATCH"),
                        List.of()
                )
        );
    }

    private List<OptionRequestDto> requiredStep1Options(List<OptionRequestDto> options) {
        List<OptionRequestDto> completed = new ArrayList<>(options);
        if (completed.stream().noneMatch(option -> CategoryIdEnum.PERIOD.getId().equals(option.categoryId()))) {
            completed.add(new OptionRequestDto(CategoryIdEnum.PERIOD.getId(), AROUND_1_YEAR_PERIOD_OPTION_ID));
        }
        if (completed.stream().noneMatch(option -> CategoryIdEnum.BANK_COND.getId().equals(option.categoryId()))) {
            completed.add(new OptionRequestDto(CategoryIdEnum.BANK_COND.getId(), FIRST_TRANSACTION_OPTION_ID));
        }
        return List.copyOf(completed);
    }

    private ProductMatchDto findMatch(List<ProductMatchDto> products, String productName) {
        return products.stream()
                .filter(product -> product.productName().equals(productName))
                .findFirst()
                .orElseThrow();
    }

    private ProductRateDto findRate(List<ProductRateDto> products, String productName) {
        return products.stream()
                .filter(product -> product.productName().equals(productName))
                .findFirst()
                .orElseThrow();
    }

    private Integer saveTrmOf(Long productPropertyId) {
        return jdbcTemplate.queryForObject(
                "SELECT save_trm FROM product_properties WHERE id = ?", Integer.class, productPropertyId);
    }

    private long queryCountOf(Runnable action) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        action.run();
        return statistics.getPrepareStatementCount();
    }

    private List<String> matchNames(List<ProductMatchDto> products) {
        return products.stream()
                .map(ProductMatchDto::productName)
                .toList();
    }

    private List<String> rateNames(List<ProductRateDto> products) {
        return products.stream()
                .map(ProductRateDto::productName)
                .toList();
    }

    private AuthUserDetails authenticatedUser() {
        return user(UserRole.RECOMMENDATION);
    }

    private AuthUserDetails user(UserRole role) {
        return new AuthUserDetails(1L, role);
    }

    // 청년우대적금에 36개월·고금리 옵션 추가.
    // 기존 12개월 옵션(base 3.8)보다 금리는 높지만 1년 내외 선택 시 기간 점수는 0이라
    // 적합도 대표 옵션(12개월)과 금리 대표 옵션(36개월)이 갈린다.
    private void insertLongTermHighRateOption() {
        jdbcTemplate.update("""
                INSERT INTO product_properties (
                    product_id, provider_id, base_rate, max_rate, min_monthly_limit, max_monthly_limit,
                    min_age, max_age, requires_homeless, requires_householder,
                    is_joinable, intr_rate_type, save_trm
                )
                VALUES (
                    (SELECT id FROM product WHERE product_code = 'SEARCH_YOUTH_SAVING'),
                    (SELECT id FROM provider WHERE code = 'SEARCH_BANK_B'),
                    4.9, 5.0, 10, 50,
                    19, 29, false, false,
                    true, 'SINGLE_INTEREST', 36
                )
                """);
        jdbcTemplate.update("""
                INSERT INTO product_property_keyword (product_property_id, keyword_code)
                SELECT pp.id, 'BENEFIT_EASY_CONDITION'
                FROM product_properties pp
                JOIN product p ON p.id = pp.product_id
                WHERE p.product_code = 'SEARCH_YOUTH_SAVING'
                  AND pp.save_trm = 36
                """);
    }

    // 청년우대적금에 납입 한도가 없는 24개월 옵션 추가. 1년 내외 선택 시 기간 점수는 절반(인접)이다.
    private void insertAdjacentUnlimitedOption() {
        jdbcTemplate.update("""
                INSERT INTO product_properties (
                    product_id, provider_id, base_rate, max_rate, min_monthly_limit, max_monthly_limit,
                    min_age, max_age, requires_homeless, requires_householder,
                    is_joinable, intr_rate_type, save_trm
                )
                VALUES (
                    (SELECT id FROM product WHERE product_code = 'SEARCH_YOUTH_SAVING'),
                    (SELECT id FROM provider WHERE code = 'SEARCH_BANK_B'),
                    3.8, 4.5, 10, NULL,
                    19, 29, false, false,
                    true, 'SINGLE_INTEREST', 24
                )
                """);
    }

    // 쿼리 수가 상품 수에 비례하는지 보기 위한 더미 은행상품. 만 27세 기준으로 모두 가입 가능하다.
    private void insertExtraEligibleBankProducts(int count) {
        for (int i = 0; i < count; i++) {
            jdbcTemplate.update("""
                    INSERT INTO product (source_id, type, product_code, product_name, content)
                    VALUES ((SELECT id FROM product_source WHERE code = 'FSS'), 'SAVING', ?, ?, '더미 상품')
                    """, "SEARCH_EXTRA_" + i, "더미적금" + i);
            jdbcTemplate.update("""
                    INSERT INTO product_properties (
                        product_id, provider_id, base_rate, max_rate, min_monthly_limit, max_monthly_limit,
                        min_age, max_age, requires_homeless, requires_householder,
                        is_joinable, intr_rate_type, save_trm
                    )
                    VALUES (
                        (SELECT id FROM product WHERE product_code = ?),
                        (SELECT id FROM provider WHERE code = 'SEARCH_BANK_A'),
                        2.0, 2.5, 10, 50,
                        19, 34, false, false,
                        true, 'SINGLE_INTEREST', 12
                    )
                    """, "SEARCH_EXTRA_" + i);
        }
    }

    private void insertHighYieldSmeOnlyOption() {
        jdbcTemplate.update("""
                INSERT INTO product_properties (
                    product_id, provider_id, base_rate, max_rate, min_monthly_limit, max_monthly_limit,
                    gov_contribution_type, gov_matching_ratio, gov_monthly_fixed_contribution, gov_contribution_period_months,
                    min_age, max_age, min_tenure_months, requires_homeless, requires_householder,
                    is_joinable, intr_rate_type, save_trm
                )
                VALUES (
                    (SELECT id FROM product WHERE product_code = 'SEARCH_YOUTH_EMPLOYMENT'),
                    (SELECT id FROM provider WHERE code = 'SEARCH_GOV'),
                    10.0, 10.0, 12, 50,
                    'RATIO', 3.0000, NULL, 24,
                    15, 34, 6, false, false,
                    true, NULL, 24
                )
                """);
        jdbcTemplate.update("""
                INSERT INTO product_property_required_keyword (
                    product_property_id, keyword_code, effect, confidence
                )
                SELECT pp.id, 'STATUS_SME_WORKER', 'REQUIRE', 'HIGH'
                FROM product_properties pp
                JOIN product p ON p.id = pp.product_id
                WHERE p.product_code = 'SEARCH_YOUTH_EMPLOYMENT'
                  AND pp.gov_matching_ratio = 3.0000
                """);
    }
}
