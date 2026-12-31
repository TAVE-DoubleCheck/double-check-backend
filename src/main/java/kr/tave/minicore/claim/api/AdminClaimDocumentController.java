package kr.tave.minicore.claim.api;

// 새 파일 (#72): 직원 서류 API. PDF 열람(API 13)·확인 체크(API 14). 대리 업로드(API 12)는 업로드 이슈.
//   /api/admin/** 라 ADMIN만.

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.claim.domain.ClaimDocument;
import kr.tave.minicore.claim.service.ClaimDocumentService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@Tag(name = "청구 서류 (직원)", description = "서류 PDF 열람·확인 체크")
@RestController
@RequestMapping("/api/admin/claims/{claimId}/documents")
public class AdminClaimDocumentController {

    private final ClaimDocumentService documents;

    public AdminClaimDocumentController(ClaimDocumentService documents) {
        this.documents = documents;
    }

    @Operation(summary = "서류 PDF 열람",
            description = "브라우저에서 바로 열리게 inline으로 보냄. 다른 청구의 서류 id면 404 DOCUMENT_NOT_FOUND")
    @GetMapping("/{documentId}")
    public ResponseEntity<byte[]> pdf(@PathVariable long claimId, @PathVariable long documentId) {
        ClaimDocumentService.PdfFile file = documents.pdf(claimId, documentId);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF) // 저장된 값이 아니라 PDF로 고정 (업로드 때 PDF만 받음)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(file.fileName(), StandardCharsets.UTF_8) // 한글 이름은 filename*=UTF-8''… (RFC 5987), 따옴표·줄바꿈 주입 방지
                        .build().toString())
                .header("X-Content-Type-Options", "nosniff") // 브라우저가 내용을 보고 HTML로 바꿔 실행하지 않게
                .cacheControl(CacheControl.noStore())        // 진단서·신분증이 브라우저·프록시 캐시에 남지 않게
                .contentLength(file.content().length)
                .body(file.content());
    }

    @Operation(summary = "서류 확인 체크",
            description = "verified=true 확인함 / false 취소. 확인한 직원·시각은 서버가 기록. "
                    + "승인·거절된 청구는 409 INVALID_CLAIM_STATUS")
    @PatchMapping("/{documentId}")
    public DocumentResponse verify(@AuthenticationPrincipal LoginUser staff, @PathVariable long claimId,
                                   @PathVariable long documentId, @Valid @RequestBody VerifyDocumentRequest req) {
        ClaimDocument doc = documents.changeVerification(claimId, documentId, req.verified(), staff.id());
        return DocumentResponse.from(doc);
    }
}
