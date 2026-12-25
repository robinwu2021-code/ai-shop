package ai.neargo.shop.job;

import static ai.neargo.shop.job.RecoveryBatch.Outcome.DONE;
import static ai.neargo.shop.job.RecoveryBatch.Outcome.FAILED;
import static ai.neargo.shop.job.RecoveryBatch.Outcome.PENDING;
import static ai.neargo.shop.job.RecoveryBatch.Outcome.SKIPPED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.job.api.JobResult;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.job.RecoveryBatch.Tally;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RecoveryBatchTest {

    private final List<String> stepped = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();

    private Outcome step(String row) {
        stepped.add(row);
        return switch (row.charAt(0)) {
            case 'd' -> DONE;
            case 'p' -> PENDING;
            case 'f' -> FAILED;
            case 's' -> SKIPPED;
            case 'E' -> throw new OutOfMemoryError(row);
            default -> throw new IllegalStateException(row);
        };
    }

    private void failed(String row, RuntimeException e) {
        failures.add(row + ":" + e.getMessage());
    }

    @Test
    void anEmptyBatchCountsNothing() {
        assertThat(RecoveryBatch.run(List.<String>of(), this::step, this::failed)).isEqualTo(new Tally(0, 0, 0));
        assertThat(stepped).isEmpty();
    }

    @Test
    void oneFailureDoesNotStopTheRest() {
        var tally = RecoveryBatch.run(List.of("d1", "x2", "p3", "s4", "f5", "d6"), this::step, this::failed);
        assertThat(stepped).containsExactly("d1", "x2", "p3", "s4", "f5", "d6");
        assertThat(tally).as("跳过的不计").isEqualTo(new Tally(2, 1, 2));
        assertThat(tally.examined()).isEqualTo(5);
        assertThat(failures).as("只有抛异常的才记失败").containsExactly("x2:x2");
    }

    @Test
    void theWholeBatchMayFail() {
        assertThat(RecoveryBatch.run(List.of("x1", "x2"), this::step, this::failed)).isEqualTo(new Tally(0, 0, 2));
        assertThat(failures).hasSize(2);
    }

    @Test
    void anErrorOrABrokenFailureHandlerStopsTheBatch() {
        assertThatThrownBy(() -> RecoveryBatch.run(List.of("d1", "E2", "d3"), this::step, this::failed))
                .isInstanceOf(OutOfMemoryError.class);
        assertThat(stepped).containsExactly("d1", "E2");

        stepped.clear();
        assertThatThrownBy(() -> RecoveryBatch.run(List.of("x1", "d2"), this::step, (row, e) -> {
            throw new IllegalArgumentException("记失败也没记上");
        })).hasMessage("记失败也没记上");
        assertThat(stepped).containsExactly("x1");
    }

    @Test
    void theLimitCountsClaimedRowsOnly() {
        var claims = new ArrayList<String>();
        var tally = RecoveryBatch.runClaimed(List.of("taken", "d1", "taken", "x2", "d3"), 2, row -> {
            claims.add(row);
            return row.equals("taken") ? null : row;
        }, this::step, this::failed);
        assertThat(tally).isEqualTo(new Tally(1, 0, 1));
        assertThat(claims).as("满了就不再认领").containsExactly("taken", "d1", "taken", "x2");
    }

    @Test
    void aFailedClaimStopsTheBatch() {
        assertThatThrownBy(() -> RecoveryBatch.<String, String>runClaimed(List.of("d1", "d2"), 10, row -> {
            if (row.equals("d2")) throw new IllegalStateException("库不可用");
            return row;
        }, this::step, this::failed)).hasMessage("库不可用");
        assertThat(stepped).containsExactly("d1");
        assertThat(failures).isEmpty();
    }

    @Test
    void aRoundThatThrowsBecomesAFailedResultWithTheExceptionNameOnly() {
        assertThat(JobResults.guarded("扫描失败", () -> JobResult.ok("好").withBacklog(3)))
                .isEqualTo(JobResult.ok("好").withBacklog(3));
        assertThat(JobResults.guarded("扫描失败", () -> { throw new IllegalStateException("带业务数据的话"); }))
                .isEqualTo(JobResult.failed("扫描失败", "IllegalStateException"));
    }
}
