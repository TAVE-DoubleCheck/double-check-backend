package kr.tave.minicore.product.clause;

/**
 * 약관 조항 1개.
 *
 * @param eventCode    결과 이름표. 청구 API의 eventCodes 값과 같다
 * @param clauseId     조항 식별자 (예: ART28_1)
 * @param reference    읽는 말로 된 조항 번호 (예: 제28조 제1항). 별표는 제목
 * @param plainSummary 팀이 쓴 쉬운 설명. 화면에는 이것을 먼저 보여 준다
 * @param originalText 약관 원문 ("원문 보기"용)
 * @param sourcePage   약관 PDF 쪽
 */
public record PolicyClauseResponse(String eventCode, String clauseId, String reference, String title,
                                   String plainSummary, String originalText, int sourcePage) {
}
