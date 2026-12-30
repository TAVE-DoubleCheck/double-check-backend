package kr.tave.minicore.product.repository;

import kr.tave.minicore.product.domain.PremiumRate;
import kr.tave.minicore.product.domain.PremiumRateId;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface PremiumRateRepository extends JpaRepository<PremiumRate, PremiumRateId> {

    /** 납입 플랜 유도용 튜플. 플랜 묶음 규칙은 PayTermPlanAssembler 참고 */
    @Query("""
            select distinct r.id.sex as sex, r.id.joinAge as joinAge, r.id.payTermYears as payTermYears
              from PremiumRate r
             where r.id.versionId = :versionId""")
    List<PayAgeView> findPayAgeTuples(@Param("versionId") long versionId);

    /** 버전의 보험기간 코드 DISTINCT ('99'=종신, 그 외 = 만기까지 남은 연수) */
    @Query("select distinct r.id.insureTermCode from PremiumRate r where r.id.versionId = :versionId")
    List<String> findDistinctInsureTermCodes(@Param("versionId") long versionId);

    /** 버전·성별의 가입나이 범위 (요율표 존재 여부로 가입 가능 나이를 판단한다 — 약관에 명시 없음) */
    @Query("""
            select min(r.id.joinAge) as min, max(r.id.joinAge) as max
              from PremiumRate r
             where r.id.versionId = :versionId and r.id.sex = :sex""")
    AgeRangeView findJoinAgeRange(@Param("versionId") long versionId, @Param("sex") Character sex);

    /** 버전·성별·납입년수의 가입나이 범위 (시뮬레이터: 납입기간별 가입나이 검증, 사업방법서 2.가·나 대응) */
    @Query("""
            select min(r.id.joinAge) as min, max(r.id.joinAge) as max
              from PremiumRate r
             where r.id.versionId = :versionId and r.id.sex = :sex
               and r.id.payTermYears = :payTermYears and r.id.insureTermCode = :insureTermCode""")
    AgeRangeView findJoinAgeRange(@Param("versionId") long versionId, @Param("sex") Character sex,
                                  @Param("payTermYears") short payTermYears,
                                  @Param("insureTermCode") String insureTermCode);

    /** 버전·성별·보험나이·보험기간으로 고를 수 있는 납입년수 (상품 비교: 납입기간 선택지) */
    @Query("""
            select distinct r.id.payTermYears
              from PremiumRate r
             where r.id.versionId = :versionId and r.id.sex = :sex
               and r.id.joinAge = :joinAge and r.id.insureTermCode = :insureTermCode
             order by r.id.payTermYears""")
    List<Short> findPayTermYears(@Param("versionId") long versionId, @Param("sex") Character sex,
                                 @Param("joinAge") short joinAge, @Param("insureTermCode") String insureTermCode);

    /** 버전의 기준단위금액 DISTINCT (현재 데이터는 1,000만 원 1종류여야 한다) */
    @Query("select distinct r.unitAmountWon from PremiumRate r where r.id.versionId = :versionId")
    List<Long> findDistinctUnitAmounts(@Param("versionId") long versionId);

    /** 종신 여부 판정용: 99가 아닌 보험기간 코드가 하나라도 있으면 TERM 상품 */
    boolean existsById_VersionIdAndId_InsureTermCodeNot(long versionId, String insureTermCode);
}
