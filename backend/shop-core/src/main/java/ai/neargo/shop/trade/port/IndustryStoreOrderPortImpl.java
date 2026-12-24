package ai.neargo.shop.trade.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import ai.neargo.shop.trade.payment.OrderPaymentCodes;
import ai.neargo.shop.trade.policy.InvoiceReadinessPolicy;
import ai.neargo.shop.trade.service.IndustryBenefitOrderService;
import ai.neargo.shop.trade.service.StoreOrderClosingService;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 行业结帐建门店订单（订单改造 V2）：走零售同一个 {@link StoreOrderService#create}，单子是门店销售单（STORE_SALE），
 * 只是 {@code caller}、{@code fulfillment} 记行业，所以收款、现金、退款、取消都用通用的门店订单接口。
 * 带活动、券的先经 {@link IndustryBenefitOrderService} 算价，再走同一个建单。
 */
@Component
public class IndustryStoreOrderPortImpl implements IndustryStoreOrderPort {
    private final StoreOrderService orders;
    private final IndustryBenefitOrderService benefits;
    private final OfflinePaymentMapper payments;
    private final StoreOrderClosingService closings;

    public IndustryStoreOrderPortImpl(StoreOrderService orders, IndustryBenefitOrderService benefits,
            OfflinePaymentMapper payments, StoreOrderClosingService closings) {
        this.orders = orders;
        this.benefits = benefits;
        this.payments = payments;
        this.closings = closings;
    }

    @Override
    public View create(CreateCommand c) {
        var order = order(c);
        var scope = scope(c.entityNo(), c.storeNo(), c.operatorNo());
        return view(c.benefit() == null ? orders.create(scope, order) : benefits.create(scope, order, c.benefit()));
    }

    @Override
    public Quote quote(CreateCommand c) {
        var none = new Benefit(Benefit.NONE, null, null, null);
        return benefits.quote(scope(c.entityNo(), c.storeNo(), c.operatorNo()), order(c),
                c.benefit() == null ? none : c.benefit());
    }

    private static StoreOrderService.CreateCmd order(CreateCommand c) {
        if (c == null || c.lines().isEmpty() || c.discountMinor() < 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        var lines = c.lines().stream().map(l -> {
            if (l.quantity() <= 0 || l.amountMinor() < 0) throw BizException.of(ErrorCode.BAD_REQUEST);
            boolean sku = l.skuNo() != null && !l.skuNo().isBlank();
            if (sku && l.taxClass() != null) throw BizException.of(ErrorCode.BAD_REQUEST);
            String taxType = l.taxClass() == null ? null : InvoiceReadinessPolicy.taxType(l.taxClass().name());
            return new StoreOrderService.LineCmd(sku ? OrdItem.LINE_SKU : OrdItem.LINE_CUSTOM, sku ? l.skuNo() : null,
                    l.quantity(), l.amountMinor() / l.quantity(), l.name(), taxType, null, l.sourceBatchNo(),
                    l.amountMinor());
        }).toList();
        var adjustments = c.discountMinor() == 0 ? List.<StoreOrderService.AdjustmentCmd>of()
                : List.of(new StoreOrderService.AdjustmentCmd("DISCOUNT", "整单优惠", -c.discountMinor()));
        return new StoreOrderService.CreateCmd(c.idempotencyKey(), c.clientOrderNo(), null, c.currency(), lines,
                adjustments, null, null, null, c.memberNo(), null,
                new StoreOrderService.Source(c.caller(), c.fulfillment(), null, null, c.buyerUserNo()), null);
    }

    @Override
    public View get(String entityNo, String storeNo, String storeOrderNo) {
        var view = view(orders.get(scope(entityNo, storeNo, "SYSTEM"), storeOrderNo));
        return new View(view.storeOrderNo(), view.clientOrderNo(), view.status(), view.currency(), view.totalMinor(),
                view.paidMinor(), view.refundedMinor(), view.discountMinor(), methods(storeOrderNo));
    }

    /** 收款用过哪几种方式，先收的在前；线下补录的换成订单页那套词（刷卡机、转账各有自己的名字）。 */
    private List<String> methods(String storeOrderNo) {
        return payments.paidMethods(storeOrderNo).stream()
                .map(row -> OrderPaymentCodes.Source.OFFLINE.equals(row.get("source"))
                        ? OfflineReceiptCodes.shownMethod((String) row.get("method")) : (String) row.get("method"))
                .filter(Objects::nonNull).distinct().toList();
    }

    @Override
    public List<View> list(Collection<Ref> refs) {
        var wanted = Set.copyOf(refs);
        return orders.amounts(wanted.stream().map(Ref::storeOrderNo).toList()).stream()
                .filter(v -> wanted.contains(new Ref(v.entityNo(), v.storeNo(), v.storeOrderNo())))
                .map(v -> new View(v.storeOrderNo(), v.clientOrderNo(), v.status(), v.currency(), v.totalMinor(),
                        v.paidMinor(), v.refundedMinor(), v.lineMinor() == null ? null
                                : v.lineMinor() - v.totalMinor())).toList();
    }

    @Override
    public List<Closing> closings(String entityNo, String storeNo, List<String> storeOrderNos) {
        return closings.closings(entityNo, storeNo, storeOrderNos);
    }

    @Override
    public View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason) {
        return view(orders.cancelForIndustry(scope(entityNo, storeNo, operatorNo), storeOrderNo, reason));
    }

    private static StoreOrderService.Scope scope(String entity, String store, String operator) {
        // 行业单的价格、税别不由店员改：两项附加权限都不给（行价按行业策略表：餐饮按行业报价，美业按门店现价比）
        return new StoreOrderService.Scope(entity, store, operator, false, false);
    }

    private static View view(StoreOrderService.StoreSaleView v) {
        // 没带出行的视图说不出减了多少，留空
        Long discount = v.lines().isEmpty() ? null
                : v.lines().stream().mapToLong(StoreOrderService.LineView::amountMinor).sum() - v.totalMinor();
        return new View(v.storeOrderNo(), v.clientOrderNo(), v.status(), v.currency(), v.totalMinor(), v.paidMinor(),
                v.refundedMinor(), discount);
    }
}
