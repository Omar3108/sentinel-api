package com.sentinelapi.observability;

import com.sentinelapi.model.Snapshot;
import com.sentinelapi.model.Source;
import com.sentinelapi.service.SnapshotChangeProcessor;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class TestTraceCaptureProcessor implements SnapshotChangeProcessor {

    private final Tracer tracer;
    private final BlockingQueue<String> capturedTraceIds = new LinkedBlockingQueue<>();

    public TestTraceCaptureProcessor(Tracer tracer) {
        this.tracer = tracer;
    }

    @Override
    public void onContentChanged(Source source, Snapshot previousSnapshot, Snapshot currentSnapshot) {
        if (source.getUrl().contains("/trace")) {
            Span currentSpan = tracer.currentSpan();
            if (currentSpan != null) {
                capturedTraceIds.offer(currentSpan.context().traceId());
            }
        }
    }

    public void clear() {
        capturedTraceIds.clear();
    }

    public String pollTraceId(long timeout, TimeUnit unit) throws InterruptedException {
        return capturedTraceIds.poll(timeout, unit);
    }
}
