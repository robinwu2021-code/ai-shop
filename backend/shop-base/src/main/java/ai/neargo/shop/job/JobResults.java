package ai.neargo.shop.job;

import ai.neargo.job.api.JobResult;
import java.util.function.Supplier;

/** 任务结果的共用转换。 */
public final class JobResults {

    private JobResults() {}

    /** 整轮抛异常时转成失败结果：给人看的话用 {@code failureDetail}，原因只留异常类名。 */
    public static JobResult guarded(String failureDetail, Supplier<JobResult> round) {
        try {
            return round.get();
        } catch (RuntimeException failure) {
            return JobResult.failed(failureDetail, failure.getClass().getSimpleName());
        }
    }
}
