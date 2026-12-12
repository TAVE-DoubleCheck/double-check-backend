package kr.tave.minicore.auth.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.auth.service.MyAccountService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "마이페이지", description = "내 정보, 이메일·비밀번호 변경, 이메일 알림 동의")
@RestController
@RequestMapping("/api/me")
public class MeController {

    private final MyAccountService accountService;

    public MeController(MyAccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "내 정보", description = "이름, 이메일, 생년월일, 성별, 가입 일시, 알림 동의 상태")
    @GetMapping
    public UserResponse me(@AuthenticationPrincipal LoginUser me) {
        return accountService.me(me);
    }

    @Operation(summary = "이메일 변경", description = "현재 비밀번호 필요. 중복이면 409 EMAIL_ALREADY_EXISTS, 비밀번호 틀림 400 CURRENT_PASSWORD_MISMATCH")
    @PatchMapping("/email")
    public UserResponse changeEmail(@AuthenticationPrincipal LoginUser me, @Valid @RequestBody ChangeEmailRequest req) {
        return accountService.changeEmail(me, req);
    }

    @Operation(summary = "비밀번호 변경", description = "현재 비밀번호 + 새 비밀번호(8~64자). 성공 204")
    @PatchMapping("/password")
    public ResponseEntity<Void> changePassword(@AuthenticationPrincipal LoginUser me,
                                               @Valid @RequestBody ChangePasswordRequest req) {
        accountService.changePassword(me, req);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "이메일 알림 동의/철회", description = "emailOptIn true/false. 값이 바뀔 때 변경 일시를 기록")
    @PatchMapping("/notifications")
    public UserResponse changeNotifications(@AuthenticationPrincipal LoginUser me,
                                            @Valid @RequestBody NotificationRequest req) {
        return accountService.changeNotifications(me, req.emailOptIn());
    }
}
