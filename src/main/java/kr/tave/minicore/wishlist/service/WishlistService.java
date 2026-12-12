package kr.tave.minicore.wishlist.service;

import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.product.api.ProductSummaryResponse;
import kr.tave.minicore.product.repository.ProductRepository;
import kr.tave.minicore.product.query.ProductQueryService;
import kr.tave.minicore.wishlist.api.WishlistItemResponse;
import kr.tave.minicore.wishlist.domain.WishlistItem;
import kr.tave.minicore.wishlist.repository.WishlistRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 찜 (N8~N10). 추가·해제는 여러 번 불러도 결과가 같다.
 *  - 추가(PUT): 이미 있어도 200. 없는 상품코드만 404
 *  - 해제(DELETE): 없어도 204
 */
@Service
public class WishlistService {

    private final WishlistRepository wishlist;
    private final ProductRepository products;
    private final ProductQueryService productQuery;

    public WishlistService(WishlistRepository wishlist, ProductRepository products, ProductQueryService productQuery) {
        this.wishlist = wishlist;
        this.products = products;
        this.productQuery = productQuery;
    }

    @Transactional(readOnly = true)
    public PageResponse<WishlistItemResponse> list(LoginUser me, int page, int size) {
        Page<WishlistItem> items = wishlist.findByUserIdOrderByCreatedAtDescIdDesc(me.id(), PageRequest.of(page, size));
        Map<String, ProductSummaryResponse> cards = productCards();
        return new PageResponse<>(
                items.getContent().stream().map(w -> toResponse(w, cards)).toList(),
                page, size, items.getTotalElements());
    }

    @Transactional
    public WishlistItemResponse add(LoginUser me, String productCode) {
        if (!products.existsById(productCode)) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND, "상품 없음: " + productCode);
        }
        wishlist.insertIfAbsent(me.id(), productCode);
        WishlistItem item = wishlist.findByUserIdAndProductCode(me.id(), productCode).orElseThrow();
        return toResponse(item, productCards());
    }

    @Transactional
    public void remove(LoginUser me, String productCode) {
        wishlist.deleteByUserAndProduct(me.id(), productCode);
    }

    /** 상품 목록 API와 같은 카드 정보 (지금 판매 중인 버전 기준). 계산식·조회를 중복하지 않으려고 재사용 */
    private Map<String, ProductSummaryResponse> productCards() {
        return productQuery.list().stream()
                .collect(Collectors.toMap(ProductSummaryResponse::productCode, Function.identity()));
    }

    private static WishlistItemResponse toResponse(WishlistItem w, Map<String, ProductSummaryResponse> cards) {
        return new WishlistItemResponse(w.getProductCode(), w.getCreatedAt(), cards.get(w.getProductCode()));
    }
}
