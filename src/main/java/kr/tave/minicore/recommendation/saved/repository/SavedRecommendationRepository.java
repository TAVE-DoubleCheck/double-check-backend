package kr.tave.minicore.recommendation.saved.repository;

import kr.tave.minicore.recommendation.saved.domain.SavedRecommendation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SavedRecommendationRepository extends JpaRepository<SavedRecommendation, Long> {

    /** 최근 저장 순. 순위 목록은 @BatchSize로 한 번에 읽는다 (페이지 + 컬렉션 fetch join은 메모리 페이징이라 피함) */
    Page<SavedRecommendation> findByUserIdOrderByIdDesc(Long userId, Pageable pageable);

    @EntityGraph(attributePaths = "items")
    Optional<SavedRecommendation> findByIdAndUserId(Long id, Long userId);
}
