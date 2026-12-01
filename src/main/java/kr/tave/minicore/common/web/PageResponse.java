package kr.tave.minicore.common.web;

import java.util.List;

/** 공통 목록 응답: { items, page, size, total }. page는 0부터 시작한다. */
public record PageResponse<T>(List<T> items, int page, int size, long total) {
    public PageResponse {
        items = List.copyOf(items);
    }
}
