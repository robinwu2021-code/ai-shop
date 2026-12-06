package ai.neargo.commerce.core.fulfillment;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.fulfillment.MallRecoveryFacade;

import org.junit.jupiter.api.Test;

import java.util.*;

/** TW P0 S1d: persisted cursor, bounded batches, wrap to 0 at the end of the scan. */
class MallRecoverySchedulerTest {
    static final class Cursor implements MallRecoveryScheduler.Cursor {
        long value;
        final List<Long> saved = new ArrayList<>();

        Cursor(long value) { this.value = value; }

        public long load() { return value; }

        public void save(long afterOrderId) { value = afterOrderId; saved.add(afterOrderId); }
    }

    /** Orders with ids 1..total; a batch returns the ids after the cursor, up to the limit. */
    static MallRecoveryFacade scan(int total, List<MallRecoveryFacade.Batch> seen, int failEach) {
        return batch -> {
            seen.add(batch);
            long from = batch.afterOrderId() + 1;
            long to = Math.min(total, batch.afterOrderId() + batch.limit());
            int visited = (int) Math.max(0, to - from + 1);
            return new MallRecoveryFacade.Result(
                    visited == 0 ? 0 : to, visited, visited == 0 ? 0 : failEach, visited < batch.limit());
        };
    }

    @Test
    void resumesFromThePersistedCursorAndStopsAtTheBatchCap() {
        var seen = new ArrayList<MallRecoveryFacade.Batch>();
        var cursor = new Cursor(100);
        var tick = new MallRecoveryScheduler(scan(10_000, seen, 1), cursor, 500, 3).tick();
        assertEquals(List.of(new MallRecoveryFacade.Batch(100, 500), new MallRecoveryFacade.Batch(600, 500),
                new MallRecoveryFacade.Batch(1100, 500)), seen);
        assertEquals(List.of(600L, 1100L, 1600L), cursor.saved);
        assertEquals(new MallRecoveryScheduler.Tick(3, 1500, 3, false, 1600), tick);
    }

    @Test
    void wrapsToTheBeginningWhenTheScanIsExhausted() {
        var seen = new ArrayList<MallRecoveryFacade.Batch>();
        var cursor = new Cursor(1_000);
        var tick = new MallRecoveryScheduler(scan(1_200, seen, 0), cursor, 500, 5).tick();
        assertEquals(1, seen.size());
        assertTrue(tick.wrapped());
        assertEquals(200, tick.visited());
        assertEquals(0L, cursor.value);
        // the next tick starts over
        new MallRecoveryScheduler(scan(1_200, seen, 0), cursor, 500, 1).tick();
        assertEquals(new MallRecoveryFacade.Batch(0, 500), seen.get(1));
    }

    @Test
    void rejectsUnboundedSchedules() {
        var facade = scan(1, new ArrayList<>(), 0);
        var cursor = new Cursor(0);
        assertThrows(IllegalArgumentException.class, () -> new MallRecoveryScheduler(facade, cursor, 501, 1));
        assertThrows(IllegalArgumentException.class, () -> new MallRecoveryScheduler(facade, cursor, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new MallRecoveryScheduler(facade, cursor, 10, 0));
    }
}
