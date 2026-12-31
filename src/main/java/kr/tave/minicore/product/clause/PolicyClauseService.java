package kr.tave.minicore.product.clause;

import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
public class PolicyClauseService {

    private final PolicyClauseRepository clauses;

    public PolicyClauseService(PolicyClauseRepository clauses) {
        this.clauses = clauses;
    }

    /**
     * @param eventCodes null이면 전체. 빈 목록이면 빈 결과 (청구 응답의 eventCodes가 비어 있을 때 그대로 넘겨도 되게)
     * @return 요청한 순서대로. 같은 값을 두 번 보내면 한 번만
     */
    public List<PolicyClauseResponse> find(List<String> eventCodes) {
        List<PolicyClauseResponse> all = clauses.findAll();
        if (eventCodes == null) {
            return all;
        }
        Map<String, PolicyClauseResponse> byCode = all.stream()
                .collect(Collectors.toMap(PolicyClauseResponse::eventCode, Function.identity()));
        List<String> codes = eventCodes.stream().map(String::strip).filter(c -> !c.isEmpty()).distinct().toList();
        List<String> missing = codes.stream().filter(c -> !byCode.containsKey(c)).toList();
        if (!missing.isEmpty()) {
            // 일부만 돌려주면 근거가 빠진 줄 모르고 지나간다
            throw new ApiException(ErrorCode.CLAUSE_NOT_FOUND, "약관 조항이 없는 이름표: " + String.join(", ", missing));
        }
        return codes.stream().map(byCode::get).toList();
    }
}
