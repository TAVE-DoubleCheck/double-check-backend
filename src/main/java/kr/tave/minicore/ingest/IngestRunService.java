package kr.tave.minicore.ingest;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import kr.tave.minicore.common.web.PageResponse;
import kr.tave.minicore.ingest.api.IngestRunResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * 적재 실행 관리: 한 번에 하나만, 누가 언제 돌렸는지 기록.
 *
 * 적재 1회는 공공 API를 수백 번 불러 몇 분이 걸린다. 요청을 붙잡고 있으면 브라우저·프록시가 먼저 끊으므로
 * 직원 실행은 기록만 만들고 바로 응답한 뒤 별도 스레드에서 돈다. 결과는 이력으로 확인한다.
 *
 * 단순화: 서버가 1대라고 가정한다. 여러 대면 기동 시 정리(failInterrupted)가 다른 서버의 실행을 끊긴 것으로 볼 수 있다.
 */
@Service
public class IngestRunService {

    private static final Logger log = LoggerFactory.getLogger(IngestRunService.class);
    private static final String STARTUP = "STARTUP";
    private static final String MANUAL = "MANUAL";

    private final IngestProperties props;
    private final IngestService ingest;
    private final IngestRunRepository runs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ingest");
        t.setDaemon(true);
        return t;
    });

    public IngestRunService(IngestProperties props, IngestService ingest, IngestRunRepository runs) {
        this.props = props;
        this.ingest = ingest;
        this.runs = runs;
    }

    /** 웹 요청을 받기 전에 정리한다 */
    @PostConstruct
    void cleanUpInterrupted() {
        int cleaned = runs.failInterrupted("적재 도중 서버가 꺼져 중단됨. 상품 데이터는 바뀌지 않았거나 전부 반영됨");
        if (cleaned > 0) {
            log.warn("중단된 적재 {}건을 실패로 정리", cleaned);
        }
    }

    /** 직원 실행. 기록을 만들고 바로 돌아온다 */
    public IngestRunResponse startManual(long staffId) {
        if (props.serviceKey() == null || props.serviceKey().isBlank()) {
            throw new ApiException(ErrorCode.INGEST_NOT_CONFIGURED,
                    "공공데이터 인증키가 서버에 설정되지 않아 적재할 수 없습니다.");
        }
        long runId;
        try {
            runId = runs.start(MANUAL, staffId);
        } catch (DuplicateKeyException e) {
            throw new ApiException(ErrorCode.INGEST_ALREADY_RUNNING, "이미 적재가 실행 중입니다. 끝난 뒤 다시 시도하세요.");
        }
        IngestRunResponse started = runs.find(runId);
        try {
            executor.execute(() -> {
                try {
                    execute(runId);
                } catch (RuntimeException e) {
                    log.error("직원 실행 적재 실패 (runId={}): {}", runId, ingest.maskKey(e.toString()));
                }
            });
        } catch (RejectedExecutionException e) {
            runs.finish(runId, false, "서버 종료 중이라 시작하지 못함");
            throw e;
        }
        return started;
    }

    /** 서버 기동 시 실행. 끝날 때까지 기다리고, 실패하면 예외를 그대로 올린다 (기존 동작) */
    void runAtStartup() {
        execute(runs.start(STARTUP, null));
    }

    public PageResponse<IngestRunResponse> history(int page, int size) {
        return new PageResponse<>(runs.findPage(page, size), page, size, runs.count());
    }

    private void execute(long runId) {
        try {
            ingest.run(runId);
            runs.finish(runId, true, runs.logMessage(runId));
        } catch (RuntimeException | Error e) {
            String message = runs.logMessage(runId);
            runs.finish(runId, false, message != null ? message : ingest.maskKey(e.getMessage()));
            throw e;
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
