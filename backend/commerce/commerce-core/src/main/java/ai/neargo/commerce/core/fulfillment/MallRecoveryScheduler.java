package ai.neargo.commerce.core.fulfillment;

import ai.neargo.commerce.api.fulfillment.MallRecoveryFacade;

import java.util.Objects;

/**
 * One tick of the rotating mall recovery scan (TW P0 S1d): resumes from the persisted
 * {@code afterOrderId}, runs bounded {@link MallRecoveryFacade.Batch}es, and wraps the cursor back
 * to 0 at the end of the scan. It is the scheduled caller the facade was written for: a zero-value
 * plan order whose in-request refresh failed is completed here.
 *
 * <p>Must run outside any transaction (the facade enforces it) and under the host's distributed
 * lock: the cursor is a single shared position, not a per-instance one.
 */
public final class MallRecoveryScheduler {
    /** Persisted scan position. */
    public interface Cursor {
        long load();

        void save(long afterOrderId);
    }

    public record Tick(int batches, int visited, int failed, boolean wrapped, long afterOrderId) {}

    public static final int MAX_LIMIT = 500;

    private final MallRecoveryFacade recovery;
    private final Cursor cursor;
    private final int limit;
    private final int maxBatches;

    /**
     * @param limit      orders per batch, 1–500
     * @param maxBatches batches per tick at most; a tick never runs unbounded
     */
    public MallRecoveryScheduler(MallRecoveryFacade recovery, Cursor cursor, int limit, int maxBatches) {
        if (limit < 1 || limit > MAX_LIMIT || maxBatches < 1)
            throw new IllegalArgumentException("invalid recovery schedule");
        this.recovery = Objects.requireNonNull(recovery);
        this.cursor = Objects.requireNonNull(cursor);
        this.limit = limit;
        this.maxBatches = maxBatches;
    }

    public Tick tick() {
        long after = Math.max(0, cursor.load());
        int batches = 0, visited = 0, failed = 0;
        boolean wrapped = false;
        while (batches < maxBatches) {
            var result = recovery.recover(new MallRecoveryFacade.Batch(after, limit));
            batches++;
            visited += result.visited();
            failed += result.failed();
            // An exhausted scan restarts from the beginning next time; a partial batch never
            // moves the cursor backwards.
            wrapped = result.endOfScan();
            after = wrapped ? 0 : Math.max(after, result.nextOrderId());
            cursor.save(after);
            if (wrapped) break;
        }
        return new Tick(batches, visited, failed, wrapped, after);
    }
}
