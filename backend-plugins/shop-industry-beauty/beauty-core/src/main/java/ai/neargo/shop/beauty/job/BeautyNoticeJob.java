package ai.neargo.shop.beauty.job;

import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import java.util.function.IntSupplier;

/** 美业的定时通知任务（TDD-美业通知提醒与单据打印）：一个任务名对应一种扫描，由任务系统经 HTTP 调。 */
public final class BeautyNoticeJob implements JobHandler {
    /** 到店前一天提醒。 */
    public static final String APPOINTMENT_REMINDER = "beauty-appointment-reminder";
    /** 做超时、压到下一位。 */
    public static final String SERVICE_OVERDUE = "beauty-service-overdue";
    /** 收退款异常。 */
    public static final String TRADE_EXCEPTION = "beauty-trade-exception-notice";

    private final String name;
    private final IntSupplier scan;

    public BeautyNoticeJob(String name, IntSupplier scan) {
        this.name = name;
        this.scan = scan;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        try {
            int found = scan.getAsInt();
            var result = JobResult.ok("扫到 " + found + " 条");
            // 只有收退款异常要人处理完才会消失，其余两种过了点就不再扫到
            return TRADE_EXCEPTION.equals(name) ? result.withBacklog(found) : result;
        } catch (RuntimeException failure) {
            return JobResult.failed("扫描失败，下次再来", failure.getClass().getSimpleName());
        }
    }
}
