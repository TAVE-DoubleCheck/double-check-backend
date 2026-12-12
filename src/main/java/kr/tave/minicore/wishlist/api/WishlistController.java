package kr.tave.minicore.wishlist.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.wishlist.service.WishlistService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "찜", description = "상품 찜 목록·추가·해제 (로그인 필요)")
@RestController
@RequestMapping("/api/me/wishlist")
public class WishlistController {

    private final WishlistService wishlistService;

    public WishlistController(WishlistService wishlistService) {
        this.wishlistService = wishlistService;
    }

    @Operation(summary = "찜 목록 (N8)", description = "최근 찜한 순. 상품 카드 정보 포함 (판매 중이 아니면 product = null)")
    @GetMapping
    public PageResponse<WishlistItemResponse> list(@AuthenticationPrincipal LoginUser me,
                                                   @RequestParam(defaultValue = "0") @Min(0) int page,
                                                   @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return wishlistService.list(me, page, size);
    }

    @Operation(summary = "찜 추가 (N9)", description = "이미 찜했어도 200 (여러 번 눌러도 결과 같음). 없는 상품코드 404 PRODUCT_NOT_FOUND")
    @PutMapping("/{productCode}")
    public WishlistItemResponse add(@AuthenticationPrincipal LoginUser me, @PathVariable String productCode) {
        return wishlistService.add(me, productCode);
    }

    @Operation(summary = "찜 해제 (N10)", description = "찜하지 않은 상품이어도 204")
    @DeleteMapping("/{productCode}")
    public ResponseEntity<Void> remove(@AuthenticationPrincipal LoginUser me, @PathVariable String productCode) {
        wishlistService.remove(me, productCode);
        return ResponseEntity.noContent().build();
    }
}
