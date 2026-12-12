package kr.tave.minicore.wishlist.repository;

import kr.tave.minicore.wishlist.domain.WishlistItem;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface WishlistRepository extends JpaRepository<WishlistItem, Long> {

    /**
     * 찜 추가. 이미 있으면 아무것도 하지 않는다.
     * 동시에 두 번 눌러도 DB 유일 제약 + ON CONFLICT로 1행만 남고 오류도 나지 않는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT INTO wishlist (user_id, product_code) VALUES (:userId, :productCode)
            ON CONFLICT (user_id, product_code) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("userId") long userId, @Param("productCode") String productCode);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM WishlistItem w WHERE w.userId = :userId AND w.productCode = :productCode")
    int deleteByUserAndProduct(@Param("userId") long userId, @Param("productCode") String productCode);

    Optional<WishlistItem> findByUserIdAndProductCode(Long userId, String productCode);

    /** 최근에 찜한 순 */
    Page<WishlistItem> findByUserIdOrderByCreatedAtDescIdDesc(Long userId, Pageable pageable);
}
