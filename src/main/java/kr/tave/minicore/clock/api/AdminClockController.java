package kr.tave.minicore.clock.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kr.tave.minicore.clock.ClockService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "직원 시스템 날짜", description = "직원 시연·테스트용 업무 날짜 조회")
@RestController
@RequestMapping("/api/admin/clock")
public class AdminClockController {
    private final ClockService clock;
    private final ClockAdvanceService advanceService;

    public AdminClockController(ClockService clock, ClockAdvanceService advanceService) {
        this.clock = clock;
        this.advanceService = advanceService;
    }

    @Operation(summary = "직원용 업무 날짜 조회", description = "ADMIN 권한이 필요합니다. 날짜를 변경하지 않습니다.")
    @GetMapping
    public ResponseEntity<ClockResponse> today() {
        // 인증과 ADMIN 권한은 SecurityConfig의 /api/admin/** 규칙에서 검사한다.
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ClockResponse(clock.today()));
    }

    @Operation(summary = "직원용 업무 날짜 이동", description = "from과 days(1~366) 또는 months(1~12) 중 하나를 입력합니다. 실패한 날은 롤백됩니다.")
    @PostMapping("/advance")
    public ResponseEntity<ClockAdvanceResponse> advance(@Valid @RequestBody ClockAdvanceRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(advanceService.advance(request));
    }
}
