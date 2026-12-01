package kr.tave.minicore.clock.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kr.tave.minicore.clock.ClockService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "직원 시스템 날짜", description = "직원 시연·테스트용 업무 날짜 조회")
@RestController
@RequestMapping("/api/admin/clock")
public class AdminClockController {
    private final ClockService clock;

    public AdminClockController(ClockService clock) {
        this.clock = clock;
    }

    @Operation(summary = "직원용 업무 날짜 조회", description = "ADMIN 권한이 필요합니다. 날짜를 변경하지 않습니다.")
    @GetMapping
    public ResponseEntity<ClockResponse> today() {
        // 인증과 ADMIN 권한은 SecurityConfig의 /api/admin/** 규칙에서 검사한다.
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new ClockResponse(clock.today()));
    }
}
