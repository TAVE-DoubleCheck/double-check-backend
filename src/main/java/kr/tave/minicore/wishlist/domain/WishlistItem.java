package kr.tave.minicore.wishlist.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** 찜 1건 (V12 wishlist). 추가·삭제는 리포지토리의 쿼리로만 한다 (INSERT ... ON CONFLICT DO NOTHING), 수정 없음 */
@Entity
@Table(name = "wishlist")
public class WishlistItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "product_code", nullable = false)
    private String productCode;

    @Column(name = "created_at", nullable = false, insertable = false)
    private Instant createdAt;

    protected WishlistItem() {
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public String getProductCode() {
        return productCode;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
