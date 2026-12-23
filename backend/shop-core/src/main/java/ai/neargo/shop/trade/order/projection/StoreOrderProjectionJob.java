package ai.neargo.shop.trade.order.projection;

import ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.job.JobSupport;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 门店订单投影列的兜底刷新（订单改造 D2）：每分钟把门店订单或其合并支付单在上一轮之后改过的行重算一次，
 * 补上没调 {@link StoreOrderProjection} 的写入点。往前多看一分钟（两轮之间的写入、实例间的时钟差）；
 * 进程刚起时看前 10 分钟。值没变的行不会被改写，所以不会自己触发下一轮。K2 落帐服务接手后去掉。
 *
 * <p>同一轮再往后扫一段还记着未付的点菜单（{@link DineBatchPayStates#sweep}），扫到哪里记在内存里，进程重启从头来。
 * {@value #RECENT_DAYS} 天前下的旧单默认只统计，看过数再开 {@code shop.job.store-order-projection.fix-old-dine-batches} 真改。
 */
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
@Component
public class StoreOrderProjectionJob implements JobHandler {

    private static final int RECENT_DAYS = 7;

    private final StoreOrderProjectionMapper mapper;
    private final JobSupport jobs;
    private final DineBatchPayStates dineBatches;
    private final boolean fixOldDineBatches;
    private volatile LocalDateTime lastStart;
    private long scannedTo;
    /** 从头扫到现在，旧单会改成已付、已取消的各几张 */
    private int oldPaid;
    private int oldCancelled;

    public StoreOrderProjectionJob(StoreOrderProjectionMapper mapper, JobSupport jobs, DineBatchPayStates dineBatches,
            @Value("${shop.job.store-order-projection.fix-old-dine-batches:false}") boolean fixOldDineBatches) {
        this.mapper = mapper;
        this.jobs = jobs;
        this.dineBatches = dineBatches;
        this.fixOldDineBatches = fixOldDineBatches;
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
                        + "不跑的话漏调刷新的写入点会让订单页的付款状态停在旧值。先吃后付的点菜单漏标已付、整桌作废的也在这里补",
                "shop-core", "30 * * * * *", true, 50, 120, true, false);
    }

    @Override
    public synchronized JobResult run(JobInvocation invocation) {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime since = lastStart == null ? start.minusMinutes(10) : lastStart.minusMinutes(1);
        int n = DataScopeContext.executeWithoutScope(() -> mapper.refreshChangedSince(since));
        lastStart = start;
        var done = new ArrayList<String>();
        if (n > 0) done.add(n + " 张门店订单的投影列已对上");
        return dineBatches.available() ? sweepDineBatches(start, done) : result(done);
    }

    private JobResult sweepDineBatches(LocalDateTime start, List<String> done) {
        var part = dineBatches.sweep(scannedTo, start.minusDays(RECENT_DAYS), fixOldDineBatches);
        scannedTo = part.next;
        oldPaid += part.oldPaid;
        oldCancelled += part.oldCancelled;
        if (part.paid + part.cancelled > 0) done.add("点菜单补标已付 " + part.paid + " 张、已取消 " + part.cancelled + " 张");
        if (scannedTo == 0) {
            if (oldPaid + oldCancelled > 0) done.add("另有 " + RECENT_DAYS + " 天前的旧点菜单该标已付 " + oldPaid + " 张、已取消 "
                    + oldCancelled + " 张，只统计没有改");
            oldPaid = 0;
            oldCancelled = 0;
        }
        if (part.failedStores == 0) return result(done);
        done.add(part.failedStores + " 家门店的点菜单问不到餐饮");
        return JobResult.failed(String.join("；", done), "餐饮服务不通或回错；恢复后会自己补上");
    }

    private static JobResult result(List<String> done) {
        return JobResult.ok(done.isEmpty() ? null : String.join("；", done));
    }
}
