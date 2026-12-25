package ai.neargo.shop.invoicebridge;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.projection.StoreOrderChannel;
import ai.neargo.shop.trade.service.StoreOrderService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * 付款成功 → 自动开发票（ADR-063）。零售、餐饮、美业的付款都会发 {@code ORDER_PAID}，所以三个行业走同一条。
 *
 * <p>只有主体打开了「自动开立」才开（{@link InvoicePort#issueIfAutomatic}），买受人用付款前预存的那一份。
 * 每张子单各自一个事务：一张开不了不连累同单的其他店。
 *
 * <p><b>门店零售单（{@code STORE_SALE}）按开票时机开</b>（TDD-统一订单与开票资料 AC8）：本单 {@code invoice_timing}
 * 优先，没有就取门店开票设定；{@code ON_PAID} 才开（买受人用预存的，没有按一般消费者），资料不齐（26002）跳过留给补资料后手动开；
 * {@code MANUAL} / {@code LATER} 不开。它不看主体的「自动开立」—— 门店设定是更细的那一层。
 * 餐饮在门店下的先付单与结帐单同一做法（X47）；顾客线上下的、美业的和其他订单照旧看主体的开关。
 *
 * <p><b>捕获的业务动作</b>：来源不可开（金额组成不支持）、没开通、预存买受人已不合规 —— 这几种重试也不会变，
 * 主体不具开立资格（{@code 10400} + {@code reason=INVOICE_NOT_ELIGIBLE}，开关打开后主体变成核定免用等）同样跳过：
 * 门店零售单直接调 {@code issue()}，不经过「不可开时返回空」的 {@code issueIfAutomatic}，所以要在这里认它。
 * 其余失败（号段用尽、库不可用）在同单其他子单都试过之后再抛出第一个，交给 outbox 既有的重试 ——
 * 重试时已开的子单按来源回原票，不会重复开。
 */
@Component
public class InvoiceAutoIssueConsumer implements OutboxConsumer {

    private static final Logger log = LoggerFactory.getLogger(InvoiceAutoIssueConsumer.class);
    private static final Set<ErrorCode> SKIP = Set.of(ErrorCode.INVOICE_SOURCE_NOT_READY,
            ErrorCode.INVOICE_REGIME_NOT_ENABLED, ErrorCode.INVOICE_BUYER_INVALID);
    /** 资格拦截的拒绝原因，与 {@code InvoiceEligibilityGuard.REASON} 同值（发票模块可能被打包排除，这里不引它的类） */
    static final String NOT_ELIGIBLE = "INVOICE_NOT_ELIGIBLE";
    private static final String STORE_SALE = "STORE_SALE";
    private static final Set<String> PAID =
            Set.of(OrdSubOrder.WAIT_FULFILL, OrdSubOrder.FULFILLING, OrdSubOrder.COMPLETED);

    /** 打包排除发票模块（{@code -Dinvoice.exclude}）时没有实现：本消费者不认领任何事件，见 TDD-发票模块 §17 */
    private final InvoicePort invoices;
    private final SubOrderMapper subOrders;
    private final OrderMapper orders;
    private final ObjectMapper json;

    @Autowired
    public InvoiceAutoIssueConsumer(ObjectProvider<InvoicePort> invoices, SubOrderMapper subOrders, OrderMapper orders,
            ObjectMapper json) {
        this(invoices.getIfAvailable(), subOrders, orders, json);
    }

    public InvoiceAutoIssueConsumer(InvoicePort invoices, SubOrderMapper subOrders, OrderMapper orders,
            ObjectMapper json) {
        this.invoices = invoices;
        this.subOrders = subOrders;
        this.orders = orders;
        this.json = json;
    }

    @Override
    public String handlerId() {
        return "invoice-auto-issue";
    }

    @Override
    public boolean supports(String eventType) {
        return invoices != null && "ORDER_PAID".equals(eventType);
    }

    /** 事件框架调的是这个方法，内部调 {@link #consume} 不经代理：不在这里也标，发票提交后补发的打印事件会因夹在外层主库事务里而发不出去 */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DeliveryResult deliver(SysOutbox event) {
        return OutboxConsumer.super.deliver(event);
    }

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void consume(SysOutbox event) {
        String orderNo = json.readValue(event.getPayload(), OrderEvents.OrderPaid.class).orderNo();
        if (!orderNo.equals(event.getAggregateId())) throw new IllegalArgumentException("Order identity mismatch");
        RuntimeException retry = null;
        // 订单改造 K3：单店零售单没有合并支付单，ORDER_PAID 的 orderNo 就是门店订单号；行业先付单在门店收款的也是
        for (var sub : subOrders.selectList(new QueryWrapper<OrdSubOrder>().and(w -> w.eq("pay_group_no", orderNo)
                .or().eq("store_order_no", orderNo)))) {
            if (sub.getPayGroupNo() != null && !orderNo.equals(sub.getPayGroupNo()) && !soldInStore(sub)) continue;
            if (!PAID.contains(sub.getStatus()) || sub.getEntityNo() == null || sub.getStoreNo() == null) continue;
            var scope = new InvoicePort.Scope(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), "SYSTEM");
            try {
                if (soldInStore(sub)) issueStoreSale(scope, sub);
                else invoices.issueIfAutomatic(scope, "SUB_ORDER", sub.getStoreOrderNo())
                        .ifPresent(r -> invoices.uploadNow(scope, r.invoiceNo()));
            } catch (BizException e) {
                if (skipped(e)) {
                    log.warn("[invoice-auto-issue] {} 不自动开票，留给收银员手动开：{}", sub.getStoreOrderNo(), reason(e));
                } else if (retry == null) {
                    retry = e;
                } else {
                    log.warn("[invoice-auto-issue] {} 自动开票失败，随本单重试：{}", sub.getStoreOrderNo(), reason(e));
                }
            } catch (RuntimeException e) {
                if (retry == null) retry = e;
                else log.warn("[invoice-auto-issue] {} 自动开票失败，随本单重试", sub.getStoreOrderNo(), e);
            }
        }
        if (retry != null) throw retry;
    }

    /** 门店零售单，或门店渠道里照结帐单开票的行业先付单（餐饮）；后付的点菜单由结帐单开，不算 */
    private static boolean soldInStore(OrdSubOrder sub) {
        return STORE_SALE.equals(sub.getAdmissionKind())
                || StoreOrderChannel.STORE.equals(sub.getOrderChannel())
                && StoreOrderService.KIND_NORMAL.equals(sub.getOrderKind())
                && StoreOrderIndustryPolicy.prepayInvoicedAsSale(sub.getCaller());
    }

    /** 重试也不会变的业务拒绝：跳过，留给收银员手动开。 */
    static boolean skipped(BizException e) {
        return SKIP.contains(e.errorCode()) || (e.errorCode() == ErrorCode.BAD_REQUEST
                && e instanceof BizDetailedException d && NOT_ELIGIBLE.equals(d.details().get("reason")));
    }

    private static String reason(BizException e) {
        return e instanceof BizDetailedException d && d.details().get("reason") != null
                ? e.errorCode() + "/" + d.details().get("reason") : String.valueOf(e.errorCode());
    }

    /** 门店零售单：本单开票时机优先，其次门店设定；ON_PAID 才用预存买受人（没有按一般消费者）开。 */
    private void issueStoreSale(InvoicePort.Scope scope, OrdSubOrder sub) {
        String own = sub.getInvoiceTiming();
        if (own == null && sub.getPayGroupNo() != null) {
            // 第 2 波回填前的旧单：开票时机还只在合并支付单上
            var order = orders.selectOne(new QueryWrapper<OrdOrder>().eq("tenant_no", sub.getTenantNo())
                    .eq("pay_group_no", sub.getPayGroupNo()));
            own = order == null ? null : order.getInvoiceTiming();
        }
        String timing = own == null ? invoices.storeSettings(scope).invoiceTiming() : own;
        if (!InvoicePort.StoreSettings.ON_PAID.equals(timing)) return;
        var buyer = invoices.rememberedBuyer(scope, "SUB_ORDER", sub.getStoreOrderNo())
                .orElse(InvoicePort.Buyer.consumer());
        var receipt = invoices.issue(scope, "SUB_ORDER", sub.getStoreOrderNo(), buyer);
        invoices.uploadNow(scope, receipt.invoiceNo());
    }
}
