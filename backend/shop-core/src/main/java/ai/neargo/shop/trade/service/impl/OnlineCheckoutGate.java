package ai.neargo.shop.trade.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.machine.collection.CollectionAttemptStatus;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentLifecycleService;
import ai.neargo.shop.trade.payment.OnlinePaymentService;
import ai.neargo.shop.trade.service.IndustryCheckoutService;
import ai.neargo.shop.trade.state.TradeStates;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 行业先付单的线上付款只收全额，所以不能和「店员先收一部分」并存（零售-先收部分现金再线上付全额 §6 乙）：
 * 店员收过或正在收，顾客就不能在线上付；店员收部分款之前，先关掉顾客打开着的线上付款。
 * 店员不管收多少，都先问一次线上付成没有，付成了就不收（用户 2026-12-25 定）。问不到、或还没付而一次收齐的照收，
 * 线上那笔随后付成的记晚到、自动退。零售线上单更简单：等线上付款时一律不收。
 */
@Component
public class OnlineCheckoutGate {

    private static final Logger log = LoggerFactory.getLogger(OnlineCheckoutGate.class);
    private static final String TENANT = "MAIN";
    private static final String CLOSED = "CLOSED";

    private final SubOrderMapper subOrders;
    private final OrderMapper payGroups;
    private final IndustryOrderSourceMapper sources;
    private final OfflinePaymentMapper payments;
    private final TerminalPaymentMapper attempts;
    private final OnlinePaymentService online;
    /** 查线上付成没有、把订单转成已付；它们也用到这个类，按需取 */
    private final ObjectProvider<PaymentLifecycleService> lifecycle;
    private final ObjectProvider<IndustryCheckoutService> checkout;

    public OnlineCheckoutGate(SubOrderMapper subOrders, OrderMapper payGroups, IndustryOrderSourceMapper sources,
            OfflinePaymentMapper payments, TerminalPaymentMapper attempts, OnlinePaymentService online,
            ObjectProvider<PaymentLifecycleService> lifecycle, ObjectProvider<IndustryCheckoutService> checkout) {
        this.subOrders = subOrders;
        this.payGroups = payGroups;
        this.sources = sources;
        this.payments = payments;
        this.attempts = attempts;
        this.online = online;
        this.lifecycle = lifecycle;
        this.checkout = checkout;
    }

    /**
     * 零售线上单还在等顾客线上付款（含积分处理中）：不收带它订单号的线下收款，否则两边各收一次。约好当面付的
     * （支付单 {@code WAIT_OFFLINE_PAY}）、已付清的照旧，记下来只作参考。柜台能收的单与行业单不在这里管。
     */
    public void requireNotAwaitingOnline(String storeOrderNo) {
        var sub = unscoped(() -> subOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getTenantNo, TENANT).eq(OrdSubOrder::getStoreOrderNo, storeOrderNo)));
        if (sub == null || sub.getPayGroupNo() == null || StoreOrderGate.collectable(sub)
                || StoreOrderIndustryPolicy.industry(sub.getCaller())) return;
        var group = unscoped(() -> payGroups.selectOne(Wrappers.<OrdOrder>lambdaQuery()
                .eq(OrdOrder::getTenantNo, TENANT).eq(OrdOrder::getPayGroupNo, sub.getPayGroupNo())));
        if (group != null && (TradeStates.in(TradeStates.UNPAID, group.getStatus())
                || TradeStates.in(TradeStates.TO_POINTS, group.getStatus()))) {
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        }
    }

    /** 店员已经收过钱，或有一笔收款还没了结：顾客只能到柜台付 */
    public boolean takenAtCounter(OrdSubOrder sub) {
        return StoreOrderGate.industryPrepay(sub) && (paid(sub) > 0 || unscoped(() -> attempts.selectCount(
                Wrappers.<OrdTerminalPayment>lambdaQuery().eq(OrdTerminalPayment::getTenantNo, TENANT)
                        .eq(OrdTerminalPayment::getStoreOrderNo, sub.getStoreOrderNo())
                        .in(OrdTerminalPayment::getStatus, CollectionAttemptStatus.ACTIVE))) > 0);
    }

    /**
     * 登记线上付款之前，在读已提交的事务里调用：先锁合并支付单、再锁门店订单（与各种收款同序），锁内再看一次，
     * 店员收款与顾客打开付款页不会同时成。
     */
    public void requireNotTaken(OrdSubOrder sub) {
        var locked = unscoped(() -> {
            payGroups.selectOne(Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getTenantNo, TENANT)
                    .eq(OrdOrder::getPayGroupNo, sub.getPayGroupNo()).last("LIMIT 1 FOR UPDATE"));
            return subOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery().eq(OrdSubOrder::getTenantNo, TENANT)
                    .eq(OrdSubOrder::getStoreOrderNo, sub.getStoreOrderNo()).last("LIMIT 1 FOR UPDATE"));
        });
        if (locked == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (takenAtCounter(locked)) throw BizException.of(ErrorCode.ORDER_PAY_AT_COUNTER);
    }

    /**
     * 店员收款之前先问线上付成没有：付成了就拒，并当场把订单转成线上已付，不等推送。支付服务问不到时不挡，照原来的规则收。
     * 要调支付服务，不能放在事务里。
     */
    public void requireNotPaidOnline(String storeOrderNo) {
        var sub = awaiting(storeOrderNo);
        var open = sub == null ? null : open(sub);
        if (open == null || open.getPaymentOutTradeNo() == null || !paidOnline(sub.getPayGroupNo())) return;
        try {
            // 店员的数据范围里没有顾客的合并支付单，与恢复任务一样不带范围
            unscoped(() -> checkout.getObject().queryPayment(new Identity(open.getTenantNo(), open.getEntityNo(),
                    open.getStoreNo(), open.getBuyerNo(), open.getActorNo()), sub.getPayGroupNo()));
        } catch (RuntimeException later) {
            log.warn("[online-checkout] {} 线上已付成，订单还没转成已付，交给恢复任务：{}", storeOrderNo, later.toString());
        }
        throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
    }

    private boolean paidOnline(String payGroupNo) {
        try {
            var receipt = lifecycle.getObject().readConfirmed(payGroupNo, null, null);
            return receipt != null && "SUCCESS".equals(receipt.status());
        } catch (RuntimeException unknown) {
            log.warn("[online-checkout] {} 问不到线上付成没有，照常收款：{}", payGroupNo, unknown.toString());
            return false;
        }
    }

    /**
     * 店员要收 {@code amountMinor}，收完还没收齐的，先关掉顾客打开着的线上付款。关不掉（顾客正在付、刚付成、支付服务没回）
     * 就不收。要调支付服务，不能放在事务里；事务内再用 {@link #requireClosed} 核一次。
     */
    public void closeBeforePartial(String storeOrderNo, long amountMinor) {
        var sub = awaiting(storeOrderNo);
        if (sub == null) return;
        var open = open(sub);
        if (open == null || paid(sub) + amountMinor >= sub.getPayAmount()) return;
        if (!online.closeNow(sub.getPayGroupNo(), true, "门店先收部分款")) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        }
        // 状态已被付款流程改动的不覆盖：事务内核对时会拒，店员再收一次即可
        unscoped(() -> sources.update(null, Wrappers.<OrdIndustryOrderSource>lambdaUpdate()
                .eq(OrdIndustryOrderSource::getId, open.getId())
                .eq(OrdIndustryOrderSource::getPaymentState, open.getPaymentState())
                .set(OrdIndustryOrderSource::getPaymentState, CLOSED)));
        log.info("[online-checkout] {} 店员先收部分款，已关掉线上付款 {}", storeOrderNo, sub.getPayGroupNo());
    }

    /** 事务内、门店订单已锁：收完 {@code paidAfterMinor} 还没收齐，而线上付款又开着的，不收 */
    public void requireClosed(OrdSubOrder sub, long paidAfterMinor) {
        if (StoreOrderGate.industryPrepay(sub) && paidAfterMinor < sub.getPayAmount() && open(sub) != null) {
            throw BizException.of(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS);
        }
    }

    /** 还没付清的行业先付单；别的单为空 */
    private OrdSubOrder awaiting(String storeOrderNo) {
        var sub = unscoped(() -> subOrders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                .eq(OrdSubOrder::getTenantNo, TENANT).eq(OrdSubOrder::getStoreOrderNo, storeOrderNo)));
        return sub != null && StoreOrderGate.industryPrepay(sub) && OrdSubOrder.WAIT_PAY.equals(sub.getStatus())
                ? sub : null;
    }

    /** 顾客打开过、还没关掉的线上付款；没有为空 */
    private OrdIndustryOrderSource open(OrdSubOrder sub) {
        var source = unscoped(() -> sources.selectOne(Wrappers.<OrdIndustryOrderSource>lambdaQuery()
                .eq(OrdIndustryOrderSource::getTenantNo, TENANT)
                .eq(OrdIndustryOrderSource::getOrderNo, sub.getPayGroupNo())));
        return source == null || source.getPaymentState() == null || CLOSED.equals(source.getPaymentState())
                ? null : source;
    }

    private long paid(OrdSubOrder sub) {
        return unscoped(() -> payments.collected(List.of(sub.getStoreOrderNo()))).stream()
                .filter(c -> c.currency().equals(sub.getCurrency()))
                .mapToLong(OfflinePaymentMapper.Collected::paidMinor).sum();
    }

    private static <T> T unscoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action::get);
    }
}
