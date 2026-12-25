package ai.neargo.shop.paybridge;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.user.PaymentCollectionFactsPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.biz.PayBizFacade.CollectView;
import ai.neargo.shop.payclient.BizPaymentAppService;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.impl.StoreOrderGate;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 门店订单出码 / 付款链接（订单改造 C4，调用链 §3.2、§3.4）。
 *
 * <p>ai-shop 管「能不能收、收多少」：本店本商户的门店零售单或美业柜台单（订单改造 V4）、还在 {@code WAIT_PAY}、金额等于应付减已收、没有终端收款在进行中。
 * near-pay 管「同一请求只建一张」：收款单号由门店、门店订单号、请求键算出（同一个请求键重放算出同一个号），near-pay 按它
 * 幂等，并在建新收款单前作废同单别的待付收款单（「换一组码」）。
 *
 * <p>扫码篇 M6a（ADR-071）：建单前先在收款尝试表占位（{@link CollectionAttempts#begin}，单号即尝试号），与终端收款同一个
 * 占用键——有终端收款进行中不能出码；换码时旧的一笔记 REPLACED（Q1）。near-pay 明确拒绝置 FAILED（换码时旧的改回待付），
 * 结果不明置 UNKNOWN 交合并对账。
 */
@Service
public class StoreOrderCollectionService {

    static final Set<String> PRESENT = Set.of("QR", "LINK");
    private static final String TENANT = "MAIN";

    /** @param splitShareNo 按份收款时的分帐份额编号（餐饮点餐 M9 步骤 6），空 = 收整单剩余 */
    public record Create(String storeOrderNo, String presentAs, String requestKey, Long amountMinor, Integer expireMinutes,
                         String splitShareNo) {
        public Create(String storeOrderNo, String presentAs, String requestKey, Long amountMinor, Integer expireMinutes) {
            this(storeOrderNo, presentAs, requestKey, amountMinor, expireMinutes, null);
        }
    }

    private final TradeMappers.SubOrderMapper subOrders;
    private final StoreOrderSettlementService settlements;
    private final ObjectProvider<CollectionAttempts> attempts;
    private final BizPaymentAppService pay;
    private final CashSteps cashSteps;
    private final Clock clock;

    @Autowired
    public StoreOrderCollectionService(TradeMappers.SubOrderMapper subOrders, StoreOrderSettlementService settlements,
                                       ObjectProvider<CollectionAttempts> attempts, BizPaymentAppService pay,
                                       CashSteps cashSteps) {
        this(subOrders, settlements, attempts, pay, cashSteps, Clock.systemUTC());
    }

    StoreOrderCollectionService(TradeMappers.SubOrderMapper subOrders, StoreOrderSettlementService settlements,
                                ObjectProvider<CollectionAttempts> attempts, BizPaymentAppService pay,
                                CashSteps cashSteps, Clock clock) {
        this.subOrders = subOrders;
        this.settlements = settlements;
        this.attempts = attempts;
        this.pay = pay;
        this.cashSteps = cashSteps;
        this.clock = clock;
    }

    /** 按份收款（餐饮点餐 M9 步骤 6）：没装分帐服务时带份额编号的请求一律拒 */
    private ObjectProvider<StoreOrderSplitService> splits;

    @Autowired(required = false)
    public void setSplits(ObjectProvider<StoreOrderSplitService> splits) {
        this.splits = splits;
    }

    /** 「＋收款」先建订单要的：建单、门店币种。没装时为空，「＋收款」照旧只建支付单 */
    private ai.neargo.shop.trade.service.StoreOrderService orders;
    private PaymentCollectionFactsPort stores;
    private MarketPort markets;

    @Autowired
    public void setQuickPay(ObjectProvider<ai.neargo.shop.trade.service.StoreOrderService> orders,
            ObjectProvider<PaymentCollectionFactsPort> stores,
            ObjectProvider<MarketPort> markets) {
        this.orders = orders.getIfAvailable();
        this.stores = stores.getIfAvailable();
        this.markets = markets.getIfAvailable();
    }

    /**
     * 一次出码的结果：near-pay 的 {@code CollectView} 各项，加订单号、收款尝试号、入口与状态。没有订单的旧式收款后四项为空。
     */
    public record Collection(String payOrderNo, String token, long expireAt, String checkoutUrl, Long amountMinor,
                             String currency, String subject, String storeName, String storeOrderNo, String attemptNo,
                             String entry, String status) {
        static Collection of(CollectView v, String storeOrderNo, String attemptNo, String entry) {
            return new Collection(v.payOrderNo(), v.token(), v.expireAt(), v.checkoutUrl(), v.amountMinor(), v.currency(),
                    v.subject(), v.storeName(), storeOrderNo, attemptNo, entry, attemptNo == null ? null : "PENDING");
        }
    }

    /** @param bizNo 已有的门店订单号，空 = 新收一笔；{@code presentAs} 空 = 付款链接（旧版端不传） */
    public record QuickCollect(Long amountMinor, String subject, Integer expireMinutes, String bizNo, String presentAs,
                               String requestKey) { }

    /**
     * 「＋收款」（订单领域 C4、A6）：没带订单号先建一张快捷支付单再出码；带的是本店门店订单号就收那张单。开票时机沿用门店设置。
     * 顾客自己填金额的、带别的业务单号的、沙箱试卖门店照旧只建支付单。同一 {@code requestKey} 重送回同一张单、同一笔收款。
     */
    public Collection collect(String merchantNo, String storeNo, String operatorNo, QuickCollect c) {
        String presentAs = c.presentAs() == null ? "LINK" : c.presentAs();
        boolean named = c.bizNo() != null && !c.bizNo().isBlank();
        String storeOrderNo = named ? storeOrderNo(merchantNo, storeNo, c.bizNo()) : null;
        if (orders == null || stores == null || markets == null || pay.sandboxStore(storeNo)
                || c.amountMinor() == null || named && storeOrderNo == null) {
            return Collection.of(pay.collect(storeNo, c.amountMinor(), c.subject(), c.expireMinutes(), c.bizNo(),
                    c.presentAs(), c.requestKey()), null, null, null);
        }
        if (!PRESENT.contains(presentAs) || c.amountMinor() <= 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        String key = c.requestKey() != null ? c.requestKey() : java.util.UUID.randomUUID().toString();
        if (storeOrderNo == null) {
            storeOrderNo = quickOrder(merchantNo, storeNo, operatorNo, c.amountMinor(), c.subject(), key).storeOrderNo();
        }
        return collection(merchantNo, storeNo, operatorNo,
                new Create(storeOrderNo, presentAs, key, c.amountMinor(), c.expireMinutes()), c.subject());
    }

    /** 商户会话的 SELF 是店员，非订单买家。与 StoreOrderServiceImpl.get 一样，仅按已授权主体和门店查本单。 */
    private OrdSubOrder collectableOrder(String merchantNo, String storeNo, String orderNo) {
        if (merchantNo == null || merchantNo.isBlank() || storeNo == null || storeNo.isBlank()
                || orderNo == null || orderNo.isBlank()) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        OrdSubOrder sub = DataScopeContext.executeWithoutScope(() -> subOrders.selectOne(new QueryWrapper<OrdSubOrder>()
                .eq("tenant_no", TENANT).eq("entity_no", merchantNo).eq("store_no", storeNo)
                .eq("store_order_no", orderNo).apply(StoreOrderGate.COUNTER_KNOWN)));
        if (sub != null && StoreOrderGate.historicalManual(sub) && !StoreOrderGate.counter(sub))
            throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (sub != null && StoreOrderGate.billed(sub)) {
            throw BizException.of(StoreOrderGate.awaitingBill(sub) ? ErrorCode.STORE_ORDER_COLLECT_ON_BILL
                    : ErrorCode.STORE_ORDER_STATE_INVALID);
        }
        return sub;
    }

    private String storeOrderNo(String merchantNo, String storeNo, String bizNo) {
        OrdSubOrder sub = collectableOrder(merchantNo, storeNo, bizNo);
        return sub == null ? null : sub.getStoreOrderNo();
    }

    /** 建快捷支付单；同一 {@code key} 回同一张 */
    ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView quickOrder(String merchantNo, String storeNo,
            String operatorNo, long amountMinor, String remark, String key) {
        String currency = stores.storeByNo(storeNo).flatMap(s -> markets.find(s.market()))
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND)).currency();
        if (!cashSteps.onStep(amountMinor, currency)) throw BizException.of(ErrorCode.BAD_REQUEST);
        String subject = remark == null || remark.isBlank() ? null : remark.strip();
        String clientOrderNo = CollectionNumbers.of("QP", storeNo, key);
        return orders.create(
                new ai.neargo.shop.trade.service.StoreOrderService.Scope(merchantNo, storeNo, operatorNo, false, false),
                new ai.neargo.shop.trade.service.StoreOrderService.CreateCmd(clientOrderNo, clientOrderNo, "POS", currency,
                        java.util.List.of(new ai.neargo.shop.trade.service.StoreOrderService.LineCmd("CUSTOM", null, 1,
                                amountMinor, null, null, null)),
                        java.util.List.of(), null, null, null, null, null,
                        new ai.neargo.shop.trade.service.StoreOrderService.Source(null, null,
                                ai.neargo.shop.trade.service.StoreOrderService.KIND_QUICK_PAY), subject));
    }

    /** 占位行的过期时间（建成后换成 near-pay 给的）：只用来放开一直没确认的占位，宁长勿短 */
    static final Duration PLACEHOLDER_EXPIRY = Duration.ofDays(1);

    public CollectView create(String merchantNo, String storeNo, Create c) {
        return create(merchantNo, storeNo, null, c);
    }

    /** @param operatorNo 发起的员工（记在收款尝试上，可空） */
    public CollectView create(String merchantNo, String storeNo, String operatorNo, Create c) {
        var r = collection(merchantNo, storeNo, operatorNo, c, null);
        return new CollectView(r.payOrderNo(), r.token(), r.expireAt(), r.checkoutUrl(), r.amountMinor(), r.currency(),
                r.subject(), r.storeName());
    }

    /** 没有店员在场时记在收款尝试发起人上（行业代顾客要链接） */
    static final String UNATTENDED = ai.neargo.shop.trade.service.CollectionEntry.UNATTENDED;

    /**
     * 没有店员在场的付款链接（行业代顾客要，如美业 H5 预约线上付；TDD-美业结账改走零售门店订单 R4）：能不能收、收多少、
     * 收款尝试占位同 {@link #collection}，只是照立牌收款不向 near-pay 传操作员（顾客会话里的 userNo 不是店员），收款尝试记
     * {@link #UNATTENDED}。按订单的主体、门店直接查，不走调用方会话的数据域。
     */
    public Collection unattendedLink(String merchantNo, String storeNo, String storeOrderNo, String requestKey,
                                     Integer expireMinutes) {
        return DataScopeContext.executeWithoutScope(() -> attempt(merchantNo, storeNo, UNATTENDED,
                new Create(storeOrderNo, ai.neargo.shop.trade.service.CollectionEntry.LINK, requestKey, null, expireMinutes),
                (due, outOrderNo) -> pay.collectStoreOrderUnattended(storeNo, due, storeOrderNo, expireMinutes, outOrderNo,
                        null)));
    }

    /** 向 near-pay 建收款单：应收金额、收款单号由这里算好给出 */
    interface PayCall {
        CollectView collect(long due, String outOrderNo);
    }

    /** @param subject 付款页上显示的收款说明，空 = 店名 */
    public Collection collection(String merchantNo, String storeNo, String operatorNo, Create c, String subject) {
        if (c.presentAs() == null || !PRESENT.contains(c.presentAs())) throw BizException.of(ErrorCode.BAD_REQUEST);
        return attempt(merchantNo, storeNo, operatorNo, c, (due, outOrderNo) -> pay.collectStoreOrder(storeNo, due,
                c.storeOrderNo(), c.presentAs(), c.expireMinutes(), outOrderNo, subject));
    }

    Collection attempt(String merchantNo, String storeNo, String operatorNo, Create c, PayCall call) {
        OrdSubOrder sub = collectableOrder(merchantNo, storeNo, c.storeOrderNo());
        if (sub == null) throw BizException.of(ErrorCode.NOT_FOUND);
        String outOrderNo = outOrderNo(storeNo, sub.getStoreOrderNo(), c.requestKey());
        CollectionAttempts local = attempts.getIfAvailable();
        if (c.splitShareNo() != null && local != null) {
            // 这一份已收成后同一请求重送：回那一笔，不再出码（令牌只在当时给过一次）
            var done = local.collected(outOrderNo, sub.getStoreOrderNo(), c.splitShareNo());
            if (done.isPresent()) {
                var d = done.get();
                return new Collection(d.payOrderNo(), null, d.expireAt().toEpochMilli(), null, d.amountMinor(),
                        d.currency(), null, null, sub.getStoreOrderNo(), outOrderNo, d.entry(), "SUCCEEDED");
            }
        }
        if (!OrdSubOrder.WAIT_PAY.equals(sub.getStatus())) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        long due = sub.getPayAmount() - settlements.paidMinor(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                sub.getCurrency());
        if (due <= 0) throw BizException.of(ErrorCode.STORE_ORDER_STATE_INVALID);
        if (c.splitShareNo() != null) {
            var split = splits == null ? null : splits.getIfAvailable();
            if (split == null) throw BizException.of(ErrorCode.BAD_REQUEST);
            due = Math.min(due, split.shareDue(sub.getEntityNo(), sub.getStoreNo(), sub.getStoreOrderNo(),
                    c.splitShareNo()));
        }
        if (c.amountMinor() != null && c.amountMinor() != due) throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        // near-pay 对 TWD 只收整数元（G4）
        if (!cashSteps.onStep(due, sub.getCurrency())) throw BizException.of(ErrorCode.BAD_REQUEST);
        String entry = ai.neargo.shop.trade.service.CollectionEntry.ofPresentAs(c.presentAs());
        if (local == null) {
            return Collection.of(call.collect(due, outOrderNo), sub.getStoreOrderNo(), outOrderNo, entry);
        }
        Instant placeholder = clock.instant().plus(PLACEHOLDER_EXPIRY);
        CollectionAttempts.Begun begun = c.splitShareNo() == null
                ? local.begin(sub.getEntityNo(), storeNo, sub.getStoreOrderNo(), c.presentAs(), outOrderNo, due,
                        sub.getCurrency(), placeholder, operatorNo)
                : local.begin(sub.getEntityNo(), storeNo, sub.getStoreOrderNo(), c.presentAs(), outOrderNo, due,
                        sub.getCurrency(), placeholder, operatorNo, c.splitShareNo());
        CollectView view;
        try {
            view = call.collect(due, outOrderNo);
        } catch (BizException rejected) {
            local.rejected(begun, rejected.errorCode().name());
            throw rejected;
        } catch (RuntimeException unknown) {
            local.unknown(outOrderNo);
            throw unknown;
        }
        local.created(outOrderNo, view.payOrderNo(), Instant.ofEpochMilli(view.expireAt()));
        return Collection.of(view, sub.getStoreOrderNo(), outOrderNo, entry);
    }

    /** {@code SOC} 收款单号（{@link CollectionNumbers}）：门店｜门店订单号｜请求键 */
    static String outOrderNo(String storeNo, String storeOrderNo, String requestKey) {
        return CollectionNumbers.of(CollectionNumbers.STORE_ORDER, storeNo, storeOrderNo, requestKey);
    }
}
