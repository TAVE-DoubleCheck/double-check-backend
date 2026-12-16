package kr.tave.minicore.recommendation.saved.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import kr.tave.minicore.product.domain.Sex;
import kr.tave.minicore.recommendation.saved.port.KeepPlan;
import kr.tave.minicore.recommendation.saved.port.Purpose;
import kr.tave.minicore.recommendation.saved.port.RecommendationCalculator;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 저장한 추천 1건 (V14 recommendation_result). 입력 조건 + 규칙 버전 + 순위 목록. 저장 후 바꾸지 않는다 */
@Entity
@Table(name = "recommendation_result")
public class SavedRecommendation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Column(name = "birth_date", nullable = false, updatable = false)
    private LocalDate birthDate;

    @Column(name = "sex", nullable = false, updatable = false)
    private Character sex;

    @Column(name = "budget_won", nullable = false, updatable = false)
    private long budgetWon;

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, updatable = false)
    private Purpose purpose;

    @Enumerated(EnumType.STRING)
    @Column(name = "keep_plan", nullable = false, updatable = false)
    private KeepPlan keepPlan;

    @Column(name = "rule_version", nullable = false, updatable = false)
    private String ruleVersion;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @OneToMany(mappedBy = "result", cascade = CascadeType.PERSIST)
    @OrderBy("rankNo ASC")
    @BatchSize(size = 20)
    private List<SavedRecommendationItem> items = new ArrayList<>();

    protected SavedRecommendation() {
    }

    /** 서버가 다시 계산한 결과로 만든다 (화면 값을 믿지 않음) */
    public static SavedRecommendation of(long userId, RecommendationCalculator.Request input,
                                         RecommendationCalculator.Result result) {
        SavedRecommendation r = new SavedRecommendation();
        r.userId = userId;
        r.birthDate = input.birthDate();
        r.sex = input.sex().code();
        r.budgetWon = input.budgetWon();
        r.purpose = input.purpose();
        r.keepPlan = input.keepPlan();
        r.ruleVersion = result.ruleVersion();
        for (RecommendationCalculator.Item item : result.items()) {
            r.items.add(new SavedRecommendationItem(r, item));
        }
        return r;
    }

    public Long getId() {
        return id;
    }

    public Long getUserId() {
        return userId;
    }

    public LocalDate getBirthDate() {
        return birthDate;
    }

    public Sex getSex() {
        return Sex.valueOf(String.valueOf(sex));
    }

    public long getBudgetWon() {
        return budgetWon;
    }

    public Purpose getPurpose() {
        return purpose;
    }

    public KeepPlan getKeepPlan() {
        return keepPlan;
    }

    public String getRuleVersion() {
        return ruleVersion;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<SavedRecommendationItem> getItems() {
        return items;
    }
}
