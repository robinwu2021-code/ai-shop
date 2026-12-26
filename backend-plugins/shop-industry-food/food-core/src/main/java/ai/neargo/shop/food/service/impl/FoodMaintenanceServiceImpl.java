package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.service.support.BatchStock;
import ai.neargo.shop.food.service.support.ReservationPreorderDispatch;
import ai.neargo.shop.food.service.KitchenReturnService;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.FoodMaintenanceService;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.service.ScheduledDiningDispatchService;
import ai.neargo.shop.food.service.support.PrepayTableOccupancy;
import java.util.function.Supplier;
import ai.neargo.shop.food.service.support.PrepayTableTransfer;

/**
 * 原 FOOD 宿主上的后台补偿分派：只把平台任务转给已有的领域服务，自己不读写任何表。
 *
 * <p>依赖以 {@link Supplier} 取得：某个领域服务在当前装配里不存在时，只有对应任务报不可用，
 * 不影响其余三个任务，也不让整个宿主起不来。
 */
public class FoodMaintenanceServiceImpl implements FoodMaintenanceService {
    private final Supplier<ScheduledDiningDispatchService> dispatch;
    private final Supplier<QueueNotificationServiceImpl> notices;
    private final Supplier<ProductionConsumptionService> production;
    private final Supplier<BusinessReturnApprovalService> amendments;

    public FoodMaintenanceServiceImpl(Supplier<ScheduledDiningDispatchService> dispatch,
            Supplier<QueueNotificationServiceImpl> notices,
            Supplier<ProductionConsumptionService> production,
            Supplier<BusinessReturnApprovalService> amendments) {
        this.dispatch = dispatch;
        this.notices = notices;
        this.production = production;
        this.amendments = amendments;
    }

    private Supplier<ai.neargo.shop.food.service.ServiceSlotService> slots=()->null;
    public FoodMaintenanceServiceImpl withSlots(Supplier<ai.neargo.shop.food.service.ServiceSlotService> source){slots=source;return this;}
    private Supplier<ai.neargo.shop.food.service.CheckService> tables=()->null;
    public FoodMaintenanceServiceImpl withTables(Supplier<ai.neargo.shop.food.service.CheckService> source){tables=source;return this;}
    private Supplier<ai.neargo.shop.food.service.ReservationService> reservations=()->null;
    public FoodMaintenanceServiceImpl withReservations(Supplier<ai.neargo.shop.food.service.ReservationService> source){reservations=source;return this;}
    private Supplier<ai.neargo.shop.food.service.QueueService> queues=()->null;
    public FoodMaintenanceServiceImpl withQueues(Supplier<ai.neargo.shop.food.service.QueueService> source){queues=source;return this;}
    private Supplier<KitchenReturnService> kitchenReturns = () -> null;
    public FoodMaintenanceServiceImpl withKitchenReturns(Supplier<KitchenReturnService> source) {
        kitchenReturns = source;
        return this;
    }
    private Supplier<PrepayTableOccupancy> prepayTables=()->null;
    public FoodMaintenanceServiceImpl withPrepayTables(Supplier<PrepayTableOccupancy> source){prepayTables=source;return this;}
    private Supplier<PrepayTableTransfer> prepayTransfers = () -> null;
    public FoodMaintenanceServiceImpl withPrepayTransfers(Supplier<PrepayTableTransfer> source) {
        prepayTransfers = source;
        return this;
    }
    private Supplier<BatchStock> stock = () -> null;
    public FoodMaintenanceServiceImpl withBatchStock(Supplier<BatchStock> source) {
        stock = source;
        return this;
    }
    private Supplier<ReservationPreorderDispatch> preorders = () -> null;
    public FoodMaintenanceServiceImpl withPreorders(Supplier<ReservationPreorderDispatch> source) {
        preorders = source;
        return this;
    }
    /** 开台到建账单之间正常只有几秒；超过这个时长仍没有账单的占台按补偿结束。 */
    static final java.time.Duration OPENING_GRACE = java.time.Duration.ofMinutes(5);
    /** 先付换桌几步之间正常不到一秒；做完之前两张桌都动不了，早点接着做。 */
    static final java.time.Duration TRANSFER_GRACE = java.time.Duration.ofMinutes(1);
    /** 停在结帐中多久算中断：正常发起结帐几秒内就会落下结帐单。 */
    static final java.time.Duration SETTLING_GRACE = java.time.Duration.ofMinutes(10);
    /** 厨房处理退菜正常一两秒内定案；超过这个时长仍没定案按中断收尾。 */
    static final java.time.Duration KITCHEN_RETURN_GRACE = java.time.Duration.ofMinutes(2);
    @Override
    public Report run(Task task, int limit) {
        if (task == null || limit < 1 || limit > 200) throw BizException.of(ErrorCode.BAD_REQUEST);
        return switch (task) {
            case SCHEDULED_DISPATCH -> {
                // 先补做接单后没绑上的时段容量（会补建定时出品单），再推进到点的定时出品。
                // 再按来源收尾久未变动的预占（来源已结束的释放、延长已提交的确认），
                // 再释放批次已取消、还没到下达时刻的已消耗容量（取消提交后的释放没跑到的）。
                int bound = slots.get() instanceof ServiceSlotServiceImpl local
                        ? local.recoverBindings(limit) + local.recoverReservations(OPENING_GRACE, limit)
                                + local.recoverCancelledConsumptions(OPENING_GRACE, limit) : 0;
                var report = require(dispatch, task).runDue(limit);
                // 预约的客人到店开台后，把预点的菜送厨房；预点菜没打开时没有这一步
                var sent = preorders.get() == null ? new Report(0, 0) : preorders.get().runDue(limit);
                yield new Report(bound + report.completed() + sent.processed(), report.pending() + sent.pending());
            }
            case QUEUE_NOTICE -> new Report(require(notices, task).runDue(limit), 0);
            case PRODUCTION_RECOVERY -> {
                var consumed = require(production, task).recover(limit);
                yield new Report(consumed.processed(), consumed.pending());
            }
            case RETURN_AMENDMENT_RECOVERY -> {
                // 厨房处理断在一半的先收尾（补定案或撤认领），审批才知道能不能往下退钱。
                int kitchen = kitchenReturns.get() instanceof KitchenReturnServiceImpl local
                        ? local.recover(KITCHEN_RETURN_GRACE, limit) : 0;
                var report = require(amendments, task).recover(limit);
                yield new Report(kitchen + report.processed(), report.pending());
            }
            case BATCH_STOCK_RECOVERY -> {
                var report = require(stock, task).recover(limit);
                yield new Report(report.completed(), report.pending());
            }
            case TABLE_RECOVERY -> {
                // 开台补偿只在原 FOOD 宿主上执行（本地 CheckServiceImpl 同时持有两个域的写入）。
                if (!(require(tables, task) instanceof CheckServiceImpl local))
                    throw new IllegalStateException("FOOD owner for " + task + " is not local");
                // 订位到店后没挂上帐单的，按同一宽限期挂回或退回（订位服务不在时跳过）。
                // 取消、未到行业已提交而交易侧没做完的，补做预点单清理、到店单取消与审计。
                int arrivals = reservations.get() instanceof ReservationServiceImpl booked
                        ? booked.recoverArrivals(OPENING_GRACE, limit) + booked.recoverTransitions(OPENING_GRACE, limit) : 0;
                // 排队入座中卡住的续开台或退回已叫号；要在开台补偿之前，免得它的占台先被当成孤儿结束。
                int seatings = queues.get() instanceof QueueServiceImpl queued
                        ? queued.recoverSeatings(OPENING_GRACE, limit) : 0;
                // 换台、并台、部分清台的交易步没落地的先补上或记失败，再按账单状态收尾占台。
                int moves = local.recoverTableOperations(OPENING_GRACE, limit);
                // 停在结帐中、又没有进行中结帐单的预点单退回开着（发起结帐后中断）。
                int settling = local.recoverSettling(SETTLING_GRACE, limit);
                // 先付桌用餐时长到了的结束占用转待清，漏写的占用补上。
                // 先付换桌没做完的先接着做，再按批次收放占用
                if (prepayTransfers.get() != null) moves += prepayTransfers.get().recover(TRANSFER_GRACE, limit);
                var prepaid = prepayTables.get();
                int dining = prepaid == null ? 0 : prepaid.recover(limit);
                yield new Report(dining + local.recoverOpenings(OPENING_GRACE, limit) + moves + local.recoverClosings(limit)
                        + local.recoverUnseated(limit) + arrivals + seatings + settling, 0);
            }
        };
    }

    private static <T> T require(Supplier<T> owner, Task task) {
        T service = owner.get();
        if (service == null) throw new IllegalStateException("FOOD owner for " + task + " is not assembled");
        return service;
    }
}
