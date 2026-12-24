package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.shop.trade.dto.AfterSaleVO.RefundExecutionProgress;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper.Leg;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.BasicRefundPolicy;
import ai.neargo.shop.trade.order.refund.service.OriginalRefundEvidenceService;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 售后决定退款之后，交给门店统一退款单去执行（TDD-售后退款走统一退款单 §2.5）。
 *
 * <p>同意的那个事务里就把方案与退款单一起写下，提交后才去退钱：不会同意了却没有退款单。
 * 开关 {@code shop.trade.after-sale.unified-refund} 只决定<b>新的</b>决定走不走这里；已经走了的，关掉开关也由它做完。
 */
@Component
public class AfterSaleStoreRefunds {

    private static final String SYSTEM = "SYSTEM";
    /** 还没有结果的一笔 */
    private static final Set<String> OPEN = Set.of(OrdRefundExecution.PENDING, OrdRefundExecution.PROCESSING);

    private final AfterSaleRefundMapper plans;
    private final AfterSaleMapper afterSales;
    private final StatusCasMapper orders;
    private final RefundableQuery items;
    private final AfterSaleLineStore lines;
    private final OriginalRefundEvidenceService evidence;
    private final CreateIntentMapper intents;
    private final AfterSaleRefundSettlement settlement;
    private final ObjectProvider<StoreOrderRefundService> refunds;
    private final ObjectMapper json;
    private final CashSteps cashSteps;
    private final PlatformTransactionManager manager;
    private final TransactionTemplate writes;
    private final boolean enabled;

    public AfterSaleStoreRefunds(AfterSaleRefundMapper plans, AfterSaleMapper afterSales, StatusCasMapper orders,
            RefundableQuery items, AfterSaleLineStore lines, OriginalRefundEvidenceService evidence,
            CreateIntentMapper intents, AfterSaleRefundSettlement settlement,
            ObjectProvider<StoreOrderRefundService> refunds, ObjectMapper json, CashSteps cashSteps,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Value("${shop.trade.after-sale.unified-refund:false}") boolean enabled) {
        this.plans = plans;
        this.afterSales = afterSales;
        this.orders = orders;
        this.items = items;
        this.lines = lines;
        this.evidence = evidence;
        this.intents = intents;
        this.settlement = settlement;
        this.refunds = refunds;
        this.json = json;
        this.cashSteps = cashSteps;
        this.manager = manager;
        this.writes = new TransactionTemplate(manager);
        this.writes.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.enabled = enabled;
    }

    /** 开关现在开没开，给端上显示用；一张售后归不归这里执行看 {@link #owns} */
    public boolean enabled() {
        return enabled;
    }

    /** 申请时给买家看的退款额：走统一退款单的台币只到元，否则就是方案的合计 */
    public long payable(OrdSubOrder order, List<OrdItem> orderItems, RefundPlan plan) {
        return enabled ? BasicRefundPolicy.payable(order, orderItems, plan, cashSteps.of(order.getCurrency()))
                : plan.totalMinor();
    }

    /**
     * 这张单能不能按商品行退一部分（§2.9）：只放开零售的线上单，钱只认下单时落的行实付。
     * 两种单不行：有没花钱的行（赠品）的，只退付了钱的会把赠品留在单上；
     * 占着货没出库、库存又在本地的，本地放不了一部分占用，退了钱货会一直占着。
     *
     * @return 不能退一部分的原因；{@code null} = 能
     */
    public ErrorCode lineRefundBlock(OrdSubOrder order, List<OrdItem> orderItems) {
        if (!enabled || !StoreOrderValues.Caller.RETAIL.equals(order.getCaller())
                || !StoreOrderValues.Admission.LEGACY_FUNDED.equals(order.getAdmissionKind())) {
            return ErrorCode.AFTERSALE_LINES_NOT_OPEN;
        }
        if (orderItems.stream().anyMatch(i -> i.getPaidShareMinor() == null || i.getPaidShareMinor() <= 0)) {
            return ErrorCode.AFTERSALE_LINES_FREE_ITEM;
        }
        return AfterSaleRestock.holdsUntilShipped(order)
                && !ServiceName.INVENTORY.equals(unscoped(() -> stockAuthority(order)))
                ? ErrorCode.AFTERSALE_LINES_STOCK_RESERVED : null;
    }

    private String stockAuthority(OrdSubOrder order) {
        var intent = intents.selectOne(Wrappers.<OrdCreateIntent>lambdaQuery()
                .eq(OrdCreateIntent::getPayNo, order.getPayGroupNo()));
        return intent == null ? null : intent.getStockAuthority();
    }

    /** 现在决定退款的话，由不由这里执行：开关开着，或者已经由这里退着 */
    public boolean takes(String afterSaleNo) {
        return enabled || owns(afterSaleNo);
    }

    /** 这张售后的退款是不是由统一退款单执行 */
    public boolean owns(String afterSaleNo) {
        return find(afterSaleNo) != null;
    }

    /** 钱或库存、券还没了结；这时不能再开下一张部分退款 */
    public boolean unfinished(String afterSaleNo) {
        var row = find(afterSaleNo);
        return row != null && !AfterSaleRefundMapper.DONE.equals(row.state());
    }

    /**
     * 售后已转退款中：定方案、建退款单，提交后执行。已经建过的只把没退成的再退一次，还有在途的就等结果。
     * 在同意退款的同一个事务里调用。
     *
     * @param cashierNo 在店里点这一下的员工；买家、系统、平台决定的为空，那时当面收的现金不退，等店员来点
     * @return 假 = 开关没开，照旧执行
     */
    public boolean accept(OrdAfterSale afterSale, String operatorNo, String cashierNo) {
        String afterSaleNo = afterSale.getAfterSaleNo();
        if (!takes(afterSaleNo)) {
            return false;
        }
        var order = unscoped(() -> orders.lockOrder(afterSale.getStoreOrderNo()));
        if (order == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        var row = find(afterSaleNo);
        if (row == null) {
            create(afterSale, order, operatorNo == null ? SYSTEM : operatorNo, cashierNo);
        } else {
            payRest(row, order, operatorNo == null ? SYSTEM : operatorNo, cashierNo);
        }
        return true;
    }

    /** 没退成的由运营点一下再退；有在途的什么也不做，已退成的不会再退。运营不在店里，现金不从这里退 */
    public void retry(String afterSaleNo, String operatorNo) {
        writes.executeWithoutResult(tx -> {
            var afterSale = unscoped(() -> afterSales.selectOne(Wrappers.<OrdAfterSale>lambdaQuery()
                    .eq(OrdAfterSale::getAfterSaleNo, afterSaleNo)));
            if (afterSale != null && OrdAfterSale.REFUNDING.equals(afterSale.getStatus())) {
                accept(afterSale, operatorNo, null);
            }
        });
    }

    private void create(OrdAfterSale afterSale, OrdSubOrder order, String operatorNo, String cashierNo) {
        String afterSaleNo = afterSale.getAfterSaleNo();
        if (StoreOrderValues.Admission.MANUAL_OFFLINE.equals(order.getAdmissionKind())) {
            throw BizException.of(ErrorCode.CHECKOUT_PAYMENT_CONFLICT);
        }
        if (!OrdAfterSale.REFUNDING.equals(afterSale.getStatus())
                || !afterSaleNo.equals(unscoped(() -> orders.openAfterSaleNo(order.getStoreOrderNo())))) {
            throw BizException.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        var plan = freeze(afterSale, order);
        afterSale.setApprovedMinor(plan.cashMinor());
        // 分账在支付服务里随退款一起冲回，商城这边没有要做的
        afterSale.setSplitReversed(true);
        if (unscoped(() -> afterSales.updateById(afterSale)) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        unscoped(() -> plans.insert(AfterSaleRefundPlan.planNo(afterSaleNo), afterSaleNo, order.getStoreOrderNo(),
                order.getCurrency(), plan.cashMinor(), json.writeValueAsString(plan), operatorNo));
        payRest(find(afterSaleNo), order, operatorNo, cashierNo);
    }

    private AfterSaleRefundPlan freeze(OrdAfterSale afterSale, OrdSubOrder order) {
        return unscoped(() -> {
            var orderItems = items.lockItems(order);
            var saved = lines.lines(afterSale.getAfterSaleNo());
            long step = cashSteps.of(order.getCurrency());
            var plan = select(order, orderItems, saved, step);
            long cash = BasicRefundPolicy.payable(order, orderItems, plan, step);
            long approved = afterSale.getApprovedMinor() == null ? afterSale.getRefundMinor()
                    : afterSale.getApprovedMinor();
            // 开关打开之前申请的，台币零头还没去掉；同意时按能退的整元退
            boolean agreed = approved == cash || approved == plan.totalMinor();
            boolean goodsMissing = OrdAfterSale.RETURN_REFUND.equals(afterSale.getType())
                    && afterSale.getReturnReceivedAt() == null;
            if (!saved.isEmpty() && !plan.lines().equals(saved) || !agreed || goodsMissing
                    || OrdAfterSale.EXCHANGE.equals(afterSale.getType())) {
                throw BizException.of(ErrorCode.AFTERSALE_AMOUNT_INVALID);
            }
            var frozen = evidence.freeze(order, orderItems, plan);
            if (frozen.allocationReleaseTargets().isEmpty()) {
                // 空的会被当成「整张单的占用都放掉」，退一部分时要写明放到第几件
                frozen = new RefundPlan(frozen.subOrderNo(), frozen.lines(), frozen.freightMinor(),
                        frozen.originalPortions(), AfterSaleRestock.releaseTargets(order, orderItems, plan));
            }
            return new AfterSaleRefundPlan(order.getPayGroupNo(), frozen, cash,
                    AfterSaleRestock.required(afterSale, order, orderItems)
                            ? AfterSaleRestock.needs(order, orderItems, plan,
                                    lines.unsaleable(afterSale.getAfterSaleNo())) : List.of(),
                    stockAuthority(order));
        });
    }

    private RefundPlan select(OrdSubOrder order, List<OrdItem> orderItems, List<RefundLine> saved, long step) {
        return BasicRefundPolicy.select(order, orderItems, saved.isEmpty() ? null : saved, null, step,
                lineRefundBlock(order, orderItems));
    }

    /**
     * 这次一并退的运费：定了方案的读方案；没定的用定方案的同一段算法先看一眼，不锁单。
     *
     * @return {@code null} = 算不出来，比如驳回之后订单又变了
     */
    public Long freightMinor(OrdAfterSale afterSale, OrdSubOrder order) {
        var row = find(afterSale.getAfterSaleNo());
        if (row != null) {
            return json.readValue(row.payload(), AfterSaleRefundPlan.class).plan().freightMinor();
        }
        if (order == null || OrdAfterSale.EXCHANGE.equals(afterSale.getType())) {
            return null;
        }
        return unscoped(() -> {
            try {
                return select(order, items.items(order), lines.lines(afterSale.getAfterSaleNo()),
                        cashSteps.of(order.getCurrency())).freightMinor();
            } catch (BizException changed) {
                return null;
            }
        });
    }

    /** 已退成的不动，差多少再发起一次；一次一个新退款号 */
    private void payRest(AfterSaleRefundMapper.Row row, OrdSubOrder order, String operatorNo, String cashierNo) {
        var legs = legs(row);
        if (!AfterSaleRefundMapper.WAITING_CASH.equals(row.state())
                || legs.stream().anyMatch(leg -> OPEN.contains(leg.state()))) {
            return;
        }
        long rest = json.readValue(row.payload(), AfterSaleRefundPlan.class).cashMinor()
                - legs.stream().filter(AfterSaleStoreRefunds::paid).mapToLong(Leg::amountMinor).sum();
        if (rest <= 0) {
            settlement.settle(order);
            return;
        }
        int attempt = row.attempts() + 1;
        if (unscoped(() -> plans.attempted(row.id(), attempt, System.currentTimeMillis())) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        String refundNo = AfterSaleRefundPlan.refundNo(row.afterSaleNo(), attempt);
        refunds.getObject().planAfterSale(order, new StoreOrderRefundService.AfterSaleRefund(refundNo,
                row.afterSaleNo(), rest, operatorNo, cashierNo));
        AfterCommit.runOutsideTransaction("售后退款 " + row.afterSaleNo(), manager,
                () -> refunds.getObject().executePlanned(order.getStoreOrderNo(), refundNo));
    }

    /** 售后详情上的执行进度，从退款单读；不是由统一退款单执行的返回 {@code null} */
    public RefundExecutionProgress progress(String afterSaleNo) {
        var row = find(afterSaleNo);
        if (row == null) {
            return null;
        }
        var legs = legs(row);
        var last = legs.isEmpty() ? null : legs.getLast();
        boolean cashDone = !AfterSaleRefundMapper.WAITING_CASH.equals(row.state());
        boolean open = legs.stream().anyMatch(leg -> OPEN.contains(leg.state()));
        String status = cashDone ? OrdRefundExecution.SUCCEEDED
                : open ? OrdRefundExecution.PROCESSING : OrdRefundExecution.FAILED;
        String failure = cashDone || open ? null : legs.stream().filter(leg -> !paid(leg))
                .map(Leg::errorCode).filter(Objects::nonNull).reduce((a, b) -> b).orElse(null);
        return new RefundExecutionProgress(last == null ? AfterSaleRefundPlan.planNo(afterSaleNo) : last.executionNo(),
                last == null ? null : last.refundNo(), status, OrdRefundExecution.CASH, failure,
                AfterSaleRefundMapper.DONE.equals(row.state()) ? OrdRefundExecution.DONE : OrdRefundExecution.PENDING,
                row.errorCode(), row.finishedAt(), open ? last.nextAttemptAt() : null)
                .withCashReturn(cashReturn(legs, failure));
    }

    private static CashReturnStatus cashReturn(List<Leg> legs, String failure) {
        var cash = legs.stream().filter(leg -> OrdRefundExecution.CASH.equals(leg.kind())).toList();
        if (cash.stream().anyMatch(AfterSaleStoreRefunds::paid)) {
            return CashReturnStatus.RETURNED;
        }
        return !cash.isEmpty() || ErrorCode.AFTERSALE_CASH_RETURN_REQUIRED.name().equals(failure)
                ? CashReturnStatus.PENDING : null;
    }

    private AfterSaleRefundMapper.Row find(String afterSaleNo) {
        return unscoped(() -> plans.find(AfterSaleRefundPlan.planNo(afterSaleNo)));
    }

    private List<Leg> legs(AfterSaleRefundMapper.Row row) {
        return row.attempts() == 0 ? List.of()
                : unscoped(() -> plans.legs(AfterSaleRefundPlan.refundNos(row.afterSaleNo(), row.attempts())));
    }

    private static boolean paid(Leg leg) {
        return AfterSaleRefundMapper.DONE.equals(leg.state());
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
