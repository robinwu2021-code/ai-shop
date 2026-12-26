package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.ScheduledDiningDispatchService;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.function.Supplier;

/** Short committed leases surround owner calls; ticket and print identities survive every retry. */
public class ScheduledDiningDispatchServiceImpl implements ScheduledDiningDispatchService {
    private final FoodBusinessOperationsMapper mapper;
    private final FoodIndustryOperationsMapper industry;
    private final TransactionTemplate tx;
    private final KitchenTaskService kitchen;
    /** 没开打印时给空：照样下厨，不登记厨房票。 */
    private final Supplier<FoodPrintService> prints;
    private final Clock clock;

    public ScheduledDiningDispatchServiceImpl(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            PlatformTransactionManager manager,
            KitchenTaskService kitchen,
            Supplier<FoodPrintService> prints,
            Clock clock) {
        this.mapper = mapper;
        this.industry = industry;
        // 定时出品单的认领与完结都在行业库；manager 是行业句柄的事务管理器。
        tx = new TransactionTemplate(manager);
        this.kitchen = kitchen;
        this.prints = prints;
        this.clock = clock;
    }

    @Override
    public Report runDue(int limit) {
        if (limit < 1 || limit > 200) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Dispatch owner calls cannot hold a FOOD transaction");
        // 毫秒精度：认领与完结按 next_attempt_at 做比较交换，库里是 DATETIME(3)。
        var now = UtcTime.nowTruncatedToMillis(clock);
        // 补建：时段占用已在行业库绑定批次，但提交后登记定时出品那一步没成功（按下达防重键可重复）。
        for (var bound : industry.boundScheduledBatches(now.minusDays(1), now, limit))
            industry.createScheduledDispatch(
                    bound.text("entity_no"),
                    bound.text("store_no"),
                    bound.text("batch_no"),
                    LocalDateTime.ofInstant(bound.instant("dispatch_at"), ZoneOffset.UTC),
                    "SYSTEM");
        var candidates = industry.dueScheduledDispatch(now, limit);
        var lease = now.plusMinutes(2);
        var round = RecoveryBatch.runClaimed(candidates, limit, row -> {
            var seen = LocalDateTime.ofInstant(row.instant("next_attempt_at"), ZoneOffset.UTC);
            return Boolean.TRUE.equals(tx.execute(t -> industry.claimScheduledDispatch(
                    row.text("entity_no"), row.text("ticket_no"), seen, lease) == 1)) ? row : null;
        }, row -> {
            String e = row.text("entity_no"),
                    store = row.text("store_no"),
                    batch = row.text("batch_no"),
                    ticketNo = row.text("ticket_no");
            var original = mapper.capacityOriginalBatch(e, store, batch);
            if (original.size() != 1)
                throw new IllegalStateException("Missing original scheduled batch");
            if ("CANCELLED".equals(original.getFirst().get("status"))) {
                tx.execute(t -> industry.cancelScheduledDispatch(e, ticketNo, lease));
                return Outcome.DONE;
            }
            kitchen.accepted(e, store, batch, "SCHEDULED_DISPATCH:" + batch);
            // 受理时没到点没登记厨房票，建好任务在这里补；没登记成就留到下一轮，两步都可重复，票只有一份
            var print = prints.get();
            if (print != null && !print.freezeKitchen(e, store, batch))
                throw new IllegalStateException("Kitchen ticket not ready for printing");
            tx.execute(t -> industry.completeScheduledDispatch(e, ticketNo, lease));
            return Outcome.DONE;
        }, (row, failure) -> {
            String error = failure.getClass().getSimpleName();
            tx.execute(t -> industry.retryScheduledDispatch(
                    row.text("entity_no"), row.text("ticket_no"), lease, error, now.plusMinutes(2)));
        });
        return new Report(round.examined(), round.done(), round.failed());
    }
}
