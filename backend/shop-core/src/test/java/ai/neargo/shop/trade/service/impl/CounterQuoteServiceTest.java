package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.trade.entity.OrdPriceQuote;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper;
import ai.neargo.shop.trade.policy.PriceQuoteStatus;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.HoldCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.LineCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.ManualCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderLine;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteView;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Quoted;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

/**
 * 柜台试算与带报价号建单（TDD-零售柜台服务端算价 §5）：优惠按「门店现价 → 活动 → 券 → 人工」的顺序由服务端算；
 * 建单的金额只取库里的报价，端上送来的行只用来核对。
 */
class CounterQuoteServiceTest {
    static final Scope CASHIER = new Scope("E1", "S1", "U1", false, false);
    static final Scope MANAGER = new Scope("E1", "S1", "U2", true, false);

    private final PriceQuoteMapper quotes = mock(PriceQuoteMapper.class);
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final SaleRestrictionPort restrictions = mock(SaleRestrictionPort.class);
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final PosSaleMemberPort members = mock(PosSaleMemberPort.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final StoreOrderService orders = mock(StoreOrderService.class);
    private final PosHoldService holds = mock(PosHoldService.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final Map<String, Long> prices = new HashMap<>(Map.of("SKU-A", 2500L, "SKU-X", 600L));
    private CounterQuoteService service;
    private OrdPriceQuote saved;

    @BeforeEach
    void wire() {
        service = new CounterQuoteServiceImpl(quotes, goods, restrictions,
                new OrderBenefitPortImpl(activities, coupons, CashStepsFixture.taiwan(),
                        mock(ai.neargo.shop.spi.member.MemberQueryPort.class)), members, orders, holds,
                JsonMapper.builder().build(), CashStepsFixture.taiwan(), tx, 300);
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> {
            var out = new HashMap<String, SkuSnapshot>();
            for (String no : a.<List<String>>getArgument(0)) {
                if (prices.containsKey(no)) out.put(no, new SkuSnapshot(no, "G-" + no, "E1", "品名 " + no, null, null,
                        "RETAIL", "C1", prices.get(no), 10, true, new ArrayList<>(), null, null, null, null, null, "S1"));
            }
            return out;
        });
        when(quotes.insert(any(OrdPriceQuote.class))).thenAnswer(a -> {
            saved = a.getArgument(0);
            return 1;
        });
        // 建单读回的就是试算时存下的那一张
        when(quotes.selectOne(any())).thenAnswer(a -> saved);
        when(members.requireUser("MAIN", "E1", "S1", "M1")).thenReturn("USER-1");
    }

    private static LineCmd sku(String skuNo, int qty) {
        return new LineCmd("SKU", skuNo, qty, null, null, null, null);
    }

    private static QuoteCmd cart(String memberNo, String mode, List<String> activityNos, String couponNo,
            ManualCmd manual, LineCmd... lines) {
        return new QuoteCmd("C-1", "TWD", List.of(lines), memberNo, mode, activityNos, couponNo, manual);
    }

    private static QuoteCmd in(String currency, QuoteCmd c) {
        return new QuoteCmd(c.clientOrderNo(), currency, c.lines(), c.memberNo(), c.activityMode(), c.activityNos(),
                c.couponNo(), c.manual());
    }

    private static OrderCmd order(QuoteView quote, String clientOrderNo, OrderLine... lines) {
        return new OrderCmd("KEY-1", quote.quoteNo(), quote.confirmationDigest(), clientOrderNo, List.of(lines),
                null, null, null, null);
    }

    private static void assertCode(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void quotesStorePriceActivityCouponAndManualInOrder() {
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("A1", "A2"));
        // A1 单品活动只减 SKU-A；A2 整单活动只在没被 A1 减过的行上算
        when(activities.evaluate(eq("MAIN"), eq("E1"), eq("S1"), eq("USER-1"), eq("CNY"), eq("A1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A1", "第二件折", 1000, new long[] {1000, 0}, false));
        when(activities.evaluate(eq("MAIN"), eq("E1"), eq("S1"), eq("USER-1"), eq("CNY"), eq("A2"), anyList()))
                .thenAnswer(a -> {
                    List<OrderActivityService.Line> seen = a.getArgument(6);
                    boolean yielded = seen.get(0).quantity() == 0;
                    return yielded ? new OrderActivityService.Offer("A2", "滿額折", 60, new long[] {0, 600}, true)
                            : new OrderActivityService.Offer("A2", "滿額折", 560, new long[] {5000, 600}, true);
                });
        var bases = ArgumentCaptor.forClass(List.class);
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), bases.capture())).thenReturn(new CouponPort.Allocation(
                500, true, List.of(new CouponPort.MerchantDiscount("E1", 500, "S1")), "五百券"));

        var quote = service.create(MANAGER, in("CNY", cart("M1", null, null, "CP-1",
                new ManualCmd("PERCENT", null, 9000, "店長折扣"), sku("SKU-A", 2), sku("SKU-X", 1))));

        // 商品 5600 → 活动 1000 + 60 → 券在 4540 上减 500 → 九折在 4040 上减 404 → 应收 3636
        assertThat(((CouponPort.MerchantAmount) bases.getValue().getFirst()).goodsAmount()).isEqualTo(4540);
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(5600, 1964, 3636));
        assertThat(quote.discounts()).extracting(d -> d.kind() + ":" + d.refNo() + ":" + d.amountMinor())
                .containsExactly("ACTIVITY:A1:1000", "ACTIVITY:A2:60", "COUPON:CP-1:500", "MANUAL:null:404");
        assertThat(quote.lines()).extracting(l -> l.payableMinor()).containsExactly(3204L, 432L);
        assertThat(quote.lines()).extracting(l -> l.listPriceMinor()).containsExactly(2500L, 600L);
        assertThat(quote.unavailable()).isEmpty();
        assertThat(quote.status()).isEqualTo(PriceQuoteStatus.READY);
        assertThat(saved.getSourceType()).isEqualTo(CounterQuoteService.SOURCE_TYPE);
        assertThat(saved.getSourceNo()).isEqualTo("C-1");
        assertThat(saved.getStatus()).isEqualTo(PriceQuoteStatus.ACTIVE);
        assertThat(List.of(saved.getGoodsMinor(), saved.getActivityDiscountMinor(), saved.getCouponDiscountMinor(),
                saved.getManualDiscountMinor(), saved.getReceivableMinor())).containsExactly(5600L, 1060L, 500L, 404L, 3636L);
        // 试算只读：不扣活动、不占券
        verify(activities, never()).apply(any(), any(), any(), any(), any(), any(), any(), any(), any(Long.class), any());
        verify(coupons, never()).markUsed(any(), any(), any(), any());
    }

    @Test
    void chosenActivityOrCouponThatDoesNotApplyFailsTheQuoteInsteadOfPricingWithoutIt() {
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A9"), anyList())).thenReturn(null);
        when(coupons.allocate(any(), eq("CP-9"), anyList()))
                .thenThrow(BizException.of(ErrorCode.COUPON_NOT_APPLICABLE));
        // 平台出资的券柜台不收
        when(coupons.allocate(any(), eq("CP-PLATFORM"), anyList())).thenReturn(new CouponPort.Allocation(
                100, false, List.of(new CouponPort.MerchantDiscount("E1", 100, "S1")), "平台券"));

        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, () -> service.create(CASHIER,
                cart("M1", "EXPLICIT", List.of("A9"), null, null, sku("SKU-A", 1))));
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> service.create(CASHIER,
                cart("M1", "NONE", null, "CP-9", null, sku("SKU-A", 1))));
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> service.create(CASHIER,
                cart("M1", "NONE", null, "CP-PLATFORM", null, sku("SKU-A", 1))));
        assertCode(ErrorCode.BAD_REQUEST, () -> service.create(CASHIER,
                cart(null, "NONE", null, "CP-9", null, sku("SKU-A", 1))));
        verify(quotes, never()).insert(any(OrdPriceQuote.class));
        verify(activities, never()).running(any(), any(), any());
    }

    @Test
    void autoModeTakesTheBestOrderOfferAndListsTheOnesItLeftOut() {
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("A1", "A2", "A3"));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A1", "滿千折一百", 100, new long[] {2500}, true));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A2"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A2", "滿千折三百", 300, new long[] {2500}, true));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A3"), anyList())).thenReturn(null);

        var quote = service.create(CASHIER, cart(null, null, null, null, null, sku("SKU-A", 1)));

        assertThat(quote.discounts()).extracting(d -> d.refNo() + ":" + d.amountMinor()).containsExactly("A2:300");
        assertThat(quote.unavailable()).extracting(u -> u.kind() + ":" + u.refNo() + ":" + u.reason())
                .containsExactly("ACTIVITY:A1:EXCLUSIVE");
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(2500, 300, 2200));
    }

    @Test
    void repriceAndManualDiscountNeedThePermission() {
        var cheaper = new LineCmd("SKU", "SKU-A", 1, 2000L, null, null, null);
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> service.create(CASHIER, cart(null, "NONE", null, null, null, cheaper)));
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> service.create(CASHIER, cart(null, "NONE", null, null,
                new ManualCmd("AMOUNT", 100L, null, null), sku("SKU-A", 1))));

        var quote = service.create(MANAGER, cart(null, "NONE", null, null, new ManualCmd("AMOUNT", 100L, null, "熟客"),
                cheaper));

        assertThat(quote.lines().getFirst().unitPriceMinor()).isEqualTo(2000);
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(2000, 100, 1900));
        assertCode(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> service.create(MANAGER, cart(null, "NONE", null, null,
                new ManualCmd("AMOUNT", 2001L, null, null), cheaper)));
    }

    /**
     * 现状：有改价权限就能把整单减到 0 元，没有限额、也不用审批（TDD-试算与报价统一 Q8）。
     * 限额怎么判在 {@code ManualPriceLimit}，柜台接上以后这条改成要审批或不允许。
     */
    @Test
    void whoeverMayRepriceCanStillReduceTheWholeOrderToZero() {
        for (var manual : List.of(new ManualCmd("AMOUNT", 2500L, null, null), new ManualCmd("PERCENT", null, 0, null))) {
            var quote = service.create(MANAGER, cart(null, "NONE", null, null, manual, sku("SKU-A", 1)));
            assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(2500, 2500, 0));
        }
    }

    @Test
    void quotedOrderCarriesTheServerSideDiscountsAndCouponToTheOrderTrunk() {
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("A1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A1", "滿額折", 300, new long[] {5000}, true));
        when(coupons.allocate(any(), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(
                200, true, List.of(new CouponPort.MerchantDiscount("E1", 200, "S1")), "兩百券"));
        var quote = service.create(MANAGER, cart("M1", "EXPLICIT", List.of("A1"), "CP-1",
                new ManualCmd("AMOUNT", 100L, null, "熟客"), sku("SKU-A", 2)));

        service.createOrder(MANAGER, order(quote, "C-1", new OrderLine("SKU", "SKU-A", 2, 2500)));

        var sent = ArgumentCaptor.forClass(CreateCmd.class);
        verify(orders).create(eq(MANAGER), sent.capture());
        assertThat(sent.getValue().adjustments()).containsExactly(
                new AdjustmentCmd("ACTIVITY", "滿額折", -300, "A1"), new AdjustmentCmd("COUPON", "兩百券", -200),
                new AdjustmentCmd("DISCOUNT", "熟客", -100));
        assertThat(sent.getValue().quoted()).isEqualTo(new Quoted(quote.quoteNo(), "CP-1"));
        assertThat(sent.getValue().memberNo()).isEqualTo("M1");
        assertThat(sent.getValue().activityFactsVersion()).isEqualTo(1);
        assertThat(sent.getValue().lines()).extracting(l -> l.skuNo() + "x" + l.quantity() + "@" + l.unitPriceMinor())
                .containsExactly("SKU-Ax2@2500");
    }

    @Test
    void foreignStoreQuoteIsNotFound() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));
        saved = null;   // 按本店条件查不到：别店的报价号

        assertCode(ErrorCode.NOT_FOUND, () -> service.createOrder(CASHIER,
                order(quote, "C-1", new OrderLine("SKU", "SKU-A", 1, 2500))));
        assertCode(ErrorCode.NOT_FOUND, () -> service.get(CASHIER, quote.quoteNo()));
    }

    @Test
    void otherClientOrderNoIsConflict() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));

        assertCode(ErrorCode.CONFLICT, () -> service.createOrder(CASHIER,
                order(quote, "C-2", new OrderLine("SKU", "SKU-A", 1, 2500))));
        verify(orders, never()).create(any(), any());
    }

    @Test
    void expiredSupersededOrTamperedQuoteIsStale() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));
        var line = new OrderLine("SKU", "SKU-A", 1, 2500);

        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER, new OrderCmd("KEY-1",
                quote.quoteNo(), "0".repeat(64), "C-1", List.of(line), null, null, null, null)));
        saved.setStatus(PriceQuoteStatus.SUPERSEDED);
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER, order(quote, "C-1", line)));
        saved.setStatus(PriceQuoteStatus.ACTIVE);
        saved.setExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1));
        // 摘要含有效期：按库里的过期时刻重算也对得上，仍因过期被拒
        var expired = service.get(CASHIER, quote.quoteNo());
        assertThat(expired.status()).isEqualTo(PriceQuoteStatus.EXPIRED);
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER, order(expired, "C-1", line)));
        verify(orders, never()).create(any(), any());
    }

    @Test
    void changedLinesAreStale() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1), sku("SKU-X", 1)));
        var a = new OrderLine("SKU", "SKU-A", 1, 2500);
        var x = new OrderLine("SKU", "SKU-X", 1, 600);

        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER, order(quote, "C-1", a)));
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER, order(quote, "C-1", x, a)));
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER,
                order(quote, "C-1", new OrderLine("SKU", "SKU-A", 2, 2500), x)));
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> service.createOrder(CASHIER,
                order(quote, "C-1", new OrderLine("SKU", "SKU-A", 1, 2400), x)));
        verify(orders, never()).create(any(), any());
    }

    @Test
    void changedStorePriceIsRejected() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));
        prices.put("SKU-A", 2600L);

        assertCode(ErrorCode.PRICE_CHANGED, () -> service.createOrder(CASHIER,
                order(quote, "C-1", new OrderLine("SKU", "SKU-A", 1, 2500))));
        verify(orders, never()).create(any(), any());
    }

    @Test
    void consumedQuoteReturnsTheOrderItMade() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));
        saved.setStatus(PriceQuoteStatus.CONSUMED);
        saved.setRetainedRef("OS-1");

        service.createOrder(CASHIER, order(quote, "C-1", new OrderLine("SKU", "SKU-A", 1, 2500)));

        verify(orders).get(CASHIER, "OS-1");
        verify(orders, never()).create(any(), any());
        assertThat(service.get(CASHIER, quote.quoteNo()).storeOrderNo()).isEqualTo("OS-1");
    }

    @Test
    void holdQuoteTakesTheHeldLinesAndOrdersThroughTheHold() {
        var claim = new PosHoldService.Claim("H1", "hash");
        when(holds.claimed(new PosHoldService.Counter("E1", "S1", "U1"), "H1", "token", "TWD")).thenReturn(
                new PosHoldService.Claimed(claim, List.of(new PosHoldService.Line("SKU-A", "舊名", 2, 2400))));
        var quote = service.create(CASHIER, new QuoteCmd("C-1", "TWD", null, null, "NONE", null, null, null,
                new HoldCmd("H1", "token")));
        assertThat(quote.totals().receivableMinor()).isEqualTo(5000);
        var line = new OrderLine("SKU", "SKU-A", 2, 2500);

        // 「保留原单，另开新单」不会来自挂单
        assertCode(ErrorCode.BAD_REQUEST, () -> service.createOrder(CASHIER, new OrderCmd("K", quote.quoteNo(),
                quote.confirmationDigest(), "C-1", List.of(line), null, null, "OS-OLD", null)));
        service.createOrder(CASHIER, order(quote, "C-1", line));
        verify(holds).order(eq(CASHIER), eq(claim), any(CreateCmd.class));
        verify(orders, never()).create(any(), any());
    }

    /** 卖不了的问建单时那一处，原样抛出；没有报价落库，也不去算优惠（TDD-收银读端补字段与小修 §2.9） */
    @Test
    void unsellableItemsRefuseTheQuoteAndNothingIsStored() {
        var refusal = BizException.of(ErrorCode.GOODS_SALE_PAUSED, "品名 SKU-A");
        doThrow(refusal).when(restrictions).requireSellable("S1", List.of(
                new SaleRestrictionPort.Line("SKU-A", "品名 SKU-A", 2), new SaleRestrictionPort.Line("SKU-A", "品名 SKU-A", 1)));
        assertThatThrownBy(() -> service.create(CASHIER, cart(null, null, null, null, null, sku("SKU-A", 2),
                new LineCmd("CUSTOM", null, 1, 100L, "手输", null, null), sku("SKU-A", 1)))).isSameAs(refusal);

        when(holds.claimed(any(), eq("H1"), eq("token"), eq("TWD"))).thenReturn(new PosHoldService.Claimed(
                new PosHoldService.Claim("H1", "hash"), List.of(new PosHoldService.Line("SKU-A", "舊名", 2, 2400),
                        new PosHoldService.Line("SKU-A", "舊名", 1, 2400))));
        assertThatThrownBy(() -> service.create(CASHIER, new QuoteCmd("C-1", "TWD", null, null, "NONE", null, null,
                null, new HoldCmd("H1", "token")))).isSameAs(refusal);
        verify(quotes, never()).insert(any(OrdPriceQuote.class));
        verify(activities, never()).running(any(), any(), any());
    }

    /** 建单成了、回应没收到、报价又过期：同一单号再试算不能被自己那一单占掉的限量挡住，否则收银员拿不回那一单 */
    @Test
    void aClientOrderNoThatAlreadyBecameAnOrderIsNotRefusedByItsOwnSale() {
        doThrow(BizException.of(ErrorCode.GOODS_SALE_LIMIT_SHORT, "品名 SKU-A", 0)).when(restrictions)
                .requireSellable(any(), anyList());
        when(quotes.selectCount(any())).thenReturn(1L);
        assertThat(service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1))).totals()
                .receivableMinor()).isEqualTo(2500);
        verify(restrictions, never()).requireSellable(any(), anyList());
    }

    @Test
    void quoteStoredBeforeHoldsExistedStillReads() {
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));
        saved.setResultSnapshot(saved.getResultSnapshot().replace(",\"hold\":null", "")
                .replace(",\"heldUnitPriceMinor\":null", ""));
        assertThat(saved.getResultSnapshot()).doesNotContain("hold").doesNotContain("held");
        var read = service.get(CASHIER, quote.quoteNo());
        assertThat(read.lines()).isEqualTo(quote.lines());
        assertThat(read.holdNo()).isNull();
    }

    // ------------------------------------------------------------------ 进位（TDD-试算与报价统一 §3.1）

    /** 有角分的币种一分不变：数取自改动前（v2@56f860fa89）。人工按比例仍是应付四舍五入到分 */
    @Test
    void currenciesWithCentsKeepTheirAmounts() {
        prices.put("SKU-A", 999L);
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("A1"));
        when(activities.evaluate(any(), any(), any(), any(), eq("CNY"), eq("A1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A1", "滿額折", 333, new long[] {999, 600}, true));
        when(coupons.allocate(any(), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(
                155, true, List.of(new CouponPort.MerchantDiscount("E1", 155, "S1")), "九折券"));

        var quote = service.create(MANAGER, in("CNY", cart("M1", null, null, "CP-1",
                new ManualCmd("PERCENT", null, 9500, "熟客"), sku("SKU-A", 1), sku("SKU-X", 1))));

        assertThat(quote.discounts()).extracting(d -> d.amountMinor()).containsExactly(333L, 155L, 56L);
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(1599, 544, 1055));
        assertThat(quote.lines()).extracting(l -> l.payableMinor()).containsExactly(659L, 396L);
    }

    /** NT$99 打 95 折：该减 4.95 元，减 4 元 */
    @Test
    void taiwanDiscountsLandOnWholeDollars() {
        prices.put("SKU-A", 9900L);
        var quote = service.create(MANAGER, cart(null, "NONE", null, null, new ManualCmd("PERCENT", null, 9500, "熟客"),
                sku("SKU-A", 1)));
        assertThat(quote.totals().receivableMinor()).isEqualTo(9500);
    }

    /** 该减 0.999 元：先四舍五入到分再取整会变成减 1 元 */
    @Test
    void taiwanPercentDoesNotRoundUpToTheNextDollar() {
        prices.put("SKU-A", 3000L);
        var quote = service.create(MANAGER, cart(null, "NONE", null, null, new ManualCmd("PERCENT", null, 9667, "熟客"),
                sku("SKU-A", 1)));
        assertThat(quote.discounts()).isEmpty();
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(3000, 0, 3000));
    }

    /** 满减、券、人工折扣叠加：每一项、每一行都是整元，合起来一分不差 */
    @Test
    void taiwanStackedDiscountsAreWholeDollarsOnEveryLine() {
        prices.put("SKU-A", 9900L);
        prices.put("SKU-X", 5500L);
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("A1"));
        when(activities.evaluate(any(), any(), any(), any(), eq("TWD"), eq("A1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("A1", "滿額折", 1000, new long[] {19800, 5500}, true));
        // 九五折券按 243 元算，营销给的是减 12.15 元
        when(coupons.allocate(any(), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(
                1215, true, List.of(new CouponPort.MerchantDiscount("E1", 1215, "S1")), "九五折券"));

        var quote = service.create(MANAGER, cart("M1", null, null, "CP-1", new ManualCmd("PERCENT", null, 9500, "熟客"),
                sku("SKU-A", 2), sku("SKU-X", 1)));

        // 商品 253 元 → 满减 10 → 券 12 → 剩 231 元打 95 折减 11（该减 11.55）→ 应收 220 元
        assertThat(quote.discounts()).extracting(d -> d.amountMinor()).containsExactly(1000L, 1200L, 1100L);
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(25300, 3300, 22000));
        // 活动摊 8、2 元，剩 190、53 元；应收 220 元按它摊
        assertThat(quote.lines()).extracting(l -> l.payableMinor()).containsExactly(17200L, 4800L);
        assertThat(saved.getCouponDiscountMinor()).isEqualTo(1200);
    }

    /** 不到一元的券等于用不上，不收一张减 0 元的券 */
    @Test
    void taiwanCouponBelowADollarDoesNotApply() {
        when(coupons.allocate(any(), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(
                95, true, List.of(new CouponPort.MerchantDiscount("E1", 95, "S1")), "九五折券"));
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> service.create(CASHIER,
                cart("M1", "NONE", null, "CP-1", null, sku("SKU-A", 1))));
    }

    /** 标价本身带零头：应收仍取到整元，去掉的零头记成一项，合计对得上 */
    @Test
    void anOddListPriceIsRoundedDownInTheReceivable() {
        prices.put("SKU-A", 3050L);
        var quote = service.create(CASHIER, cart(null, "NONE", null, null, null, sku("SKU-A", 1)));
        assertThat(quote.discounts()).containsExactly(
                new CounterQuoteService.DiscountView(CounterQuoteService.DISCOUNT_MANUAL, null, "取整", 50));
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(3050, 50, 3000));
        assertThat(quote.lines().getFirst().payableMinor()).isEqualTo(3000);
    }

    // ------------------------------------------------------------------ 限时特价（TDD-试算与报价统一 §6.5）

    /** SKU-A 标价 25 元，取价此刻给 {@code price}；活动本身减多少由 {@link #flashTakes} 给 */
    private void onSale(long price) {
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> {
            var out = new HashMap<String, SkuSnapshot>();
            for (String no : a.<List<String>>getArgument(0)) {
                boolean flash = "SKU-A".equals(no) && price != 2500;
                out.put(no, new SkuSnapshot(no, "G-" + no, "E1", "品名", null, null, "RETAIL", "C1",
                        flash ? price : prices.get(no), 10, true, List.of(), null, null, null, null, null, "S1",
                        flash ? "FLASH-1" : null, flash ? 2500 - price : 0));
            }
            return out;
        });
    }

    /** 会员营销给的：SKU-A 每件减 {@code perPiece}；0 是用不上（名额用完、顾客不符合） */
    private void flashTakes(long perPiece) {
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("FLASH-1"));
        when(activities.limitedPrices("MAIN", "E1", "S1")).thenReturn(List.of("FLASH-1"));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("FLASH-1"), anyList())).thenAnswer(a -> {
            long[] off = a.<List<OrderActivityService.Line>>getArgument(6).stream()
                    .mapToLong(l -> "G-SKU-A".equals(l.goodsNo()) ? perPiece * l.quantity() : 0).toArray();
            long sum = java.util.Arrays.stream(off).sum();
            return sum == 0 ? null : new OrderActivityService.Offer("FLASH-1", "限時特價", sum, off, false, "V", true);
        });
    }

    private static List<String> discounts(QuoteView quote) {
        return quote.discounts().stream().map(d -> d.refNo() + ":" + d.amountMinor()).toList();
    }

    @Test
    void aFlashPriceShowsUpAsAnActivity() {
        flashTakes(500);
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-A", new SkuSnapshot("SKU-A", "G-SKU-A", "E1", "品名",
                null, null, "RETAIL", "C1", 2000, 10, true, List.of(), null, null, null, null, null, "S1", "FLASH-1", 500)));
        var quote = service.create(CASHIER, cart(null, null, null, null, null, sku("SKU-A", 1)));
        assertThat(quote.totals().receivableMinor()).isEqualTo(2000);
        assertThat(quote.discounts()).extracting(d -> d.refNo() + ":" + d.amountMinor()).containsExactly("FLASH-1:500");
    }

    /** 行上是标价；端上送特价后的价、送标价都不算改价；不用活动时特价也在 */
    @Test
    void aTaggedLineIsQuotedFromItsListPriceWithoutThePermissionToReprice() {
        onSale(2000);
        flashTakes(500);
        for (Long sent : new Long[] {null, 2000L, 2500L}) {
            var quote = service.create(CASHIER, cart(null, "NONE", null, null, null,
                    new LineCmd("SKU", "SKU-A", 2, sent, null, null, null)));
            assertThat(quote.totals()).as("端上送 " + sent).isEqualTo(new CounterQuoteService.Totals(5000, 1000, 4000));
            var line = quote.lines().getFirst();
            assertThat(List.of(line.listPriceMinor(), line.unitPriceMinor(), line.payableMinor()))
                    .containsExactly(2500L, 2500L, 4000L);
        }
        // 改过价的行不自动给特价
        var repriced = new LineCmd("SKU", "SKU-A", 1, 2300L, null, null, null);
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> service.create(CASHIER, cart(null, "NONE", null, null, null, repriced)));
        assertThat(service.create(MANAGER, cart(null, "NONE", null, null, null, repriced)).totals().receivableMinor())
                .isEqualTo(2300);
    }

    /** 特价减过的行不再参加满减：满减只看另一行 */
    @Test
    void theOrderOfferSkipsLinesThatAlreadyHaveAFlashPrice() {
        onSale(2000);
        flashTakes(500);
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("CUT-1", "FLASH-1"));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("CUT-1"), anyList())).thenAnswer(a -> {
            long[] base = a.<List<OrderActivityService.Line>>getArgument(6).stream()
                    .mapToLong(l -> l.quantity() * l.unitPriceMinor()).toArray();
            return new OrderActivityService.Offer("CUT-1", "滿額折", 300, base, true);
        });
        var quote = service.create(CASHIER, cart(null, null, null, null, null, sku("SKU-A", 1), sku("SKU-X", 2)));
        assertThat(discounts(quote)).containsExactly("FLASH-1:500", "CUT-1:300");
        assertThat(quote.lines()).extracting(l -> l.payableMinor()).containsExactly(2000L, 900L);
    }

    /** 名额用完、限会员而顾客不是：按标价，不按取价那一刻的特价卖 */
    @Test
    void whenTheActivityDoesNotApplyTheLineIsSoldAtTheListPrice() {
        onSale(2000);
        flashTakes(0);
        var quote = service.create(CASHIER, cart(null, null, null, null, null, sku("SKU-A", 1)));
        assertThat(quote.totals()).isEqualTo(new CounterQuoteService.Totals(2500, 0, 2500));
        // 反过来：收银员自己够不上、顾客够得上，照样给
        onSale(2500);
        flashTakes(500);
        assertThat(service.create(CASHIER, cart("M1", null, null, null, null, sku("SKU-A", 1))).totals().receivableMinor())
                .isEqualTo(2000);
        verify(activities).evaluate(any(), any(), any(), eq("USER-1"), any(), eq("FLASH-1"), anyList());
    }

    /** 建单带标价、特价那一条与它减在哪几行；报价之后特价来去不算改价，标价变了才算 */
    @Test
    void theOrderCarriesTheListPriceAndTheLinesTheFlashPriceTook() {
        onSale(2000);
        flashTakes(500);
        var quote = service.create(CASHIER, cart(null, null, null, null, null, sku("SKU-X", 1), sku("SKU-A", 2)));
        var x = new OrderLine("SKU", "SKU-X", 1, 600);
        onSale(2500);
        service.createOrder(CASHIER, order(quote, "C-1", x, new OrderLine("SKU", "SKU-A", 2, 2500)));
        var sent = ArgumentCaptor.forClass(CreateCmd.class);
        verify(orders).create(eq(CASHIER), sent.capture());
        assertThat(sent.getValue().adjustments()).containsExactly(new AdjustmentCmd("ACTIVITY", "限時特價", -1000, "FLASH-1"));
        assertThat(sent.getValue().quoted()).isEqualTo(new Quoted(quote.quoteNo(), null, Map.of("FLASH-1", List.of(1)), null));

        prices.put("SKU-A", 2600L);
        assertCode(ErrorCode.PRICE_CHANGED, () -> service.createOrder(CASHIER,
                order(quote, "C-1", x, new OrderLine("SKU", "SKU-A", 2, 2500))));
    }

    /** 挂单时就是特价、现在还是：不提示「挂单后改过价」 */
    @Test
    void aHoldParkedAtTheFlashPriceDoesNotLookRepriced() {
        onSale(2000);
        flashTakes(500);
        when(holds.claimed(any(), eq("H1"), eq("token"), eq("TWD"))).thenReturn(new PosHoldService.Claimed(
                new PosHoldService.Claim("H1", "hash"), List.of(new PosHoldService.Line("SKU-A", "品名", 1, 2000))));
        var asked = new QuoteCmd("C-1", "TWD", null, null, null, null, null, null, new HoldCmd("H1", "token"));
        var line = service.create(CASHIER, asked).lines().getFirst();
        assertThat(List.of(line.heldUnitPriceMinor(), line.listPriceMinor())).containsExactly(2500L, 2500L);
        // 特价结束了：挂单时 20 元，现在标价 25 元，要提示
        onSale(2500);
        flashTakes(0);
        line = service.create(CASHIER, asked).lines().getFirst();
        assertThat(List.of(line.heldUnitPriceMinor(), line.listPriceMinor())).containsExactly(2000L, 2500L);
    }

    // ------------------------------------------------------------------ 店员改过价的行（TDD-试算与报价统一 §9 Q10）

    /** 标价 100 元、特价 90 元的 SKU-A；满 90 元减 10 元的 CUT-1 */
    private void flashTo90AndCut10() {
        prices.put("SKU-A", 10_000L);
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("CUT-1", "FLASH-1"));
        when(activities.limitedPrices("MAIN", "E1", "S1")).thenReturn(List.of("FLASH-1"));
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("FLASH-1"), anyList())).thenAnswer(a -> {
            long[] off = a.<List<OrderActivityService.Line>>getArgument(6).stream().mapToLong(l -> "G-SKU-A".equals(l.goodsNo())
                    ? Math.max(0, l.unitPriceMinor() - 9_000) * l.quantity() : 0).toArray();
            long sum = java.util.Arrays.stream(off).sum();
            return sum == 0 ? null : new OrderActivityService.Offer("FLASH-1", "限時特價", sum, off, false, "V", true);
        });
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("CUT-1"), anyList())).thenAnswer(a -> {
            long[] base = a.<List<OrderActivityService.Line>>getArgument(6).stream()
                    .mapToLong(l -> l.quantity() * l.unitPriceMinor()).toArray();
            return java.util.Arrays.stream(base).sum() < 9_000 ? null
                    : new OrderActivityService.Offer("CUT-1", "滿額折", 1_000, base, true);
        });
    }

    private static LineCmd at(String skuNo, long unitPrice) {
        return new LineCmd("SKU", skuNo, 1, unitPrice, null, null, null);
    }

    /** 改成 95 元就按 95 元卖，不在 95 元上再减特价；满减照算，这一行按 95 元进门槛 */
    @Test
    void aRepricedLineIsSoldAtThePriceTheClerkSet() {
        flashTo90AndCut10();
        var only = List.of("FLASH-1");
        when(activities.running("MAIN", "E1", "S1")).thenReturn(only);
        for (String mode : new String[] {null, "NONE"}) {
            var quote = service.create(MANAGER, cart(null, mode, null, null, null, at("SKU-A", 9_500)));
            assertThat(quote.totals()).as("活动选 " + mode).isEqualTo(new CounterQuoteService.Totals(9_500, 0, 9_500));
            assertThat(quote.unavailable()).isEmpty();
        }
        // 点名特价：它给不了改过价的行，与别的用不上一样整笔拒绝
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, () -> service.create(MANAGER,
                cart(null, "EXPLICIT", only, null, null, at("SKU-A", 9_500))));

        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("CUT-1", "FLASH-1"));
        var cut = service.create(MANAGER, cart(null, null, null, null, null, at("SKU-A", 9_500)));
        assertThat(discounts(cut)).containsExactly("CUT-1:1000");
        assertThat(cut.totals().receivableMinor()).isEqualTo(8_500);
        // 改到门槛以下就不减
        assertThat(service.create(MANAGER, cart(null, null, null, null, null, at("SKU-A", 8_900))).totals()
                .receivableMinor()).isEqualTo(8_900);
    }

    /** 同一件货两行，只改了一行的价：没改的照样有特价，满减只看改过价的那一行 */
    @Test
    void onlyTheRepricedLineLosesTheFlashPrice() {
        flashTo90AndCut10();
        var quote = service.create(MANAGER, cart(null, null, null, null, null, at("SKU-A", 9_500), sku("SKU-A", 1)));
        assertThat(discounts(quote)).containsExactly("FLASH-1:1000", "CUT-1:1000");
        assertThat(quote.lines()).extracting(l -> l.payableMinor()).containsExactly(8_500L, 9_000L);
    }
}
