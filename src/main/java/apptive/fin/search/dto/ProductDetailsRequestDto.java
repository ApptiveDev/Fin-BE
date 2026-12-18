package apptive.fin.search.dto;

import apptive.fin.search.enums.ProductCategoryEnum;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

// 상품 상세 여러 건 요청. 검색 조건은 모든 상품에 공통이고, 필드 의미는 ProductDetailRequestDto와 같다.
public record ProductDetailsRequestDto(
        @NotEmpty @Size(max = 200) List<@NotNull @Valid Item> items,
        List<OptionRequestDto> options,
        DetailedOptionsDto detailedOptions,
        ProductCategoryEnum category
) {
    public record Item(@NotNull Long productId, Long productPropertyId) {
    }
}
