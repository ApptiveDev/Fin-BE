package apptive.fin.notification.controller;

import apptive.fin.auth.security.AuthUserDetails;
import apptive.fin.notification.dto.JoinedProductCreateRequest;
import apptive.fin.notification.dto.JoinedProductResponse;
import apptive.fin.notification.dto.JoinedProductUpdateRequest;
import apptive.fin.notification.service.JoinedProductService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@Tag(name = "Joined Products", description = "내 가입 상품 API")
@RestController
@RequestMapping("/joined-products")
@RequiredArgsConstructor
@PreAuthorize("hasAnyAuthority('RECOMMENDATION', 'ADMIN')")
public class JoinedProductController {

    private final JoinedProductService joinedProductService;

    @Operation(summary = "내 가입 상품 목록", description = "만기일이 가까운 순으로 조회합니다.")
    @GetMapping
    public List<JoinedProductResponse> getJoinedProducts(@AuthenticationPrincipal AuthUserDetails userDetails) {
        return joinedProductService.getJoinedProducts(userDetails.getId());
    }

    @Operation(summary = "가입 상품 등록", description = "찜한 상품을 가입 상품으로 등록하고 만기 30일·7일 전 알림을 설정합니다. 상품당 한 번만 등록할 수 있습니다.")
    @PostMapping
    public ResponseEntity<JoinedProductResponse> register(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @Valid @RequestBody JoinedProductCreateRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(joinedProductService.register(userDetails.getId(), request));
    }

    @Operation(summary = "가입 상품 수정", description = "가입일과 저축 기간을 바꾸고 만기 알림 일정을 다시 잡습니다.")
    @PutMapping("/{id}")
    public JoinedProductResponse update(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @PathVariable Long id,
            @Valid @RequestBody JoinedProductUpdateRequest request
    ) {
        return joinedProductService.update(userDetails.getId(), id, request);
    }

    @Operation(summary = "가입 상품 삭제", description = "가입 상품과 만기 알림을 함께 삭제합니다.")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @AuthenticationPrincipal AuthUserDetails userDetails,
            @PathVariable Long id
    ) {
        joinedProductService.delete(userDetails.getId(), id);
        return ResponseEntity.noContent().build();
    }
}
