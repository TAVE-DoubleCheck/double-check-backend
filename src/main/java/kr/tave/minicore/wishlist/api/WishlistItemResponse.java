package kr.tave.minicore.wishlist.api;

import kr.tave.minicore.product.api.ProductSummaryResponse;

import java.time.Instant;

/**
 * 찜 1건.
 *
 * @param product 상품 카드 정보 (상품 목록 API와 같은 모양). 지금 판매 중인 버전이 없으면 null → 화면은 "판매 종료"
 */
public record WishlistItemResponse(
        String productCode,
        Instant wishedAt,
        ProductSummaryResponse product
) {
}
