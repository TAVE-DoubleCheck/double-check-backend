package kr.tave.minicore.auth.service;

import kr.tave.minicore.auth.api.ChangeEmailRequest;
import kr.tave.minicore.auth.api.ChangePasswordRequest;
import kr.tave.minicore.auth.api.UserResponse;
import kr.tave.minicore.auth.domain.User;
import kr.tave.minicore.auth.repository.UserRepository;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/**
 * 마이페이지: 내 정보 조회, 이메일·비밀번호 변경, 이메일 알림 동의.
 * 생년월일·성별·이름은 바꾸지 않는다 (보험료 계산 원천이라 가입 후 고정).
 */
@Service
public class MyAccountService {

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock = Clock.systemUTC();

    public MyAccountService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public UserResponse me(LoginUser me) {
        return UserResponse.from(load(me));
    }

    /**
     * 이메일 변경. 현재 비밀번호 확인 → 중복 검사 → 변경.
     * 로그인 토큰 안의 email은 다음 로그인 때 새 값으로 바뀐다 (서버는 토큰의 id만 쓰므로 영향 없음).
     */
    @Transactional
    public UserResponse changeEmail(LoginUser me, ChangeEmailRequest req) {
        User user = load(me);
        requireCurrentPassword(user, req.currentPassword());
        String email = User.normalizeEmail(req.newEmail());
        if (email.equals(user.getEmail())) {
            return UserResponse.from(user);
        }
        if (users.existsByEmail(email)) {
            throw new ApiException(ErrorCode.EMAIL_ALREADY_EXISTS, "이미 가입된 이메일입니다.");
        }
        user.changeEmail(email);
        try {
            users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // 같은 이메일로 동시에 바꾸거나 가입한 경우 DB 유일 인덱스가 막는다
            throw new ApiException(ErrorCode.EMAIL_ALREADY_EXISTS, "이미 가입된 이메일입니다.");
        }
        return UserResponse.from(user);
    }

    /** 비밀번호 변경. 이미 발급된 토큰은 만료 시각까지 그대로 쓸 수 있다 (서버 측 로그아웃 없음, 1단계) */
    @Transactional
    public void changePassword(LoginUser me, ChangePasswordRequest req) {
        User user = load(me);
        requireCurrentPassword(user, req.currentPassword());
        user.changePasswordHash(passwordEncoder.encode(req.newPassword()));
    }

    @Transactional
    public UserResponse changeNotifications(LoginUser me, boolean emailOptIn) {
        User user = load(me);
        user.changeEmailOptIn(emailOptIn, Instant.now(clock));
        users.flush();
        return UserResponse.from(user);
    }

    private User load(LoginUser me) {
        // 토큰은 유효하지만 회원이 지워진 경우 → 다시 로그인하도록 401
        return users.findById(me.id())
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "로그인이 필요합니다."));
    }

    private void requireCurrentPassword(User user, String currentPassword) {
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ApiException(ErrorCode.CURRENT_PASSWORD_MISMATCH, "현재 비밀번호가 올바르지 않습니다.");
        }
    }
}
