package ai.neargo.shop.trade.order.policy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.contract.CancellationImpact;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.projection.OrderStatusProjector;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.impl.StoreOrderGate;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 取消一次支付：影响哪些订单、能不能取消。真实影响集合先不带域读取，再借现有行级权限逐对象校验。
 *
 * <p>能不能取消只由 {@link #cancelRefusal} 判断，运营端预览、买家取消、平台代客取消都调它
 * （TDD-取消未付单关支付单 §7）：各判各的话，预览说能取消、点下去才被拒。
 */
@Component
public class PaymentImpactPolicy {
    /** 买家能从这些状态取消，与支付单状态机 P4 相同 */
    private static final Set<String> BUYER_CANCELLABLE =
            Set.of(OrdOrder.POINTS_PENDING, OrdOrder.WAIT_PAY, OrdOrder.WAIT_OFFLINE_PAY);
    /** 平台比买家少一个：积分还在预占、单没建完时不代客取消 */
    private static final Set<String> PLATFORM_CANCELLABLE = Set.of(OrdOrder.WAIT_PAY, OrdOrder.WAIT_OFFLINE_PAY);
    /** {@code inventory_lifecycle_version}：先履约后收钱的单（餐饮后付点菜单、渠道单），不走未付单的取消与关单 */
    private static final int POSTPAY_LIFECYCLE = 3;

    private final PaymentMapper payments;
    private final StoreOrderMapper orders;
    private final MerchantQueryPort merchants;
    private final ObjectProvider<StoreTerminalPaymentService> collectionAttempts;
    private final ObjectProvider<StoreOrderSettlementService> settlements;

    public PaymentImpactPolicy(PaymentMapper payments, StoreOrderMapper orders, MerchantQueryPort merchants,
            ObjectProvider<StoreTerminalPaymentService> collectionAttempts,
            ObjectProvider<StoreOrderSettlementService> settlements) {
        this.payments = payments;
        this.orders = orders;
        this.merchants = merchants;
        this.collectionAttempts = collectionAttempts;
        this.settlements = settlements;
    }

    public CancellationImpact preview(String requestedNo) {
        PaymentSet set = load(requestedNo);
        if (!authorized(set.orders())) return CancellationImpact.blocked(ErrorCode.FORBIDDEN.name());
        Optional<ErrorCode> refusal = cancelRefusal(set, Actor.PLATFORM);
        if (refusal.isPresent()) return CancellationImpact.blocked(refusal.get().name());
        Map<String, MerchantQueryPort.MerchantBrief> merchantNames = merchants.findAll(
                set.orders().stream().map(OrdSubOrder::getEntityNo).distinct().toList());
        Map<String, String> storeNames = merchants.storeNames(set.orders().stream()
                .map(OrdSubOrder::getStoreNo).filter(no -> no != null).distinct().toList());
        List<CancellationImpact.AffectedOrder> affected = set.orders().stream().map(sub -> {
            var merchant = merchantNames.get(sub.getEntityNo());
            return new CancellationImpact.AffectedOrder(sub.getStoreOrderNo(), sub.getEntityNo(),
                    merchant == null ? sub.getEntityNo() : merchant.merchantName(), sub.getStoreNo(),
                    sub.getStoreNo() == null ? null : storeNames.get(sub.getStoreNo()), sub.getPayAmount(),
                    OrderStatusProjector.contract(sub.getStatus(), set.payment().getStatus()));
        }).toList();
        return new CancellationImpact(true, null, requestedNo, set.payment().getPayGroupNo(),
                set.payment().getPayAmount(), set.payment().getCurrency(), affected);
    }

    /** 平台代客取消先过权限：整笔付款的每张单都要有。能不能取消由取消那边锁住单之后再判 */
    public OrdOrder requireAuthorized(String requestedNo) {
        PaymentSet set = load(requestedNo);
        if (!authorized(set.orders())) throw BizException.of(ErrorCode.FORBIDDEN);
        return set.payment();
    }

    /**
     * 不能取消的原因；能取消为空。只看传进来的单和它的收款，不加锁：真实取消先锁住单再调，预览直接调。
     *
     * @param actor 买家或平台
     */
    public Optional<ErrorCode> cancelRefusal(PaymentSet set, Actor actor) {
        OrdOrder payment = set.payment();
        if (postpay(set.orders()) || !cancellable(payment, actor)
                || !set.orders().stream().allMatch(sub -> OrdSubOrder.WAIT_PAY.equals(sub.getStatus()))) {
            return Optional.of(ErrorCode.ORDER_STATE_ILLEGAL);
        }
        if (OrdOrder.WAIT_PAY.equals(payment.getStatus()) && counterCollecting(set.orders())) {
            return Optional.of(ErrorCode.STORE_ORDER_COLLECTION_PENDING);
        }
        return Optional.empty();
    }

    /** 有先履约后收钱的单：买家、平台不能取消，到点也不关 */
    public static boolean postpay(Collection<OrdSubOrder> subs) {
        return subs.stream()
                .anyMatch(sub -> Integer.valueOf(POSTPAY_LIFECYCLE).equals(sub.getInventoryLifecycleVersion()));
    }

    /**
     * 行业先付单（餐饮点餐 M9 步骤 7c；美业）正在当面收款（出码、终端收款未了结）或已当面收了款：到点不关，买家、平台也不能取消 ——
     * 关了会把收到的钱晾在已取消的单上。等收齐（转已付）或店员处理；逾期关单下一轮再看。
     */
    public boolean counterCollecting(Collection<OrdSubOrder> subs) {
        var attempts = collectionAttempts.getIfAvailable();
        var settled = settlements.getIfAvailable();
        return subs.stream().filter(StoreOrderGate::industryPrepay)
                .anyMatch(sub -> attempts != null && attempts.hasActive(sub.getStoreOrderNo())
                        || settled != null && settled.paidMinor(sub.getEntityNo(), sub.getStoreNo(),
                                sub.getStoreOrderNo(), sub.getCurrency()) > 0);
    }

    private PaymentSet load(String requestedNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            OrdSubOrder sub = orders.selectOne(Wrappers.<OrdSubOrder>lambdaQuery()
                    .eq(OrdSubOrder::getStoreOrderNo, requestedNo));
            String no = sub == null ? requestedNo : sub.getPayGroupNo();
            OrdOrder payment = payments.selectOne(Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, no));
            if (payment == null) throw BizException.of(ErrorCode.NOT_FOUND);
            List<OrdSubOrder> children = orders.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                    .eq(OrdSubOrder::getPayGroupNo, no).orderByAsc(OrdSubOrder::getId));
            return new PaymentSet(payment, children);
        });
    }

    private boolean authorized(List<OrdSubOrder> all) {
        if (all.isEmpty()) return false;
        List<String> nos = all.stream().map(OrdSubOrder::getStoreOrderNo).toList();
        Set<String> allowed = orders.selectList(Wrappers.<OrdSubOrder>lambdaQuery()
                .in(OrdSubOrder::getStoreOrderNo, nos)).stream()
                .map(OrdSubOrder::getStoreOrderNo).collect(Collectors.toSet());
        return allowed.containsAll(nos);
    }

    /**
     * 支付单这一行能不能改成已取消。来源那半条与 {@code StatusCasMapper#casPayment} 的条件相同：
     * 不是顾客自助下的单，只有还没登记收款的待当面收款单能取消。
     */
    private static boolean cancellable(OrdOrder payment, Actor actor) {
        String status = payment.getStatus();
        boolean selfPlaced = StoreOrderValues.Admission.LEGACY_FUNDED.equals(payment.getAdmissionKind());
        return (actor == Actor.PLATFORM ? PLATFORM_CANCELLABLE : BUYER_CANCELLABLE).contains(status)
                && (selfPlaced
                        || OrdOrder.WAIT_OFFLINE_PAY.equals(status) && payment.getReceiptProvenance() == null);
    }

    public static boolean singleStore(Collection<String> stores) {
        return !stores.isEmpty() && stores.stream().allMatch(no -> no != null && !no.isBlank())
                && stores.stream().distinct().count() == 1;
    }

    public static void requireSingleStore(Collection<String> stores) {
        if (!singleStore(stores)) throw BizException.of(ErrorCode.PAY_MODE_NOT_SUPPORTED);
    }

    public record PaymentSet(OrdOrder payment, List<OrdSubOrder> orders) { }
}
