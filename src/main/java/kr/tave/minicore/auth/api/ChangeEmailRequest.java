package kr.tave.minicore.auth.api;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 이메일 변경. 인증 메일 없이 중복 검사만 한다 (단순화, API v0.4 3장) */
public record ChangeEmailRequest(
        @NotBlank String currentPassword,
        @NotBlank @Email @Size(max = 255) String newEmail
) {
}
