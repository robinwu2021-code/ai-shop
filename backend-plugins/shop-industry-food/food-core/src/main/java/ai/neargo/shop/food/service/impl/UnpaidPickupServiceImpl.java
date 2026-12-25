package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.DiningPickupContracts.VerifyPickupReq;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.OrderedSummary;
import ai.neargo.shop.food.service.FoodPickupCallService;
import ai.neargo.shop.food.service.UnpaidPickupService;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.WrittenOffKitchenStop;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class UnpaidPickupServiceImpl implements UnpaidPickupService {
    private static final Logger LOG = LoggerFactory.getLogger(UnpaidPickupServiceImpl.class);
    /** 收清、作废的在行业库都有记录，不用每次去交易库问 */
    private static final String CONCLUDED = "SELECT 1 FROM fnb_operation_receipt r WHERE r.entity_no=fnb_order_batch.entity_no"
            + " AND r.store_no=fnb_order_batch.store_no AND r.object_type='ORDER_BATCH'"
            + " AND r.object_no=fnb_order_batch.batch_no AND r.deleted=0 AND r.action IN ('"
            + PickupReceipts.CANCEL + "','" + PickupReceipts.COLLECTED + "')";

    private final OrderBatchMapper batches;
    private final PickupReceipts receipts;
    private final DiningPostpayCheckout checkout;
    private Supplier<FoodPickupCallService> calls = () -> null;

    public UnpaidPickupServiceImpl(OrderBatchMapper batches, PickupReceipts receipts, DiningPostpayCheckout checkout) {
        this.batches = batches;
        this.receipts = receipts;
        this.checkout = checkout;
    }

    /** 装上后，作废的那一单不再叫号 */
    public UnpaidPickupServiceImpl withCalls(Supplier<FoodPickupCallService> calls) {
        this.calls = calls;
        return this;
    }

    private Supplier<WrittenOffKitchenStop> stops = () -> null;

    /** 装上后，作废的那一单没开始做的菜停掉；不装时厨房照做 */
    public UnpaidPickupServiceImpl withKitchenStop(Supplier<WrittenOffKitchenStop> stops) {
        this.stops = stops;
        return this;
    }

    @Override
    public PageData<UnpaidPickupVO> list(String entity, String store, String actor, int page, int size) {
        if (page < 1 || page > 10000 || size < 1 || size > 50) throw BizException.of(ErrorCode.BAD_REQUEST);
        long total = sql(() -> batches.selectCount(open(entity, store)));
        var rows = sql(() -> batches.selectList(open(entity, store).orderByDesc(FnbOrderBatch::getId)
                .last("LIMIT " + size + " OFFSET " + (long) (page - 1) * size)));
        var releases = sql(() -> receipts.releases(entity, store, rows.stream().map(FnbOrderBatch::getBatchNo).toList()))
                .stream().collect(Collectors.toMap(PickupReceipts.Entry::batchNo, e -> e, (first, later) -> later));
        var orders = new HashMap<String, IndustryOrderPort.Result>();
        for (var row : rows) {
            try {
                orders.put(row.getBatchNo(), checkout.pickupOrder(row, actor));
            } catch (RuntimeException unreadable) {
                // 一张读不到不挡整个清单，也不能当成没有欠款
                LOG.warn("[food] 待收外带读不到应收：{}", row.getBatchNo(), unreadable);
            }
        }
        var dues = checkout.pickupDues(entity, store,
                rows.stream().filter(row -> orders.get(row.getBatchNo()) != null).toList(), orders);
        var out = new ArrayList<UnpaidPickupVO>();
        for (var row : rows) {
            var due = dues.get(row.getBatchNo());
            if (due != null && !due.unpaid()) continue;
            var ordered = OrderedSummary.read(row.getFrozenRequest());
            var release = releases.get(row.getBatchNo());
            out.add(new UnpaidPickupVO(row.getBatchNo(), row.getVersion(), due == null ? null : due.orderNo(),
                    due == null ? null : due.subOrderNo(), ordered.partyName(), due == null ? null : due.dueMinor(),
                    due == null ? ordered.currency() : due.currency(),
                    row.getCreatedAt() == null ? null : row.getCreatedAt().toInstant(ZoneOffset.UTC),
                    due != null && due.pickedUp(), due == null ? null : due.settlementNo(),
                    release == null ? null : new UnpaidPickupVO.Release(release.operatorNo(), release.at(),
                            release.reason(), release.unpaidMinor())));
        }
        return PageData.of(out, total, page, size);
    }

    private static LambdaQueryWrapper<FnbOrderBatch> open(String entity, String store) {
        return Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getTenantNo, "MAIN")
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getPayMode, "POSTPAY")
                .eq(FnbOrderBatch::getFulfillment, "PICKUP")
                .eq(FnbOrderBatch::getStatus, "ACCEPTED")
                .isNull(FnbOrderBatch::getCheckNo)
                .notExists(CONCLUDED);
    }

    @Override
    public UnpaidPickupVO.Cancelled cancel(String entity, String store, String actor, String batchNo, long version,
            String reason, String key) {
        CartInputPolicy.replayKey(key);
        var request = new PickupReceipts.Request(actor, reason, key);
        var batch = sql(() -> receipts.takeaway(entity, store, batchNo));
        var done = checkout.writeOff(batch, version, request);
        uncall(entity, store, batchNo);
        var kitchen = stops.get();
        if (kitchen != null) kitchen.stop(new PickupReceipts.WrittenOff(entity, store, done));
        return new UnpaidPickupVO.Cancelled(batchNo, done.operationNo(), done.unpaidMinor(), done.currency());
    }

    /** 作废已经记下；撤不掉也只是多叫一次，不影响作废 */
    private void uncall(String entity, String store, String batchNo) {
        try {
            var service = calls.get();
            if (service != null) service.withdraw(entity, store, batchNo);
        } catch (RuntimeException unavailable) {
            LOG.warn("[food] 作废的外带 {} 还没播的叫号没撤掉", batchNo, unavailable);
        }
    }

    /** 过了收款这一关，真正交餐时用它包住对零售的调用 */
    interface Gate {
        /**
         * @param retail  零售核销
         * @param notDone 零售拒绝之后再问一次：确实没有交餐
         */
        <T> T pass(Supplier<T> retail, BooleanSupplier notDone);
    }

    private static final Gate OPEN = new Gate() {
        @Override
        public <T> T pass(Supplier<T> retail, BooleanSupplier notDone) {
            return retail.get();
        }
    };

    /**
     * 交餐前核对收清了没有。没收清又没有放行就拒绝，带没收的金额。不是后付外带的不管。
     * 收清是终态（不能再作废，退菜按已收款走），所以收清的不用再锁；放行的在 {@link Gate#pass} 里锁批次行核对并记录。
     *
     * @param mayRelease 操作人有没有售后权限
     */
    Gate gate(String entity, String store, String actor, String batchNo, VerifyPickupReq request, boolean mayRelease,
            String key) {
        var batch = sql(() -> batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery()
                .eq(FnbOrderBatch::getEntityNo, entity)
                .eq(FnbOrderBatch::getStoreNo, store)
                .eq(FnbOrderBatch::getBatchNo, batchNo)));
        if (batch == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!PickupReceipts.matches(batch)) return OPEN;
        checkout.reconcilePickup(batch);
        var due = checkout.pickupDue(batch, actor);
        if (due.writtenOff()) throw BizException.of(ErrorCode.CONFLICT);
        if (!due.unpaid()) return OPEN;
        if (!Boolean.TRUE.equals(request.allowUnpaid()))
            throw new BizDetailedException(ErrorCode.FOOD_PICKUP_UNPAID, Map.of("dueMinor", due.dueMinor(),
                    "currency", Objects.requireNonNullElse(due.currency(), "")));
        if (!mayRelease) throw BizException.of(ErrorCode.FORBIDDEN);
        var release = new PickupReceipts.Request(actor, request.reason(), key);
        return new Gate() {
            @Override
            public <T> T pass(Supplier<T> retail, BooleanSupplier notDone) {
                var recorded = checkout.release(batch, release);
                try {
                    return retail.get();
                } catch (BizException refused) {
                    // 码不对之类：餐没有交出去，记录也不能留
                    if (recorded != null && confirmed(notDone)) checkout.withdrawRelease(batch, recorded);
                    throw refused;
                }
            }
        };
    }

    private static boolean confirmed(BooleanSupplier notDone) {
        try {
            return notDone.getAsBoolean();
        } catch (RuntimeException unknown) {
            LOG.warn("[food] 放行后零售拒绝，问不到交餐了没有，记录先留着", unknown);
            return false;
        }
    }

    private static <T> T sql(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }
}
