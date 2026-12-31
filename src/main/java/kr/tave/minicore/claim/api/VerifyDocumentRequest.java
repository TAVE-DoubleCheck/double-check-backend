package kr.tave.minicore.claim.api;

// 새 파일 (#72): 서류 확인 체크 요청. true = 확인함, false = 확인 취소. 누가·언제는 서버가 기록.

import jakarta.validation.constraints.NotNull;

public record VerifyDocumentRequest(@NotNull Boolean verified) {
}
