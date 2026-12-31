package kr.tave.minicore.claim.service;

// 새 파일 (#75): 업로드 파일 검사·파일 이름 정리 단위 테스트 (DB·Docker 없이).

import kr.tave.minicore.claim.domain.DocumentType;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimDocumentFileCheckTest {

    /** 앞 5바이트가 %PDF- 이면 통과, 내용 그대로 돌려줌 */
    @Test
    void PDF_헤더가_있으면_통과() {
        byte[] pdf = "%PDF-1.4 body".getBytes(StandardCharsets.US_ASCII);
        assertThat(ClaimDocumentService.readPdf(file(pdf))).isEqualTo(pdf);
    }

    /** 이름·Content-Type이 PDF여도 내용이 아니면 거절. 4바이트("%PDF")처럼 짧은 것도 거절 */
    @Test
    void 내용이_PDF가_아니면_DOCUMENT_INVALID() {
        assertInvalid("<html><script>".getBytes(StandardCharsets.UTF_8));
        assertInvalid("%PDF".getBytes(StandardCharsets.US_ASCII));
        assertInvalid(new byte[0]);
    }

    /** 경로·제어 문자 제거, 비면 "종류.pdf", 255자 제한 */
    @Test
    void 파일_이름_정리() {
        assertThat(ClaimDocumentService.safeFileName("../../etc/a.pdf", DocumentType.ID_CARD)).isEqualTo("a.pdf");
        assertThat(ClaimDocumentService.safeFileName("C:\\Users\\me\\진단서.pdf", DocumentType.DIAGNOSIS))
                .isEqualTo("진단서.pdf");
        assertThat(ClaimDocumentService.safeFileName("a\r\nb.pdf", DocumentType.ID_CARD)).isEqualTo("ab.pdf");
        assertThat(ClaimDocumentService.safeFileName(null, DocumentType.CLAIM_FORM)).isEqualTo("claim_form.pdf");
        assertThat(ClaimDocumentService.safeFileName("dir/", DocumentType.ID_CARD)).isEqualTo("id_card.pdf");
        assertThat(ClaimDocumentService.safeFileName("가".repeat(300) + ".pdf", DocumentType.ID_CARD)).hasSize(255);
    }

    private static void assertInvalid(byte[] bytes) {
        assertThatThrownBy(() -> ClaimDocumentService.readPdf(file(bytes)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).code()).isEqualTo(ErrorCode.DOCUMENT_INVALID));
    }

    private static MockMultipartFile file(byte[] bytes) {
        return new MockMultipartFile("file", "a.pdf", "application/pdf", bytes);
    }
}
