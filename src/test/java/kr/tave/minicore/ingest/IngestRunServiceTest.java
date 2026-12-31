package kr.tave.minicore.ingest;

import kr.tave.minicore.common.error.ApiException;
import kr.tave.minicore.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class IngestRunServiceTest {

    @Test
    void 인증키가_없으면_실행_기록을_만들지_않고_409() {
        IngestProperties props = new IngestProperties(false, false, "", List.of("하나로"), 0, Map.of(),
                null, null, null, Map.of());
        IngestService ingest = mock(IngestService.class);
        IngestRunRepository runs = mock(IngestRunRepository.class);

        assertThatThrownBy(() -> new IngestRunService(props, ingest, runs).startManual(7L))
                .isInstanceOf(ApiException.class)
                .extracting("code").isEqualTo(ErrorCode.INGEST_NOT_CONFIGURED);
        verifyNoInteractions(runs, ingest);
    }
}
