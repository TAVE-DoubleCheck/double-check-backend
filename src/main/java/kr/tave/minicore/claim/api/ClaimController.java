package kr.tave.minicore.claim.api;

// 새 파일 (#33): 고객 청구 API. 지금은 장해 청구 접수 1개 (내 청구 목록·서류는 다음 이슈).
// 변경 (#70): 내 청구 목록 GET 추가 (API 2).
// 변경 (#72): 내 청구 서류 목록 GET 추가 (API 4).
// 변경 (#75): 서류 업로드 POST 추가 (API 3, multipart). 새로 만들면 201, 같은 종류 교체면 200.
// 변경 (#40): 접수 응답에 eventCodes [CLAIM_SUBMITTED].

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kr.tave.minicore.auth.security.LoginUser;
import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.DocumentType;
import kr.tave.minicore.claim.query.ClaimQueryService;
import kr.tave.minicore.claim.query.ClaimViews;
import kr.tave.minicore.claim.service.ClaimDocumentService;
import kr.tave.minicore.claim.service.ClaimIntakeService;
import kr.tave.minicore.common.web.PageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.List;

@Tag(name = "청구", description = "보험금 청구 (고객)")
@RestController
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimIntakeService intake;
    private final ClaimQueryService query;
    private final ClaimDocumentService documents;

    public ClaimController(ClaimIntakeService intake, ClaimQueryService query, ClaimDocumentService documents) {
        this.intake = intake;
        this.query = query;
        this.documents = documents;
    }

    @Operation(summary = "청구 서류 업로드",
            description = "multipart: file(PDF, 10MB 이하) + docType. 내 청구이고 접수·심사 중일 때만. "
                    + "같은 종류를 다시 올리면 교체되고 확인함이 해제됩니다 (201 새로 / 200 교체). "
                    + "PDF 아님·빈 파일·청구 종류에 맞지 않는 서류는 400 DOCUMENT_INVALID, 10MB 초과는 413 DOCUMENT_INVALID")
    @PostMapping(path = "/{claimId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentResponse.Mine> upload(@AuthenticationPrincipal LoginUser me, @PathVariable long claimId,
                                                        @RequestParam DocumentType docType,
                                                        @RequestParam MultipartFile file) {
        ClaimDocumentService.UploadResult r = documents.uploadMine(me.id(), claimId, docType, file);
        return ResponseEntity.status(r.replaced() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(DocumentResponse.Mine.from(r.document()));
    }

    @Operation(summary = "내 청구 서류 목록", description = "내 계약의 청구만. 남의 청구·없는 청구는 404 CLAIM_NOT_FOUND")
    @GetMapping("/{claimId}/documents")
    public List<DocumentResponse.Mine> myDocuments(@AuthenticationPrincipal LoginUser me, @PathVariable long claimId) {
        return documents.listMine(me.id(), claimId).stream().map(DocumentResponse.Mine::from).toList();
    }

    @Operation(summary = "내 청구 목록",
            description = "내 계약에 걸린 청구만, 최신 접수 순. 거절이면 rejectReason(사유 코드)을 함께 줍니다")
    @GetMapping
    public PageResponse<ClaimViews.MyClaimItem> myClaims(@AuthenticationPrincipal LoginUser me,
                                                         @RequestParam(defaultValue = "0") @Min(0) int page,
                                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return query.myClaims(me.id(), page, size);
    }

    @Operation(summary = "장해 청구 접수 (고객)",
            description = "내 계약만. 사고일 당시 계약 상태로 보장 여부를 판단합니다. "
                    + "점검 실패 시 409 CLAIM_NOT_ACCEPTABLE, 실패 항목은 details.failedChecks")
    @PostMapping
    public ResponseEntity<ClaimResponse> receiveDisability(@AuthenticationPrincipal LoginUser me,
                                                           @Valid @RequestBody DisabilityClaimRequest req) {
        Claim claim = intake.receiveDisability(me, req.contractId(), req.accidentDate(), req.accidentDescription());
        return ResponseEntity.created(URI.create("/api/claims/" + claim.getId())).body(ClaimResponse.received(claim)); // #40: 접수 이름표 포함
    }
}
