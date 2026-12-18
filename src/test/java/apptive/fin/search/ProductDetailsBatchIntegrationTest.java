package apptive.fin.search;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.search.dto.DetailedOptionsDto;
import apptive.fin.search.dto.OptionRequestDto;
import apptive.fin.search.dto.ProductDetailRequestDto;
import apptive.fin.search.dto.ProductDetailResponseDto;
import apptive.fin.search.dto.ProductDetailsRequestDto;
import apptive.fin.search.enums.CategoryIdEnum;
import apptive.fin.search.enums.ProductCategoryEnum;
import apptive.fin.search.service.ProductDetailService;
import apptive.fin.support.IntegrationTestSupport;
import apptive.fin.user.UserRole;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 상세 배치는 단건 상세를 상품 수만큼 부른 것과 같은 값을, 상품 수에 비례하지 않는 쿼리로 돌려줘야 한다.
 */
@Sql(scripts = "/sql/search-products.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(scripts = "/sql/cleanup-product-fixtures.sql", executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class ProductDetailsBatchIntegrationTest extends IntegrationTestSupport {

    // migration의 category_option 삽입 순서로 결정되는 옵션 ID
    private static final Long AROUND_1_YEAR_PERIOD_OPTION_ID = 24L; // TERM_AROUND_1_YEAR
    private static final Long MAX_INTEREST_BENEFIT_OPTION_ID = 25L; // BENEFIT_MAX_INTEREST
    private static final Long FIRST_TRANSACTION_OPTION_ID = 31L;    // BANK_FIRST_TRANSACTION
    private static final Long TERM_1_MONTH_OPTION_ID = 37L;         // TERM_1_MONTH

    private static final AuthUserDetails USER = new AuthUserDetails(1L, UserRole.RECOMMENDATION);

    @Autowired
    private ProductDetailService productDetailService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Test
    void 목돈_배치는_요청한_순서대로_단건과_같은_상세를_반환한다() {
        // 나이 조건에 걸려 추천 후보에서는 빠지는 옵션. 컷 계산이 후보 옵션만 읽어도 상세에는 남아야 한다.
        insertOption("SEARCH_SAFE_DEPOSIT", 50, 60, 36);
        ProductDetailsRequestDto request = longTermRequest(
                "SEARCH_YOUTH_SAVING", "SEARCH_SAFE_DEPOSIT", "SEARCH_YOUTH_EMPLOYMENT", "SEARCH_SUBSCRIPTION");

        assertSameAsSingle(request, USER);
    }

    @Test
    void 비로그인_배치도_단건과_같이_개인화지표를_잠근다() {
        ProductDetailsRequestDto request = longTermRequest("SEARCH_YOUTH_SAVING", "SEARCH_YOUTH_EMPLOYMENT");

        List<ProductDetailResponseDto> details = assertSameAsSingle(request, null);

        assertThat(details).allSatisfy(detail -> assertThat(detail.metricsLocked()).isTrue());
    }

    // 파킹통장·단기 예금 픽스처. 목돈과 달리 예치액만으로 개인화된다.
    @Sql(scripts = "/sql/short-term-sorting-products.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    @Sql(scripts = "/sql/cleanup-product-fixtures.sql", executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
    @Test
    void 단기예치_배치는_파킹통장과_예적금_모두_단건과_같은_상세를_반환한다() {
        ProductDetailsRequestDto request = new ProductDetailsRequestDto(
                allItems(),
                List.of(
                        new OptionRequestDto(CategoryIdEnum.PERIOD.getId(), TERM_1_MONTH_OPTION_ID),
                        new OptionRequestDto(CategoryIdEnum.BANK_COND.getId(), FIRST_TRANSACTION_OPTION_ID)
                ),
                detailedOptions(null, 10_000_000L),
                ProductCategoryEnum.SHORT_TERM
        );

        List<ProductDetailResponseDto> details = assertSameAsSingle(request, USER);

        assertThat(details).allSatisfy(detail -> assertThat(detail.metricsLocked()).isFalse());
    }

    @Test
    void 없는_상품과_다른_상품의_옵션은_빼고_나머지만_반환한다() {
        Long saving = productId("SEARCH_YOUTH_SAVING");
        Long deposit = productId("SEARCH_SAFE_DEPOSIT");
        ProductDetailsRequestDto request = longTermRequest(List.of(
                new ProductDetailsRequestDto.Item(-1L, null),
                new ProductDetailsRequestDto.Item(deposit, propertyId("SEARCH_YOUTH_SAVING")),
                new ProductDetailsRequestDto.Item(saving, propertyId("SEARCH_YOUTH_SAVING"))
        ));

        assertThat(productDetailService.getProductDetails(request, USER))
                .extracting(ProductDetailResponseDto::productId)
                .containsExactly(saving);
    }

    @Test
    void 상품_수가_늘어도_쿼리_수는_늘지_않는다() {
        for (int i = 0; i < 40; i++) {
            insertBankProduct("SEARCH_BULK_" + i);
        }
        List<ProductDetailsRequestDto.Item> items = allItems();
        // 최고이율 컷 캐시를 채워, 상품 수와 무관한 최초 계산을 비교에서 뺀다.
        productDetailService.getProductDetails(longTermRequest(items), USER);

        long few = queryCountOf(() -> productDetailService.getProductDetails(longTermRequest(items.subList(0, 4)), USER));
        long many = queryCountOf(() -> productDetailService.getProductDetails(longTermRequest(items), USER));

        assertThat(items).hasSizeGreaterThan(40);
        assertThat(few).as("전제: 실제로 조회가 일어난다").isPositive();
        assertThat(many).isLessThanOrEqualTo(few);
    }

    @Test
    void 상품이_100개를_넘어도_추천_후보가_아닌_옵션이_빠지지_않는다() {
        // 컷 계산은 후보 옵션만 JOIN FETCH한다. @BatchSize(100)로 아직 안 읽은 상품이 남아 있으면
        // 그 상품의 옵션 컬렉션이 후보 옵션만으로 채워진다.
        for (int i = 0; i < 110; i++) {
            insertBankProduct("SEARCH_BULK_" + i);
        }
        insertBankProduct("SEARCH_LAST");
        insertOption("SEARCH_LAST", 50, 60, 36);

        List<ProductDetailResponseDto> details = assertSameAsSingle(longTermRequest(allItems()), USER);

        assertThat(details.getLast().rateTable()).as("마지막 상품의 옵션 2개").hasSize(2);
    }

    private List<ProductDetailResponseDto> assertSameAsSingle(ProductDetailsRequestDto request, AuthUserDetails viewer) {
        // 단건을 먼저 부르면 컷이 캐시되어, 배치가 직접 계산할 때의 차이를 놓친다.
        List<ProductDetailResponseDto> batch = productDetailService.getProductDetails(request, viewer);
        clearCaches();
        List<ProductDetailResponseDto> singles = request.items().stream()
                .map(item -> productDetailService.getProductDetail(
                        item.productId(),
                        new ProductDetailRequestDto(
                                item.productPropertyId(), request.options(), request.detailedOptions(), request.category()),
                        viewer))
                .toList();

        assertThat(batch).usingRecursiveComparison().isEqualTo(singles);
        return batch;
    }

    private ProductDetailsRequestDto longTermRequest(String... productCodes) {
        List<ProductDetailsRequestDto.Item> items = new ArrayList<>();
        for (String productCode : productCodes) {
            items.add(new ProductDetailsRequestDto.Item(productId(productCode), propertyId(productCode)));
        }
        return longTermRequest(items);
    }

    private ProductDetailsRequestDto longTermRequest(List<ProductDetailsRequestDto.Item> items) {
        return new ProductDetailsRequestDto(
                items,
                List.of(
                        new OptionRequestDto(CategoryIdEnum.PERIOD.getId(), AROUND_1_YEAR_PERIOD_OPTION_ID),
                        new OptionRequestDto(CategoryIdEnum.BENEFIT.getId(), MAX_INTEREST_BENEFIT_OPTION_ID),
                        new OptionRequestDto(CategoryIdEnum.BANK_COND.getId(), FIRST_TRANSACTION_OPTION_ID)
                ),
                detailedOptions(100L, null),
                ProductCategoryEnum.LONG_TERM
        );
    }

    private DetailedOptionsDto detailedOptions(Long monthlySavingsGoal, Long depositAmount) {
        return new DetailedOptionsDto(
                LocalDate.now().minusYears(27),
                30_000_000L, 3, 100, 12, null, true, null,
                monthlySavingsGoal,
                depositAmount,
                List.of("TEST_NO_MATCH"),
                List.of("TEST_NO_MATCH"),
                List.of()
        );
    }

    // 상품마다 첫 옵션 하나씩
    private List<ProductDetailsRequestDto.Item> allItems() {
        return jdbcTemplate.query("""
                SELECT product_id, MIN(id) AS property_id FROM product_properties
                GROUP BY product_id ORDER BY product_id
                """, (rs, rowNum) -> new ProductDetailsRequestDto.Item(
                rs.getLong("product_id"), rs.getLong("property_id")));
    }

    private Long productId(String productCode) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM product WHERE product_code = ?", Long.class, productCode);
    }

    private Long propertyId(String productCode) {
        return jdbcTemplate.queryForObject("""
                SELECT MIN(pp.id) FROM product_properties pp JOIN product p ON p.id = pp.product_id
                WHERE p.product_code = ?
                """, Long.class, productCode);
    }

    private void insertBankProduct(String productCode) {
        jdbcTemplate.update("""
                INSERT INTO provider (source_id, code, name)
                VALUES ((SELECT id FROM product_source WHERE code = 'FSS'), ?, ?)
                """, productCode, productCode);
        jdbcTemplate.update("""
                INSERT INTO product (source_id, type, product_code, product_name, content)
                VALUES ((SELECT id FROM product_source WHERE code = 'FSS'), 'SAVING', ?, ?, '')
                """, productCode, productCode);
        jdbcTemplate.update("""
                INSERT INTO product_properties
                    (product_id, provider_id, base_rate, max_rate, min_monthly_limit, max_monthly_limit, is_joinable, save_trm)
                VALUES ((SELECT id FROM product WHERE product_code = ?),
                        (SELECT id FROM provider WHERE code = ?), 2.0, 3.0, 10, 1000, true, 12)
                """, productCode, productCode);
    }

    private void insertOption(String productCode, int minAge, int maxAge, int saveTrm) {
        jdbcTemplate.update("""
                INSERT INTO product_properties
                    (product_id, provider_id, base_rate, max_rate, min_monthly_limit, max_monthly_limit,
                     min_age, max_age, is_joinable, save_trm)
                VALUES ((SELECT id FROM product WHERE product_code = ?),
                        (SELECT id FROM provider WHERE code = 'SEARCH_BANK_A'), 3.0, 3.2, 10, 100, ?, ?, true, ?)
                """, productCode, minAge, maxAge, saveTrm);
    }

    private long queryCountOf(Runnable action) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        action.run();
        return statistics.getPrepareStatementCount();
    }
}
