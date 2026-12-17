package ai.neargo.shop.commercebridge;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.mall.MallException;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

class PlatstoreGuardTest {
    private final AtomicLong now = new AtomicLong(Long.MAX_VALUE - 5);
    private final AtomicInteger sent = new AtomicInteger();
    private final PlatstoreGuard guard = new PlatstoreGuard(now::get);

    private String down() throws Exception {
        return guard.call(() -> {
            sent.incrementAndGet();
            throw new IOException("refused");
        });
    }

    private String up() throws Exception {
        return guard.call(() -> {
            sent.incrementAndGet();
            return "ok";
        });
    }

    @Test
    void aDeadMallIsNotWaitedForAndIsTriedAgainLater() throws Exception {
        for (int i = 0; i < PlatstoreGuard.FAILURES; i++) assertThrows(IOException.class, this::down);
        var refused = assertThrows(MallException.class, this::up);
        assertTrue(PlatstoreCalls.unavailable(refused));
        assertEquals(PlatstoreGuard.FAILURES, sent.get(), "nothing was sent while paused");

        now.addAndGet(PlatstoreGuard.PAUSE_NANOS);
        assertThrows(IOException.class, this::down, "one trial");
        assertThrows(MallException.class, this::up, "a failed trial pauses again");

        now.addAndGet(PlatstoreGuard.PAUSE_NANOS);
        assertEquals("ok", up());
        assertEquals("ok", up());
    }

    @Test
    void anAnswerInBetweenStartsTheCountAgain() throws Exception {
        for (int i = 0; i < PlatstoreGuard.FAILURES * 2; i++) {
            assertThrows(IOException.class, this::down);
            assertEquals("ok", up());
        }
    }

    @Test
    void aHangingMallHoldsOnlyAFewThreads() throws Exception {
        var release = new CountDownLatch(1);
        var entered = new CountDownLatch(PlatstoreGuard.CONCURRENT);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < PlatstoreGuard.CONCURRENT; i++)
                pool.submit(() -> guard.call(() -> {
                    entered.countDown();
                    release.await();
                    return "late";
                }));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertThrows(MallException.class, this::up);
            release.countDown();
        }
        assertEquals("ok", up());
    }
}
