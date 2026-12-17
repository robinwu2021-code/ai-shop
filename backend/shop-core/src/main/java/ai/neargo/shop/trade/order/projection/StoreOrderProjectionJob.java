package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.job.JobSupport;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 门店订单投影列的兜底刷新（订单改造 D2）：每分钟把门店订单或其合并支付单在上一轮之后改过的行重算一次，
 * 补上没调 {@link StoreOrderProjection} 的写入点。往前多看一分钟（两轮之间的写入、实例间的时钟差）；
 * 进程刚起时看前 10 分钟。值没变的行不会被改写，所以不会自己触发下一轮。K2 落帐服务接手后去掉。
 */
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
@Component
public class StoreOrderProjectionJob implements JobHandler {

    private final StoreOrderProjectionMapper mapper;
    private final JobSupport jobs;
    private volatile LocalDateTime lastStart;

    public StoreOrderProjectionJob(StoreOrderProjectionMapper mapper, JobSupport jobs) {
        this.mapper = mapper;
        this.jobs = jobs;
    }

    @Scheduled(cron = "${shop.job.store-order-projection.cron:30 * * * * *}")
    @SchedulerLock(name = "store-order-projection", lockAtLeastFor = "PT20S", lockAtMostFor = "PT2M")
    public void refresh() {
        jobs.run("store-order-projection", () -> run(null).detail());
    }

    @Override
    public String name() {
        return "store-order-projection";
    }

    @Bean
    public JobDeclaration storeOrderProjectionDeclaration() {
        return new JobDeclaration("store-order-projection", "门店订单付款状态兜底刷新",
                "把门店订单的付款状态、履约状态和从合并支付单抄来的列对上（订单改造 D2 的双写兜底）。"
                        + "不跑的话漏调刷新的写入点会让订单页的付款状态停在旧值",
                "shop-core", "30 * * * * *", true, 50, 120, true, false);
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime since = lastStart == null ? start.minusMinutes(10) : lastStart.minusMinutes(1);
        int n = DataScopeContext.executeWithoutScope(() -> mapper.refreshChangedSince(since));
        lastStart = start;
        return JobResult.ok(n == 0 ? null : n + " 张门店订单的投影列已对上");
    }
}
