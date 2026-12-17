package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.mall.MallException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Keeps a slow or dead platstore from using up the request threads of this application. At most {@link #CONCURRENT}
 * calls wait for it at once, and after {@link #FAILURES} transport failures in a row calls fail at once for
 * {@link #PAUSE_NANOS}; then one call tries again. A call stopped here was never sent.
 */
final class PlatstoreGuard {
    interface Send<T> {
        T send() throws IOException, InterruptedException;
    }

    static final int CONCURRENT = 16;
    static final int FAILURES = 5;
    static final long PAUSE_NANOS = TimeUnit.SECONDS.toNanos(15);
    private static final Logger log = LoggerFactory.getLogger(PlatstoreGuard.class);

    private final Semaphore slots = new Semaphore(CONCURRENT);
    private final LongSupplier nanos;
    private int failures;
    private long retryAt;

    PlatstoreGuard(LongSupplier nanos) {
        this.nanos = nanos;
    }

    <T> T call(Send<T> work) throws IOException, InterruptedException {
        if (!slots.tryAcquire()) throw new MallException("CHECK_UNAVAILABLE");
        try {
            admit();
            T answer;
            try {
                answer = work.send();
            } catch (IOException failure) {
                failed(failure);
                throw failure;
            }
            answered();
            return answer;
        } finally {
            slots.release();
        }
    }

    private synchronized void admit() {
        if (failures < FAILURES) return;
        long now = nanos.getAsLong();
        if (now - retryAt < 0) throw new MallException("CHECK_UNAVAILABLE");
        // This call is the trial; the others keep failing at once until it is answered.
        retryAt = now + PAUSE_NANOS;
    }

    private synchronized void failed(IOException failure) {
        if (++failures < FAILURES) return;
        if (failures == FAILURES) log.warn("平台商城连续 {} 次连不上，暂停调用，稍后自动重试：{}", FAILURES, failure.toString());
        failures = Math.min(failures, FAILURES + 1);
        retryAt = nanos.getAsLong() + PAUSE_NANOS;
    }

    private synchronized void answered() {
        if (failures >= FAILURES) log.info("平台商城恢复");
        failures = 0;
    }
}
