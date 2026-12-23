package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.HoldCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.LineCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.ManualCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderLine;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.Source;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 按报价建的门店订单写下的报价（TDD-试算与报价统一 §6.1）：试算、建单与报价表的 SQL 都是真的，跑在内存库上；
 * 商品、活动、券、会员是替身。
 */
class StoreOrderOneQuoteTest {
    private static final Scope MANAGER = new Scope("E1", "S1", "U1", true, false);
    private static final String HOLD = "H1", TOKEN = "0123456789abcdef";

    /** 每种单一张，后面是改动前（v2@4a874fabbd）取出来的数：商品额|优惠|应收;每行 金额:实付:活动优惠 */
    enum Sale {
        PLAIN("14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0"),
        ORDER_ACTIVITY("14200|1333|12867;7500:6796:704,3300:2990:310,3400:3081:319"),
        ITEM_AND_ORDER_ACTIVITY("14200|2083|12117;7500:6750:750,3300:2643:657,3400:2724:676"),
        COUPON("14200|700|13500;7500:7130:0,3300:3137:0,3400:3233:0"),
        MANUAL("14200|710|13490;7500:7125:0,3300:3135:0,3400:3230:0"),
        MEMBER("14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0"),
        REPRICED_AND_CUSTOM("4777|101|4676;4222:4133:0,555:543:0"),
        EVERYTHING("14200|3354|10846;7500:6042:750,3300:2366:657,3400:2438:676"),
        HOLD_CLAIMED("9200|1333|7867;7500:6413:1087,1700:1454:246"),
        FOOD("10300|2366|7934;7000:5392:906,3300:2542:427"),
        BEAUTY("9100|700|8400;2500:2308:0,6600:6092:0");

        final String before;

        Sale(String before) {
            this.before = before;
        }
    }

    private final QuotedSaleTables db = new QuotedSaleTables();
    private final Activities activities = new Activities();
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final PosSaleMemberPort members = mock(PosSaleMemberPort.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final PosHoldMapper holds = mock(PosHoldMapper.class);
    private final TradeStatusWriter statusWriter = mock(TradeStatusWriter.class);
    private StoreOrderServiceImpl orders;
    private CounterQuoteService counter;
    private IndustryBenefitOrderServiceImpl industry;

    @BeforeEach
    void wire() {
        var numbers = mock(DocumentNumberCoordinator.class);
        var ownership = mock(StoreOwnershipWritePort.class);
        var stock = mock(StockPort.class);
        var json = JsonMapper.builder().build();
        orders = new StoreOrderServiceImpl(mock(OrderMapper.class), db.orders, db.items, mock(InvoiceDataFillMapper.class),
                goods, mock(GoodsPricingPolicyPort.class), ownership, numbers, none(), db.tx,
                mock(StoreOrderSettlementService.class));
        orders.setStatusWriter(statusWriter);
        orders.setEvents(mock(EventPublisher.class));
        Map.of("posMembers", members, "stock", stock, "lineDelivery", mock(OrderLineDelivery.class), "posActivities",
                activities, "posFacts", db.facts, "posCoupons", coupons, "counterQuotes", db.quotes,
                "terminalPayments", none()).forEach((field, value) -> ReflectionTestUtils.setField(orders, field, value));
        var held = new PosHoldServiceImpl(holds, goods, orders, null, json);
        counter = new CounterQuoteServiceImpl(db.quotes, goods, activities, members, coupons, orders, held, json, db.tx, 300);
        industry = new IndustryBenefitOrderServiceImpl(db.quotes, goods, activities, members, coupons, orders, ownership,
                json, 300);

        var sequence = new AtomicLong();
        when(numbers.withReservation(any(), any())).thenAnswer(a -> ((Supplier<?>) a.getArgument(1)).get());
        when(numbers.takeReserved(DocumentType.TRADE_SUBORDER)).thenAnswer(a -> new ReservedDocumentNumber(
                DocumentType.TRADE_SUBORDER, LocalDate.now(), DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER,
                        LocalDate.now(), sequence.incrementAndGet())));
        when(ownership.withStoreLock(any(), any(), any(), any())).thenAnswer(a -> ((Supplier<?>) a.getArgument(3)).get());
        when(stock.lock(anyString(), anyList())).thenReturn(List.of());
        when(members.requireUser("MAIN", "E1", "S1", "M1")).thenReturn("USER-1");
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> {
            var out = new HashMap<String, SkuSnapshot>();
            a.<List<String>>getArgument(0).forEach(no -> out.put(no, sku(no)));
            return out;
        });
        when(goods.bookingSnapshot(any(), any(), any())).thenAnswer(a -> sku(a.getArgument(2)));
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(700, true,
                List.of(new CouponPort.MerchantDiscount("E1", 700, "S1")), "七元券"));
        var row = new PosHoldMapper.Row(HOLD, "digest", "TWD", 9900, "[{\"skuNo\":\"SKU-A\",\"title\":\"A\","
                + "\"quantity\":3,\"unitPriceMinor\":2400},{\"skuNo\":\"SKU-C\",\"title\":\"C\",\"quantity\":1,"
                + "\"unitPriceMinor\":1700}]", PosHoldStatus.CLAIMED, "U1", CheckoutDigests.hash(TOKEN), null, null, 1, 1);
        when(holds.lock(any(), eq(HOLD))).thenReturn(row);
        when(holds.find(any(), eq(HOLD))).thenReturn(row);
        when(holds.ordered(any(), any(), any(), any())).thenReturn(1);
    }

    private static <T> ObjectProvider<T> none() {
        @SuppressWarnings("unchecked")
        var type = (Class<T>) InvoicePort.class;
        return new StaticListableBeanFactory().getBeanProvider(type);
    }

    private static final Map<String, Long> PRICES = Map.of("SKU-A", 2500L, "SKU-B", 3300L, "SKU-C", 1700L);

    private static SkuSnapshot sku(String no) {
        return new SkuSnapshot(no, "G-" + no, "E1", "品名 " + no, null, null, GoodsTypes.NORMAL, "C1", PRICES.get(no), 10,
                true, List.of(), null, null, null, null, null, "S1");
    }

    /** ITEM-10 只减 SKU-A 一成；ORDER-13 整单减 13.33 元。与建单同一段算法：占用时金额对不上就不给用 */
    private static final class Activities implements PosActivityPort {
        final List<String> running = new ArrayList<>();
        final List<String> cancelled = new ArrayList<>();

        @Override
        public Offer evaluate(String tenant, String entity, String store, String userNo, String currency, String no,
                List<Line> lines) {
            boolean item = "ITEM-10".equals(no);
            long[] weights = lines.stream().mapToLong(l -> l.goodsNo().isEmpty() || item && !"G-SKU-A".equals(l.goodsNo())
                    ? 0 : l.quantity() * l.unitPriceMinor()).toArray();
            long base = java.util.Arrays.stream(weights).sum();
            long off = item ? base / 10 : Math.min(base, 1333);
            return off == 0 ? null : new Offer(no, "活动 " + no, off, weights, !item);
        }

        @Override
        public Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo, String userNo,
                String currency, String no, long expectedMinor, List<Line> lines) {
            var offer = evaluate(tenant, entity, store, userNo, currency, no, lines);
            assertThat(offer.amountMinor()).isEqualTo(expectedMinor);
            return new Use("USE-" + no, "V-" + no, offer.weights(), offer.orderOffer());
        }

        @Override
        public Set<String> itemOffers(String tenant, List<String> nos) {
            return nos.contains("ITEM-10") ? Set.of("ITEM-10") : Set.of();
        }

        @Override
        public void cancel(String orderNo) {
            cancelled.add(orderNo);
        }

        @Override
        public List<String> running(String tenant, String entity, String store) {
            return running;
        }
    }

    // ------------------------------------------------------------------ 建单

    /** @return 收银员确认的报价号与建成的订单号 */
    private record Placed(String quoteNo, String orderNo) {}

    private static LineCmd line(String skuNo, int qty) {
        return new LineCmd(OrdItem.LINE_SKU, skuNo, qty, null, null, null, null);
    }

    private Placed place(Sale sale) {
        var three = List.of(line("SKU-A", 3), line("SKU-B", 1), line("SKU-C", 2));
        return switch (sale) {
            case PLAIN -> counter(three, null, null, null);
            case ORDER_ACTIVITY -> counter(three, null, null, null, "ORDER-13");
            case ITEM_AND_ORDER_ACTIVITY -> counter(three, null, null, null, "ITEM-10", "ORDER-13");
            case COUPON -> counter(three, "M1", "CP-1", null);
            case MANUAL -> counter(three, null, null, new ManualCmd(CounterQuoteService.MANUAL_PERCENT, null, 9500, "熟客"));
            case MEMBER -> counter(three, "M1", null, null);
            case REPRICED_AND_CUSTOM -> counter(List.of(
                    new LineCmd(OrdItem.LINE_SKU, "SKU-A", 2, 2111L, null, null, null),
                    new LineCmd(OrdItem.LINE_CUSTOM, null, 1, 555L, "包裝", "TAXABLE", null)), null, null,
                    new ManualCmd(CounterQuoteService.MANUAL_AMOUNT, 101L, null, "抹零"));
            case EVERYTHING -> counter(three, "M1", "CP-1",
                    new ManualCmd(CounterQuoteService.MANUAL_PERCENT, null, 9500, "熟客"), "ITEM-10", "ORDER-13");
            case HOLD_CLAIMED -> {
                activities.running.add("ORDER-13");
                yield order(new QuoteCmd("C-1", "TWD", null, "M1", null, null, null, null, new HoldCmd(HOLD, TOKEN)));
            }
            case FOOD -> industry(Caller.FOOD, Fulfillments.DINE_IN, List.of(dish("SKU-A", 3, 7_000), dish("SKU-B", 1, 3_300)),
                    List.of(new AdjustmentCmd(StoreOrderService.ADJUSTMENT_DISCOUNT, "批次优惠", -333)),
                    new Benefit(null, List.of("ORDER-13"), "CP-1", null));
            case BEAUTY -> industry(Caller.BEAUTY, Fulfillments.STORE_VERIFY,
                    List.of(dish("SKU-A", 1, 2_500), dish("SKU-B", 2, 6_600)), List.of(),
                    new Benefit(null, List.of(), "CP-1", null));
        };
    }

    private Placed counter(List<LineCmd> lines, String memberNo, String couponNo, ManualCmd manual, String... running) {
        activities.running.addAll(List.of(running));
        return order(new QuoteCmd("C-1", "TWD", lines, memberNo, null, null, couponNo, manual));
    }

    private Placed order(QuoteCmd cmd) {
        var quote = counter.create(MANAGER, cmd);
        var view = counter.createOrder(MANAGER, new OrderCmd("K-1", quote.quoteNo(), quote.confirmationDigest(),
                quote.clientOrderNo(), quote.lines().stream().map(l -> new OrderLine(l.kind(), l.skuNo(), l.quantity(),
                        l.unitPriceMinor())).toList(), null, null, null, null));
        return new Placed(quote.quoteNo(), view.storeOrderNo());
    }

    private static StoreOrderService.LineCmd dish(String skuNo, int qty, long amount) {
        return new StoreOrderService.LineCmd(OrdItem.LINE_SKU, skuNo, qty, amount / qty, "品名", null, null, "B1", amount);
    }

    private Placed industry(String caller, String fulfillment, List<StoreOrderService.LineCmd> lines,
            List<AdjustmentCmd> discounts, Benefit benefit) {
        var view = industry.create(MANAGER, new CreateCmd("K-1", "C-1", null, "TWD", lines, discounts, null, null, null, "M1",
                null, new Source(caller, fulfillment, null, null, null), null), benefit);
        return new Placed(text("SELECT quote_no FROM ord_price_quote WHERE source_type='COUNTER'"), view.storeOrderNo());
    }

    // ------------------------------------------------------------------ 读回

    private String text(String query, Object... args) {
        return db.sql.queryForObject(query, String.class, args);
    }

    private long count(String query, Object... args) {
        return db.sql.queryForObject(query, Long.class, args);
    }

    /** 订单上的钱；行上的活动优惠从订单指向的那张报价的分摊里取，与活动效果同一条路 */
    private String money(Placed placed) {
        return text("SELECT CONCAT_WS('|',goods_amount,discount_amount,pay_amount) FROM ord_store_order WHERE store_order_no=?",
                placed.orderNo()) + ";" + String.join(",", db.sql.queryForList("""
                SELECT CONCAT_WS(':',i.amount,i.paid_share_minor,(SELECT COALESCE(SUM(a.amount_minor),0)
                  FROM ord_price_quote_allocation a JOIN ord_price_quote_line l ON l.quote_line_no=a.quote_line_no
                  WHERE a.quote_no=s.quote_no AND a.allocation_kind='ACTIVITY' AND l.source_line_no=i.line_no))
                FROM ord_item i JOIN ord_store_order s ON s.store_order_no=i.store_order_no
                WHERE i.store_order_no=? ORDER BY i.id
                """, String.class, placed.orderNo()));
    }

    @ParameterizedTest
    @EnumSource
    void amountsStayTheSame(Sale sale) {
        assertThat(money(place(sale))).isEqualTo(sale.before);
    }

    /** 现状：一张单两张报价头，订单指向的是建单时补的那张 */
    @ParameterizedTest
    @EnumSource
    void twoQuotesAndTheOrderPointsAtTheSecond(Sale sale) {
        var placed = place(sale);
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote")).isEqualTo(2);
        assertThat(text("SELECT quote_no FROM ord_store_order")).isNotEqualTo(placed.quoteNo());
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_line WHERE quote_no=?", placed.quoteNo())).isZero();
        assertThat(text("SELECT CONCAT(source_type,'|',engine_spec_version) FROM ord_price_quote q JOIN ord_store_order s"
                + " ON s.quote_no=q.quote_no")).isEqualTo("SUB_ORDER|POS_SALE_FACTS");
    }
}
