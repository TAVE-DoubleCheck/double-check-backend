package kr.tave.minicore.auth.api;

import kr.tave.minicore.auth.domain.Role;
import kr.tave.minicore.auth.domain.User;
import kr.tave.minicore.product.domain.Sex;

import java.time.Instant;
import java.time.LocalDate;

/**
 * 회원 정보 응답 (로그인 응답의 user, 마이페이지 GET /api/me). 비밀번호 해시는 절대 넣지 않는다.
 *
 * @param createdAt           회원가입 일시
 * @param emailOptInChangedAt 알림 동의·철회를 마지막으로 바꾼 일시. 한 번도 안 바꿨으면 null
 */
public record UserResponse(
        long id,
        String email,
        String name,
        LocalDate birthDate,
        Sex sex,
        Role role,
        boolean emailOptIn,
        Instant emailOptInChangedAt,
        Instant createdAt
) {
    public static UserResponse from(User u) {
        return new UserResponse(u.getId(), u.getEmail(), u.getName(), u.getBirthDate(), u.getSex(), u.getRole(),
                u.isEmailOptIn(), u.getEmailOptInChangedAt(), u.getCreatedAt());
    }
}
