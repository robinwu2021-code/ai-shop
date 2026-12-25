package ai.neargo.shop.job;

import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * 恢复任务的一批：逐条推进、一条失败其余照做、分类计数。
 *
 * <p>挑哪些、每批多少条、一条怎么推进、失败后怎么记，都由调用方给；这里不开事务、不打日志、不认业务。
 * 只接 {@link RuntimeException}；{@link Error} 与 {@code onFailure} 自己抛出的异常直接抛给调用方，本批就此中断。
 */
public final class RecoveryBatch {

    /** 一条的结果。{@code SKIPPED} 不进任何计数。 */
    public enum Outcome {
        DONE, PENDING, FAILED, SKIPPED;

        /** 推进了算完成，没推进算待办。 */
        public static Outcome of(boolean done) {
            return done ? DONE : PENDING;
        }
    }

    /** 一批的计数；抛异常的与返回 {@code FAILED} 的都算失败。 */
    public record Tally(int done, int pending, int failed) {

        public int examined() {
            return done + pending + failed;
        }

        private Tally plus(Outcome outcome) {
            return switch (outcome) {
                case DONE -> new Tally(done + 1, pending, failed);
                case PENDING -> new Tally(done, pending + 1, failed);
                case FAILED -> new Tally(done, pending, failed + 1);
                case SKIPPED -> this;
            };
        }
    }

    private RecoveryBatch() {}

    /** 按给定顺序逐条推进，全部走完。 */
    public static <T> Tally run(Iterable<T> rows, Function<? super T, Outcome> step,
            BiConsumer<? super T, RuntimeException> onFailure) {
        return runClaimed(rows, Integer.MAX_VALUE, row -> row, step, onFailure);
    }

    /**
     * 先认领再推进，认领到 {@code limit} 条就停。
     *
     * @param claim 认领一条，返回推进要用的凭据；没抢到返回 {@code null}，跳过且不占名额。
     *              认领自己抛出的异常不算单条失败，直接中断本批
     */
    public static <T, C> Tally runClaimed(Iterable<T> rows, int limit, Function<? super T, ? extends C> claim,
            Function<? super C, Outcome> step, BiConsumer<? super C, RuntimeException> onFailure) {
        var tally = new Tally(0, 0, 0);
        int claimed = 0;
        for (T row : rows) {
            if (claimed == limit) break;
            C work = claim.apply(row);
            if (work == null) continue;
            claimed++;
            Outcome outcome;
            try {
                outcome = step.apply(work);
            } catch (RuntimeException failure) {
                onFailure.accept(work, failure);
                outcome = Outcome.FAILED;
            }
            tally = tally.plus(outcome);
        }
        return tally;
    }
}
