package kr.tave.minicore.claim.service;

// 새 파일 (#72): 청구 서류 조회·열람·확인 체크.
//   권한 규칙: 고객은 내 계약의 청구만(아니면 404, 존재를 숨김), 서류는 경로의 청구에 속한 것만(아니면 404).
// 변경 (#75): 업로드 추가 (API 3 고객, API 12 직원 대리). 같은 종류는 교체 + 확인함 해제.
//   파일 검사: 빈 파일·10MB 초과·앞 5바이트가 %PDF- 아님 → 400 DOCUMENT_INVALID.

import kr.tave.minicore.claim.domain.Claim;
import kr.tave.minicore.claim.domain.ClaimDocument;
import kr.tave.minicore.claim.domain.ClaimDocumentContent;
import kr.tave.minicore.claim.domain.ClaimStatus;
import kr.tave.minicore.claim.domain.DocumentType;
import kr.tave.minicore.claim.repository.ClaimDocumentContentRepository;
import kr.tave.minicore.claim.repository.ClaimDocumentRepository;
import kr.tave.minicore.claim.repository.ClaimRepository;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.contract.repository.ContractRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** 청구 서류 */
@Service
public class ClaimDocumentService {

    /** 서류를 올리거나 확인 체크를 바꿀 수 있는 청구 상태: 승인·거절로 결정되면 서류도 고정 */
    static final Set<ClaimStatus> DOCUMENT_EDITABLE = Set.of(ClaimStatus.RECEIVED, ClaimStatus.REVIEWING);

    private final ClaimRepository claims;
    private final ClaimDocumentRepository documents;
    private final ClaimDocumentContentRepository contents;
    private final ContractRepository contracts;
    private final Clock systemClock; // 확인 시각 = 실제 시각(*_at). 업무 날짜(ClockService)와 다름

    public ClaimDocumentService(ClaimRepository claims, ClaimDocumentRepository documents,
                                ClaimDocumentContentRepository contents, ContractRepository contracts) {
        this.claims = claims;
        this.documents = documents;
        this.contents = contents;
        this.contracts = contracts;
        this.systemClock = Clock.systemUTC();
    }

    /** PDF 파일 첫 5바이트 (PDF 표준 ISO 32000 헤더 "%PDF-") */
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    /** DB file_name VARCHAR(255) */
    private static final int FILE_NAME_MAX = 255;

    /** 업로드 결과. replaced = 같은 종류를 교체했으면 true (응답 200), 새로 만들었으면 false (201) */
    public record UploadResult(ClaimDocument document, boolean replaced) {
    }

    /** PDF 열람 결과 */
    public record PdfFile(String fileName, byte[] content) {
    }

    /** API 4: 내 청구의 서류 목록 (고객) */
    @Transactional(readOnly = true)
    public List<ClaimDocument> listMine(long userId, long claimId) {
        Claim claim = loadMine(userId, claimId);
        return documents.findByClaimIdOrderByDocTypeAsc(claim.getId());
    }

    /** API 3: 고객 서류 업로드. 내 청구만 (남의 청구 404) */
    @Transactional
    public UploadResult uploadMine(long userId, long claimId, DocumentType docType, MultipartFile file) {
        return upload(loadMine(userId, claimId), docType, file, userId);
    }

    /** API 12: 직원 대리 업로드 (사망 청구의 유족 서류 등). 업로드한 사람 = 직원 계정 */
    @Transactional
    public UploadResult uploadByStaff(long staffId, long claimId, DocumentType docType, MultipartFile file) {
        return upload(load(claimId), docType, file, staffId);
    }

    /** API 13: 서류 PDF 내용 (직원) */
    @Transactional(readOnly = true)
    public PdfFile pdf(long claimId, long documentId) {
        ClaimDocument doc = loadDocument(claimId, documentId);
        byte[] content = contents.findById(doc.getId())
                .orElseThrow(() -> new IllegalStateException("서류 내용 없음: " + doc.getId())) // 정보만 있고 내용이 없으면 서버 버그 → 500
                .getContent();
        return new PdfFile(doc.getFileName(), content);
    }

    /** API 14: 심사자 확인 체크·해제 (직원). 결정된 청구(승인·거절·지급·완료)는 409 */
    @Transactional
    public ClaimDocument changeVerification(long claimId, long documentId, boolean verified, long staffId) {
        Claim claim = load(claimId);
        requireEditable(claim, "서류 확인 체크");
        ClaimDocument doc = loadDocument(claimId, documentId);
        doc.changeVerification(verified, staffId, Instant.now(systemClock));
        return doc;
    }

    // ── 공통 ──

    /** 업로드 공통: 상태·종류·파일 검사 → 같은 종류가 있으면 교체, 없으면 새로 저장 */
    private UploadResult upload(Claim claim, DocumentType docType, MultipartFile file, long uploaderId) {
        requireEditable(claim, "서류 업로드");
        if (!docType.allowedFor(claim.getType())) {
            throw new ApiException(ErrorCode.DOCUMENT_INVALID,
                    claim.getType() + " 청구에는 " + docType + " 서류를 낼 수 없습니다.");
        }
        byte[] content = readPdf(file);
        String fileName = safeFileName(file.getOriginalFilename(), docType);
        Instant now = Instant.now(systemClock);

        var existing = documents.findByClaimIdAndDocType(claim.getId(), docType);
        if (existing.isPresent()) { // 같은 종류 재업로드 → 같은 행 교체 (uq_claim_document)
            ClaimDocument doc = existing.get();
            doc.replaceFile(fileName, content.length, uploaderId, now);
            contents.findById(doc.getId())
                    .orElseThrow(() -> new IllegalStateException("서류 내용 없음: " + doc.getId()))
                    .replace(content);
            return new UploadResult(doc, true);
        }
        ClaimDocument doc = ClaimDocument.create(claim.getId(), docType, fileName, content.length, uploaderId, now);
        try {
            documents.saveAndFlush(doc); // 여기서 INSERT → 동시에 같은 종류를 올린 요청이 있으면 UNIQUE 위반
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(ErrorCode.CONCURRENT_UPDATE, "같은 종류 서류가 동시에 올라왔습니다. 다시 시도해 주세요.");
        }
        contents.save(new ClaimDocumentContent(doc.getId(), content));
        return new UploadResult(doc, false);
    }

    /** 파일 검사: 비었거나 10MB 초과이거나 내용이 PDF가 아니면 400. 확장자·Content-Type은 바꿀 수 있어 믿지 않음 */
    static byte[] readPdf(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(ErrorCode.DOCUMENT_INVALID, "빈 파일은 올릴 수 없습니다.");
        }
        if (file.getSize() > ClaimDocument.MAX_SIZE_BYTES) { // multipart 한도(413)가 먼저 막지만 설정이 바뀌어도 지키도록
            throw new ApiException(ErrorCode.DOCUMENT_INVALID, "서류는 10MB 이하 PDF만 올릴 수 있습니다.");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException("업로드 파일 읽기 실패", e); // 서버 쪽 문제 → 500
        }
        boolean pdf = content.length >= PDF_MAGIC.length
                && Arrays.equals(content, 0, PDF_MAGIC.length, PDF_MAGIC, 0, PDF_MAGIC.length);
        if (!pdf) {
            throw new ApiException(ErrorCode.DOCUMENT_INVALID, "PDF 파일만 올릴 수 있습니다.");
        }
        return content;
    }

    /** 표시용 파일 이름: 경로 부분·제어 문자 제거, 255자 제한. 비면 "종류.pdf" */
    static String safeFileName(String original, DocumentType docType) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1); // ../../a.pdf → a.pdf
        name = name.replaceAll("\\p{Cntrl}", "").strip(); // 줄바꿈 등 제거
        if (name.isEmpty()) {
            name = docType.name().toLowerCase() + ".pdf";
        }
        return name.length() > FILE_NAME_MAX ? name.substring(0, FILE_NAME_MAX) : name;
    }

    /** 청구가 아직 결정 전(접수·심사 중)인지 확인 */
    static void requireEditable(Claim claim, String action) {
        if (!DOCUMENT_EDITABLE.contains(claim.getStatus())) {
            throw new ApiException(ErrorCode.INVALID_CLAIM_STATUS,
                    action + "은(는) 접수·심사 중인 청구만 가능합니다. 현재: " + claim.getStatus());
        }
    }

    /** 고객 본인 계약의 청구만. 남의 청구도 "없음"과 같은 404 */
    Claim loadMine(long userId, long claimId) {
        Claim claim = load(claimId);
        boolean mine = contracts.findById(claim.getContractId())
                .map(c -> Objects.equals(c.getUserId(), userId))
                .orElse(false);
        if (!mine) {
            throw new ApiException(ErrorCode.CLAIM_NOT_FOUND, "청구 없음: " + claimId);
        }
        return claim;
    }

    Claim load(long claimId) {
        return claims.findById(claimId)
                .orElseThrow(() -> new ApiException(ErrorCode.CLAIM_NOT_FOUND, "청구 없음: " + claimId));
    }

    /** 경로의 청구에 속한 서류만. 다른 청구의 서류 id면 404 */
    private ClaimDocument loadDocument(long claimId, long documentId) {
        load(claimId); // 청구가 없으면 CLAIM_NOT_FOUND
        return documents.findByIdAndClaimId(documentId, claimId)
                .orElseThrow(() -> new ApiException(ErrorCode.DOCUMENT_NOT_FOUND,
                        "서류 없음: 청구 " + claimId + " / 서류 " + documentId));
    }
}
