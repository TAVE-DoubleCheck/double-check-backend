package kr.tave.minicore.auth.api;

import jakarta.validation.constraints.NotNull;

/** 이메일 알림 동의(true) / 철회(false) */
public record NotificationRequest(@NotNull Boolean emailOptIn) {
}
