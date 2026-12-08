package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.ScheduledDiningDispatchService;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** Short committed leases surround owner calls; ticket and print identities survive every retry. */
public class ScheduledDiningDispatchServiceImpl implements ScheduledDiningDispatchService {
    private final FoodBusinessOperationsMapper mapper;
    private final FoodIndustryOperationsMapper industry;
    private final TransactionTemplate tx;
    private final KitchenTaskService kitchen;
    private final Clock clock;

    public ScheduledDiningDispatchServiceImpl(
            FoodBusinessOperationsMapper mapper,
            FoodIndustryOperationsMapper industry,
            PlatformTransactionManager manager,
            KitchenTaskService kitchen,
            Clock clock) {
        this.mapper = mapper;
        this.industry = industry;
        // 定时出品单的认领与完结都在行业库；manager 是行业句柄的事务管理器。
        tx = new TransactionTemplate(manager);
        this.kitchen = kitchen;
        this.clock = clock;
    }

    @Override
    public Report runDue(int limit) {
        if (limit < 1 || limit > 200) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Dispatch owner calls cannot hold a FOOD transaction");
        // 毫秒精度：认领与完结按 next_attempt_at 做比较交换，库里是 DATETIME(3)。
        var now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
        // 补建：时段占用已在行业库绑定批次，但提交后登记定时出品那一步没成功（按下达防重键可重复）。
        for (var bound : industry.boundScheduledBatches(now.minusDays(1), now, limit))
            industry.createScheduledDispatch(
                    bound.text("entity_no"),
                    bound.text("store_no"),
                    bound.text("batch_no"),
                    LocalDateTime.ofInstant(bound.instant("dispatch_at"), ZoneOffset.UTC),
                    "SYSTEM");
        var candidates = industry.dueScheduledDispatch(now, limit);
        int claimed = 0, completed = 0, pending = 0;
        var lease = now.plusMinutes(2);
        for (var row : candidates) {
            String e = row.text("entity_no"),
                    store = row.text("store_no"),
                    batch = row.text("batch_no"),
                    ticketNo = row.text("ticket_no");
            var seen = LocalDateTime.ofInstant(row.instant("next_attempt_at"), ZoneOffset.UTC);
            if (!Boolean.TRUE.equals(
                    tx.execute(t -> industry.claimScheduledDispatch(e, ticketNo, seen, lease) == 1))) continue;
            claimed++;
            try {
                var original = mapper.capacityOriginalBatch(e, store, batch);
                if (original.size() != 1)
                    throw new IllegalStateException("Missing original scheduled batch");
                if ("CANCELLED".equals(original.getFirst().get("status"))) {
                    tx.execute(t -> industry.cancelScheduledDispatch(e, ticketNo, lease));
                    completed++;
                    continue;
                }
                // 到点下达后厨；出单待餐饮接入打印中心（D4 E1 删了旧打印入口）
                kitchen.accepted(e, store, batch, "SCHEDULED_DISPATCH:" + batch);
                tx.execute(t -> industry.completeScheduledDispatch(e, ticketNo, lease));
                completed++;
            } catch (RuntimeException failure) {
                String error = failure.getClass().getSimpleName();
                tx.execute(
                        t -> industry.retryScheduledDispatch(e, ticketNo, lease, error, now.plusMinutes(2)));
                pending++;
            }
        }
        return new Report(claimed, completed, pending);
    }
}
