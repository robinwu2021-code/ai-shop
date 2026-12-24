package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.CashStepPolicy;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Kind;
import ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.payment.OfflineReceipt;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.HoldCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.LineCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.ManualCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderLine;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd;
import ai.neargo.shop.trade.service.PosActivityEffectService;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.Source;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * 按报价建的门店订单写下的报价（TDD-试算与报价统一 §6.1）：试算、建单与报价表的 SQL 都是真的，跑在内存库上；
 * 商品、活动、券、会员是替身。
 */
class StoreOrderOneQuoteTest {
    private static final Scope MANAGER = new Scope("E1", "S1", "U1", true, false);
    private static final String HOLD = "H1", TOKEN = "0123456789abcdef";

    /**
     * 每种单一张，两组数都是 商品额|优惠|应收;每行 金额:实付:活动优惠。前一组是有角分的币种，改动前（v2@4a874fabbd，
     * 进位统一之前在 v2@56f860fa89 上又取了一遍）取出来的；后一组是台币，照 §3.1 手算。
     */
    enum Sale {
        PLAIN("14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0",
                "14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0"),
        ORDER_ACTIVITY("14200|1333|12867;7500:6796:704,3300:2990:310,3400:3081:319",
                "14200|1300|12900;7500:6800:700,3300:3000:300,3400:3100:300"),
        ITEM_AND_ORDER_ACTIVITY("14200|2083|12117;7500:6750:750,3300:2643:657,3400:2724:676",
                "14200|2000|12200;7500:6800:700,3300:2700:600,3400:2700:700"),
        COUPON("14200|700|13500;7500:7130:0,3300:3137:0,3400:3233:0",
                "14200|700|13500;7500:7100:0,3300:3200:0,3400:3200:0"),
        MANUAL("14200|710|13490;7500:7125:0,3300:3135:0,3400:3230:0",
                "14200|700|13500;7500:7100:0,3300:3200:0,3400:3200:0"),
        MEMBER("14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0",
                "14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0"),
        REPRICED_AND_CUSTOM("4777|101|4676;4222:4133:0,555:543:0",
                "4777|177|4600;4222:4100:0,555:500:0"),
        EVERYTHING("14200|3354|10846;7500:6042:750,3300:2366:657,3400:2438:676",
                "14200|3200|11000;7500:6100:700,3300:2500:600,3400:2400:700"),
        HOLD_CLAIMED("9200|1333|7867;7500:6413:1087,1700:1454:246",
                "9200|1300|7900;7500:6400:1100,1700:1500:200"),
        FOOD("10300|2366|7934;7000:5392:906,3300:2542:427",
                "10300|2300|8000;7000:5400:900,3300:2600:400"),
        BEAUTY("9100|700|8400;2500:2308:0,6600:6092:0",
                "9100|700|8400;2500:2300:0,6600:6100:0");

        final String before;
        final String taiwan;

        Sale(String before, String taiwan) {
            this.before = before;
            this.taiwan = taiwan;
        }
    }

    private static final CashSteps STEPS = CashStepsFixture.taiwan();

    /** 有角分的币种；台币的用例自己换 */
    private String currency = "CNY";
    private final QuotedSaleTables db = new QuotedSaleTables();
    private final Activities activities = new Activities();
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final PosSaleMemberPort members = mock(PosSaleMemberPort.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final MemberQueryPort grades = mock(MemberQueryPort.class);
    private final PosHoldMapper holds = mock(PosHoldMapper.class);
    private final TradeStatusWriter statusWriter = mock(TradeStatusWriter.class);
    private final StockPort stock = mock(StockPort.class);
    private StoreOrderServiceImpl orders;
    private CounterQuoteService counter;
    private IndustryBenefitOrderServiceImpl industry;

    @BeforeEach
    void wire() {
        var numbers = mock(DocumentNumberCoordinator.class);
        var ownership = mock(StoreOwnershipWritePort.class);
        var json = JsonMapper.builder().build();
        var benefits = new OrderBenefitPortImpl(activities, coupons, STEPS, grades);
        orders = new StoreOrderServiceImpl(mock(OrderMapper.class), db.orders, db.items, mock(InvoiceDataFillMapper.class),
                goods, mock(GoodsPricingPolicyPort.class), ownership, numbers, none(), db.tx,
                mock(StoreOrderSettlementService.class));
        orders.setStatusWriter(statusWriter);
        orders.setEvents(mock(EventPublisher.class));
        Map.of("posMembers", members, "stock", stock, "lineDelivery", mock(OrderLineDelivery.class), "benefits",
                benefits, "posFacts", db.facts, "counterQuotes", db.quotes,
                "terminalPayments", none(), "cashSteps", STEPS).forEach((field, value) -> ReflectionTestUtils.setField(orders, field, value));
        var held = new PosHoldServiceImpl(holds, goods, orders, null, json, mock(MerchantQueryPort.class));
        counter = new CounterQuoteServiceImpl(db.quotes, goods, mock(SaleRestrictionPort.class), benefits, members, orders,
                held, json, STEPS, db.tx, 300);
        industry = new IndustryBenefitOrderServiceImpl(db.quotes, goods, benefits, members, orders, ownership,
                json, STEPS, 300);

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
            a.<List<String>>getArgument(0).forEach(no -> out.put(no, onSale(no)));
            return out;
        });
        when(goods.bookingSnapshot(any(), any(), any())).thenAnswer(a -> onSale(a.getArgument(2)));
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(700, true,
                List.of(new CouponPort.MerchantDiscount("E1", 700, "S1")), "七元券"));
        when(holds.lock(any(), eq(HOLD))).thenAnswer(a -> heldCart());
        when(holds.find(any(), eq(HOLD))).thenAnswer(a -> heldCart());
        when(holds.ordered(any(), any(), any(), any())).thenReturn(1);
    }

    private PosHoldMapper.Row heldCart() {
        return new PosHoldMapper.Row(HOLD, "digest", currency, 9900, "[{\"skuNo\":\"SKU-A\",\"title\":\"A\","
                + "\"quantity\":3,\"unitPriceMinor\":2400},{\"skuNo\":\"SKU-C\",\"title\":\"C\",\"quantity\":1,"
                + "\"unitPriceMinor\":1700}]", PosHoldStatus.CLAIMED, "U1", CheckoutDigests.hash(TOKEN), null, null, 1, 1,
                0, 0L, "U1", 0);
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

    /** 限时特价进行中的 SKU-A：标价 25 元，现在卖 20 元 */
    private SkuSnapshot onSale(String no) {
        return activities.flashLeft < 0 || !"SKU-A".equals(no) ? sku(no) : new SkuSnapshot(no, "G-" + no, "E1", "品名 " + no, null, null,
                GoodsTypes.NORMAL, "C1", 2000, 10, true, List.of(), null, null, null, null, null, "S1", "FLASH", 500);
    }

    /** ITEM-10 只减 SKU-A 一成；ORDER-13 整单减 13.33 元；台币都取到整元，与营销那边一样。与建单同一段算法：占用时金额对不上就不给用 */
    private static final class Activities implements OrderActivityService {
        final List<String> running = new ArrayList<>();
        final List<String> cancelled = new ArrayList<>();
        /** 限时特价还剩几份：一单占一份，取消加回；-1 = 没有这个活动 */
        int flashLeft = -1;
        final Set<String> flashUsedBy = new java.util.HashSet<>();
        /** 放回之前先跑，用来看那一刻交易事务提交了没有、或让放回失败 */
        Runnable beforeCancel = () -> {};

        @Override
        public Offer evaluate(String tenant, String entity, String store, String userNo, String currency, String no,
                List<Line> lines) {
            if ("FLASH".equals(no)) {
                long[] off = lines.stream().mapToLong(l -> "G-SKU-A".equals(l.goodsNo())
                        ? Math.max(0, l.unitPriceMinor() - 2000) * l.quantity() : 0).toArray();
                long sum = java.util.Arrays.stream(off).sum();
                return flashLeft <= 0 || sum == 0 ? null : new Offer(no, "限時特價", sum, off, false, "V-FLASH", true);
            }
            boolean item = "ITEM-10".equals(no);
            long[] weights = lines.stream().mapToLong(l -> l.goodsNo().isEmpty() || item && !"G-SKU-A".equals(l.goodsNo())
                    ? 0 : l.quantity() * l.unitPriceMinor()).toArray();
            long base = java.util.Arrays.stream(weights).sum();
            long off = CashStepPolicy.floor(item ? base / 10 : Math.min(base, 1333), STEPS.of(currency));
            return off == 0 ? null : new Offer(no, "活动 " + no, off, weights, !item);
        }

        @Override
        public ai.neargo.shop.spi.marketing.ActivityRefusal refusal(String tenant, String entity, String store,
                String userNo, String currency, String no, List<Line> lines) {
            return !"FLASH".equals(no) || flashLeft != 0 ? null : ai.neargo.shop.spi.marketing.ActivityRefusal.of(
                    ai.neargo.shop.spi.marketing.ActivityRefusal.Reason.QUOTA_USED_UP);
        }

        @Override
        public Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo, String userNo,
                String currency, String no, long expectedMinor, List<Line> lines) {
            var offer = evaluate(tenant, entity, store, userNo, currency, no, lines);
            if (offer == null) throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
            assertThat(offer.amountMinor()).isEqualTo(expectedMinor);
            if ("FLASH".equals(no) && flashUsedBy.add(orderNo)) flashLeft--;
            return new Use("USE-" + no, "V-" + no, offer.weights(), offer.orderOffer());
        }

        @Override
        public Set<String> itemOffers(String tenant, List<String> nos) {
            return nos.stream().filter(List.of("ITEM-10", "FLASH")::contains).collect(java.util.stream.Collectors.toSet());
        }

        @Override
        public void release(String orderNo) {
            beforeCancel.run();
            cancelled.add(orderNo);
            if (flashUsedBy.remove(orderNo)) flashLeft++;
        }

        @Override
        public List<String> running(String tenant, String entity, String store) {
            return running;
        }

        @Override
        public List<String> limitedPrices(String tenant, String entity, String store) {
            return flashLeft < 0 ? List.of() : List.of("FLASH");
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
                yield order(new QuoteCmd("C-1", currency, null, "M1", null, null, null, null, new HoldCmd(HOLD, TOKEN)));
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
        return order(new QuoteCmd("C-1", currency, lines, memberNo, null, null, couponNo, manual));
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
        var view = industry.create(MANAGER, new CreateCmd("K-1", "C-1", null, currency, lines, discounts, null, null, null, "M1",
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

    /** 台币：优惠、应收、每行的实付与分摊都是整元，合计一分不差 */
    @ParameterizedTest
    @EnumSource
    void taiwanAmountsAreWholeDollars(Sale sale) {
        currency = "TWD";
        assertThat(money(place(sale))).isEqualTo(sale.taiwan);
        if (sale == Sale.REPRICED_AND_CUSTOM) return;   // 单价本身带零头，优惠里有取整去掉的那一点
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE MOD(amount_minor,100)<>0")).isZero();
    }

    /** 每行 券:人工优惠。值是换到 {@code OrderBenefitPort} 之前（70b6785474）取的：那时从实付倒推，现在由会员营销直接给 */
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            COUPON | CNY | 370:0,163:0,167:0
            COUPON | TWD | 400:0,100:0,200:0
            MANUAL | CNY | 0:375,0:165,0:170
            MANUAL | TWD | 0:400,0:100,0:200
            EVERYTHING | CNY | 390:318,153:124,157:129
            EVERYTHING | TWD | 400:300,100:100,200:100
            FOOD | CNY | 476:226,224:107
            FOOD | TWD | 500:200,200:100
            BEAUTY | CNY | 192:0,508:0
            BEAUTY | TWD | 200:0,500:0
            """)
    void eachLineSaysWhatTheCouponAndTheCashierTookOff(Sale sale, String soldIn, String expected) {
        currency = soldIn;
        place(sale);
        assertThat(String.join(",", db.sql.queryForList("SELECT CONCAT_WS(':',coupon_discount_minor,manual_discount_minor)"
                + " FROM ord_price_quote_line ORDER BY sort_order", String.class))).isEqualTo(expected);
    }

    /** 台币按行退：退哪一行就退报价摊给它的整元，三行分三次退完等于实付 */
    @Test
    void taiwanLineRefundsAddUpToWhatWasPaid() {
        currency = "TWD";
        var placed = place(Sale.EVERYTHING);
        var order = db.orders.selectOne(new QueryWrapper<OrdSubOrder>().eq("store_order_no", placed.orderNo()));
        var lines = db.items.selectList(new QueryWrapper<OrdItem>().eq("store_order_no", placed.orderNo()).orderByAsc("id"));
        var rows = mock(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class);
        when(rows.selectList(any())).thenReturn(lines);
        var refunds = new ServiceLineRefunds(rows, mock(StoreOrderRefundMapper.class), null, null, statusWriter, null,
                STEPS);
        assertThat(lines).extracting(l -> refunds.plan(order, List.of(new LineQty(l.getId(), l.getQty())),
                order.getPayAmount()).amountMinor()).containsExactly(6100L, 2500L, 2400L);
        assertThat(order.getPayAmount()).isEqualTo(6100L + 2500 + 2400);
    }

    static Stream<Arguments> everySaleInBothCurrencies() {
        return Stream.of(Sale.values()).flatMap(s -> Stream.of(Arguments.of(s, "CNY"), Arguments.of(s, "TWD")));
    }

    /** 只有收银员确认的那一张，订单指向它；行与分摊写在它下面，三层对得上 */
    @ParameterizedTest
    @MethodSource("everySaleInBothCurrencies")
    void theOrderKeepsTheQuoteTheCashierConfirmed(Sale sale, String soldIn) {
        currency = soldIn;
        var placed = place(sale);
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote")).isEqualTo(1);
        assertThat(text("SELECT quote_no FROM ord_store_order")).isEqualTo(placed.quoteNo());
        assertThat(text("SELECT CONCAT_WS('|',source_type,status,retained_ref) FROM ord_price_quote"))
                .isEqualTo("COUNTER|CONSUMED|" + placed.orderNo());
        assertThat(db.sql.queryForList("SELECT CONCAT_WS(':',l.goods_minor,l.receivable_minor) FROM ord_item i"
                + " JOIN ord_price_quote_line l ON l.quote_no=? AND l.source_line_no=i.line_no ORDER BY i.id", String.class,
                placed.quoteNo())).as("每个订单行都找得到自己的报价行").isEqualTo(db.sql.queryForList(
                "SELECT CONCAT_WS(':',amount,paid_share_minor) FROM ord_item ORDER BY id", String.class));
        String head = text("SELECT CONCAT_WS('|',goods_minor,activity_discount_minor,coupon_discount_minor,"
                + "manual_discount_minor,receivable_minor) FROM ord_price_quote");
        assertThat(text("SELECT CONCAT_WS('|',SUM(goods_minor),SUM(activity_discount_minor),SUM(coupon_discount_minor),"
                + "SUM(manual_discount_minor),SUM(receivable_minor)) FROM ord_price_quote_line")).isEqualTo(head);
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_line l WHERE goods_minor<>activity_discount_minor"
                + "+coupon_discount_minor+manual_discount_minor+receivable_minor")).isZero();
        for (String kind : List.of("ACTIVITY", "COUPON", "MANUAL")) {
            assertThat(db.sql.queryForList("SELECT COALESCE((SELECT SUM(a.amount_minor) FROM ord_price_quote_allocation a"
                    + " WHERE a.quote_line_no=l.quote_line_no AND a.allocation_kind=?),0) FROM ord_price_quote_line l"
                    + " ORDER BY l.sort_order", Long.class, kind)).as(kind).isEqualTo(db.sql.queryForList("SELECT "
                    + kind.toLowerCase(java.util.Locale.ROOT) + "_discount_minor FROM ord_price_quote_line ORDER BY sort_order",
                    Long.class));
        }
    }

    // ------------------------------------------------------------------ 会员价（§6.10）

    private void gold(int payableRateBp) {
        when(grades.gradeDiscount("MAIN", "E1", "USER-1")).thenReturn(java.util.Optional.of(
                new MemberQueryPort.GradeDiscount("GOLD", "金卡", payableRateBp, "LR-1")));
    }

    /** 上面钉住的单里，按标价卖给会员的多了会员价；散客的、餐饮的一分不变 */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            PLAIN  | CNY | "14200|0|14200;7500:7500:0,3300:3300:0,3400:3400:0"
            FOOD   | CNY | "10300|2366|7934;7000:5392:906,3300:2542:427"
            MEMBER | CNY | "14200|1420|12780;7500:6750:0,3300:2970:0,3400:3060:0"
            MEMBER | TWD | "14200|1100|13100;7500:6900:0,3300:3000:0,3400:3200:0"
            """)
    void membersPayTheirGradePrice(Sale sale, String soldIn, String expected) {
        currency = soldIn;
        gold(9000);
        assertThat(money(place(sale))).isEqualTo(expected);
    }

    /** 美业没有写怎么选活动，会员价照给，再减 7 元券 */
    @Test
    void beautyGivesTheMemberPriceToo() {
        gold(9000);
        var placed = place(Sale.BEAUTY);
        assertThat(count("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", placed.orderNo()))
                .isEqualTo(9100 - 910 - 700);
    }

    /** 会员价与人工优惠、券同单：报价三层对得上，每一笔说得清是什么 */
    @Test
    void theQuoteSaysWhichPartIsTheMemberPrice() {
        gold(9000);
        var placed = counter(List.of(line("SKU-A", 3), line("SKU-B", 1)), "M1", "CP-1",
                new ManualCmd(CounterQuoteService.MANUAL_AMOUNT, 100L, null, "熟客"));
        assertThat(money(placed)).startsWith("10800|1880|8920;");
        assertThat(db.sql.queryForList("SELECT DISTINCT CONCAT_WS('|',step_order,allocation_kind,COALESCE(benefit_ref,'-'),"
                + "COALESCE(application_ref,'-'),COALESCE(rule_version,'-'),COALESCE(status,'-')) k"
                + " FROM ord_price_quote_allocation ORDER BY k", String.class)).containsExactly(
                "0|MEMBER_PRICE|GOLD|-|LR-1|-", "1|COUPON|CP-1|CP-1|-|APPLIED", "2|MANUAL|-|-|-|-");
        assertThat(text("SELECT CONCAT_WS('|',activity_discount_minor,coupon_discount_minor,manual_discount_minor)"
                + " FROM ord_price_quote")).isEqualTo("1080|700|100");
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_line WHERE goods_minor<>activity_discount_minor"
                + "+coupon_discount_minor+manual_discount_minor+receivable_minor")).isZero();
        var order = db.orders.selectOne(new QueryWrapper<OrdSubOrder>().eq("store_order_no", placed.orderNo()));
        assertThat(new StoreSaleDiscounts(db.quotes, db.facts, JsonMapper.builder().build()).of(order))
                .extracting(d -> d.kind() + " " + d.name() + " " + d.amountMinor())
                .containsExactly("MEMBER_PRICE 金卡 1080", "COUPON 七元券 700", "MANUAL 熟客 100");
    }

    /** 试算之后等级没了，仍按报价卖 */
    @Test
    void theQuotedMemberPriceIsKeptWhenTheGradeChanges() {
        gold(9000);
        var quote = counter.create(MANAGER, new QuoteCmd("C-1", currency, List.of(line("SKU-B", 1)), "M1", null, null, null, null));
        when(grades.gradeDiscount(any(), any(), any())).thenReturn(java.util.Optional.empty());
        counter.createOrder(MANAGER, new OrderCmd("K-1", quote.quoteNo(), quote.confirmationDigest(), "C-1",
                List.of(new OrderLine(OrdItem.LINE_SKU, "SKU-B", 1, 3300)), null, null, null, null));
        assertThat(count("SELECT pay_amount FROM ord_store_order")).isEqualTo(2970);
    }

    /** 特价的行给特价，改过价的行不减，剩下按标价卖的给会员价 */
    @Test
    void theMemberPriceFillsTheLinesTheLimitedPriceLeaves() {
        gold(9900);
        activities.flashLeft = 5;
        var placed = counter(List.of(line("SKU-A", 1), new LineCmd(OrdItem.LINE_SKU, "SKU-B", 1, 3000L, null, null, null),
                line("SKU-C", 1)), "M1", null, null, "FLASH");
        assertThat(money(placed)).isEqualTo("7200|517|6683;2500:2000:500,3000:3000:0,1700:1683:0");
        assertThat(activities.flashLeft).isEqualTo(4);
        assertThat(count("SELECT SUM(amount_minor) FROM ord_price_quote_allocation WHERE allocation_kind='MEMBER_PRICE'"))
                .isEqualTo(17);
    }

    @Test
    void allocationsSayWhatWasUsedInWhichOrder() {
        place(Sale.EVERYTHING);
        assertThat(db.sql.queryForList("SELECT DISTINCT CONCAT_WS('|',step_order,allocation_kind,COALESCE(benefit_ref,'-'),"
                + "COALESCE(application_ref,'-'),COALESCE(status,'-')) k FROM ord_price_quote_allocation ORDER BY k",
                String.class)).containsExactly("0|ACTIVITY|ITEM-10|USE-ITEM-10|APPLIED",
                "1|ACTIVITY|ORDER-13|USE-ORDER-13|APPLIED", "2|COUPON|CP-1|CP-1|APPLIED", "3|MANUAL|-|-|-");
    }

    /** 付清时记会员身份、核销占用；活动效果照样数得到这一单 */
    @Test
    void payingRecordsMembershipAndTheActivityEffectCountsIt() {
        when(members.active("MAIN", "E1", "S1", "M1")).thenReturn(true);
        var placed = place(Sale.HOLD_CLAIMED);
        pay(placed.orderNo());
        assertThat(text("SELECT facts_snapshot FROM ord_price_quote")).contains("\"memberAtPayment\":1");
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE status<>'COMMITTED'")).isZero();
        assertEffect(1, 1);
    }

    /** 合成一套之前建的单：两张报价都记着这个订单号，订单指向补写的那张。换包时还没付的，之后付清照样认得 */
    @Test
    void ordersWithTwoQuotesFromBeforeStillPayAndCount() {
        when(members.active("MAIN", "E1", "S1", "M1")).thenReturn(true);
        var placed = twoQuotes();
        pay(placed.orderNo());
        assertThat(text("SELECT facts_snapshot FROM ord_price_quote WHERE quote_no=(SELECT quote_no FROM ord_store_order)"))
                .contains("\"memberAtPayment\":1");
        assertThat(text("SELECT facts_snapshot FROM ord_price_quote WHERE quote_no=?", placed.quoteNo())).isNull();
        assertEffect(1, 1);

        // 新旧两种单一起数，各算一次
        activities.running.clear();
        db.sql.update("UPDATE ord_store_order SET operation_no='OLD',client_order_no='C-OLD'");
        db.sql.update("UPDATE ord_price_quote SET source_no='C-OLD'");
        pay(place(Sale.HOLD_CLAIMED).orderNo());
        assertEffect(2, 2);
    }

    /** 照原来的写法落一张单：报价标成已用之后另补一套，订单指向补的那套 */
    private Placed twoQuotes() {
        var placed = place(Sale.HOLD_CLAIMED);
        db.sql.update("DELETE FROM ord_price_quote_line");
        db.sql.update("DELETE FROM ord_price_quote_allocation");
        db.sql.update("UPDATE ord_price_quote SET facts_snapshot=NULL");
        db.sql.update("UPDATE ord_store_order SET quote_no=NULL");
        db.sql.update("UPDATE ord_item SET line_no=NULL");
        var order = db.orders.selectOne(new QueryWrapper<OrdSubOrder>().eq("store_order_no", placed.orderNo()));
        var lines = db.items.selectList(new QueryWrapper<OrdItem>().eq("store_order_no", placed.orderNo()).orderByAsc("id"));
        PosSaleQuote.record(db.facts, order, "M1", 1, lines, List.of(new Occupied(Kind.ORDER_ACTIVITY, "ORDER-13",
                "USE-ORDER-13", "V-1", List.of(7500L, 1700L), List.of(1087L, 246L))), List.of(), null, 1);
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote WHERE retained_ref=?", placed.orderNo())).isEqualTo(2);
        return placed;
    }

    /** 收足现金，走真的付清 */
    private void pay(String orderNo) {
        var offline = mock(OfflinePaymentMapper.class);
        var settlement = new StoreOrderSettlementServiceImpl(mock(OrderMapper.class), db.orders, offline,
                mock(EventPublisher.class), none(), none(), db.tx);
        settlement.setStatusWriter(statusWriter);
        settlement.setDeliveries(mock(OrderLineDelivery.class));
        ReflectionTestUtils.setField(settlement, "posMembers", members);
        ReflectionTestUtils.setField(settlement, "posFacts", db.facts);
        ReflectionTestUtils.setField(settlement, "stock", mock(StockPort.class));
        when(statusWriter.order(any(), eq(OrderEvent.PAID), any(), any(), any(), any())).thenReturn(
                new Fired<>(OrderStatus.WAIT_PAY, OrderStatus.COMPLETED, OrderEvent.PAID, Actor.SYSTEM, List.of()));
        long due = count("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?", orderNo);
        when(offline.sumRecordedOfOrder("MAIN", "E1", "S1", orderNo, currency)).thenReturn(due);
        var receipt = new OfflineReceipt();
        receipt.setEntityNo("E1");
        receipt.setStoreNo("S1");
        receipt.setOrderNo(orderNo);
        receipt.setCurrency(currency);
        receipt.setAmountMinor(due);
        settlement.afterOfflineRecorded(receipt, null, Instant.now());
        assertThat(count("SELECT COUNT(*) FROM ord_store_order WHERE store_order_no=? AND paid_at IS NOT NULL", orderNo))
                .isEqualTo(1);
    }

    /** 柜台退款不建售后单，只留在退款义务上：按行退的、只退金额的都要从活动成效里减掉，退完了整张不算 */
    @Test
    void counterRefundsComeOffTheActivityEffect() {
        when(members.active("MAIN", "E1", "S1", "M1")).thenReturn(true);
        var no = place(Sale.HOLD_CLAIMED).orderNo();
        pay(no);
        var ids = db.sql.queryForList("SELECT id FROM ord_item WHERE store_order_no=? ORDER BY id", Long.class, no);

        counterRefund(no, "SRX1", 500, null);
        assertThat(effectTotals()).containsExactly(1L, 7367L, 1333L);

        counterRefund(no, "SRX2", 6413, "{\"state\":\"APPLIED\",\"lines\":[{\"orderItemId\":" + ids.getFirst()
                + ",\"qty\":" + count("SELECT qty FROM ord_item WHERE id=?", ids.getFirst())
                + ",\"amountMinor\":6413}],\"worthMinor\":6413}");
        assertThat(effectTotals()).containsExactly(1L, 954L, 246L);

        counterRefund(no, "SRX3", 954, null);
        db.sql.update("UPDATE ord_store_order SET refund_progress='FULL' WHERE store_order_no=?", no);
        assertThat(effectTotals()).containsExactly(0L, 0L, 0L);
    }

    /** 没退成的、替售后单退的（售后单自己会减）不能算 */
    @Test
    void refundsThatFailedOrBelongToAnAfterSaleAreNotTakenOffTwice() {
        when(members.active("MAIN", "E1", "S1", "M1")).thenReturn(true);
        var no = place(Sale.HOLD_CLAIMED).orderNo();
        pay(no);
        counterRefund(no, "SRX1", 500, null);
        db.sql.update("UPDATE ord_refund_obligation SET state='FAILED'");
        counterRefund(no, "SRX2", 600, null);
        db.sql.update("UPDATE ord_refund_obligation SET after_sale_no='AS1' WHERE execution_no='SRX2'");
        assertThat(effectTotals()).containsExactly(1L, 7867L, 1333L);
    }

    private void counterRefund(String orderNo, String executionNo, long minor, String linesJson) {
        db.sql.update("INSERT INTO ord_refund_obligation(id,tenant_no,execution_no,store_order_no,kind,source_no,currency,"
                        + "amount_minor,state,finished_at,result_json) VALUES (?,'MAIN',?,?,'CASH','OFR1',?,?,'SUCCEEDED',?,"
                        + "? FORMAT JSON)",
                count("SELECT COUNT(*) FROM ord_refund_obligation") + 1, executionNo, orderNo, currency, minor,
                System.currentTimeMillis(), linesJson);
    }

    /** 每张都是 HOLD_CLAIMED：实付 7867、活动减 1333 */
    private void assertEffect(long sales, long memberSales) {
        assertThat(effectTotals()).containsExactly(sales, sales * 7867, sales * 1333);
        assertThat(effect().memberPercent()).isEqualByComparingTo(java.math.BigDecimal.valueOf(100 * memberSales / sales));
    }

    private List<Long> effectTotals() {
        var total = effect();
        return java.util.Arrays.asList(total.orders(), total.netPaidMinor(), total.discountMinor());
    }

    private PosActivityEffectService.Metrics effect() {
        var merchants = mock(MerchantScopeFactsPort.class);
        when(merchants.storesOwned(any(), any(), any())).thenReturn(true);
        var today = LocalDate.now();
        return new PosActivityEffectServiceImpl(db.facts, merchants).effect(new PosActivityEffectService.Scope("MAIN",
                "E1", null), "S1", "ORDER-13", today, today, ZoneId.systemDefault()).currencies().getFirst().total();
    }

    @Test
    void cancellingGivesBackTheActivityAndTheCoupon() {
        var placed = place(Sale.EVERYTHING);
        cancelFires();
        orders.cancel(MANAGER, placed.orderNo(), "不買了");
        assertThat(activities.cancelled).containsExactly(placed.orderNo());
        verify(coupons).release(placed.orderNo());
        assertThat(allocationStates()).containsExactly("ACTIVITY|CANCELLED", "COUPON|CANCELLED", "MANUAL|-");
    }

    /** 会员营销是另一个库，放回自己提交：交易那边没提交成就不能先放 */
    @Test
    void aCancelThatRollsBackGivesNothingBack() {
        var placed = place(Sale.EVERYTHING);
        cancelFires();
        doThrow(new IllegalStateException("库存放不回")).when(stock).release(placed.orderNo());
        assertThatThrownBy(() -> orders.cancel(MANAGER, placed.orderNo(), "不買了")).hasMessage("库存放不回");
        assertThat(activities.cancelled).isEmpty();
        verify(coupons, never()).release(any());
        assertThat(allocationStates()).containsExactly("ACTIVITY|APPLIED", "COUPON|APPLIED", "MANUAL|-");
    }

    /** 单取消了、名额没放成：再取消一次补上 */
    @Test
    void cancellingAgainMakesUpForAReleaseThatFailed() {
        var placed = place(Sale.EVERYTHING);
        cancelFires();
        activities.beforeCancel = () -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            throw new IllegalStateException("营销库连不上");
        };
        assertThatThrownBy(() -> orders.cancel(MANAGER, placed.orderNo(), "不買了")).hasMessage("营销库连不上");
        assertThat(allocationStates()).containsExactly("ACTIVITY|CANCELLED", "COUPON|CANCELLED", "MANUAL|-");

        // 状态机是替身，状态这里补写
        db.sql.update("UPDATE ord_store_order SET status=? WHERE store_order_no=?", OrdSubOrder.CANCELLED, placed.orderNo());
        activities.beforeCancel = () -> {};
        orders.cancel(MANAGER, placed.orderNo(), "不買了");
        assertThat(activities.cancelled).containsExactly(placed.orderNo());
        verify(coupons).release(placed.orderNo());
    }

    private void cancelFires() {
        when(statusWriter.order(any(), eq(OrderEvent.CANCEL), any(), any(), any(), any())).thenReturn(
                new Fired<>(OrderStatus.WAIT_PAY, OrderStatus.CANCELLED, OrderEvent.CANCEL, Actor.MERCHANT, List.of()));
    }

    private List<String> allocationStates() {
        return db.sql.queryForList("SELECT DISTINCT CONCAT_WS('|',allocation_kind,COALESCE(status,'-')) k"
                + " FROM ord_price_quote_allocation ORDER BY k", String.class);
    }

    /** 没带报价号、却带活动的旧建单：没有确认过的报价可用，照旧自己补一张 */
    @Test
    void theOldEntryWithoutAQuoteStillWritesItsOwn() {
        var view = orders.create(MANAGER, new CreateCmd("K-1", "C-1", "POS", currency,
                List.of(new StoreOrderService.LineCmd(OrdItem.LINE_SKU, "SKU-A", 2, 2500, null, null, null)),
                List.of(new AdjustmentCmd(StoreOrderService.ADJUSTMENT_ACTIVITY, null, -1333, "ORDER-13"),
                        new AdjustmentCmd(StoreOrderService.ADJUSTMENT_DISCOUNT, "抹零", -67)), null, null, 1, "M1"));
        assertThat(view.totalMinor()).isEqualTo(3600);
        assertThat(text("SELECT CONCAT_WS('|',q.source_type,q.source_no,q.engine_spec_version,q.activity_discount_minor,"
                + "q.manual_discount_minor,q.receivable_minor) FROM ord_price_quote q JOIN ord_store_order s"
                + " ON s.quote_no=q.quote_no")).isEqualTo("SUB_ORDER|" + view.storeOrderNo() + "|POS_SALE_FACTS|1333|67|3600");
        assertThat(db.facts.canonicalFacts("MAIN", view.storeOrderNo(), view.storeOrderNo()))
                .isEqualTo(new PosActivitySaleMapper.Facts(1, "M1"));
    }

    // ------------------------------------------------------------------ 限时特价（§6.5）

    private void flash(int left) {
        activities.flashLeft = left;
    }

    /** 柜台卖特价：订单行是标价，分摊里有特价那一条，名额减一；取消后加回来 */
    @Test
    void aFlashSaleTakesOneOfTheQuotaAndCancellingGivesItBack() {
        currency = "TWD";
        flash(1);
        // SKU-A 三件 75 元减 15；满减在另外两行 67 元上减 13
        var placed = counter(List.of(line("SKU-A", 3), line("SKU-B", 1), line("SKU-C", 2)), null, null, null,
                "FLASH", "ORDER-13");
        assertThat(money(placed)).isEqualTo("14200|2800|11400;7500:6000:1500,3300:2700:600,3400:2700:700");
        assertThat(db.sql.queryForList("SELECT CONCAT_WS('|',step_order,benefit_ref,application_ref,amount_minor)"
                + " FROM ord_price_quote_allocation WHERE status='APPLIED' ORDER BY step_order,id", String.class))
                .first().isEqualTo("0|FLASH|USE-FLASH|1500");
        assertThat(activities.flashLeft).isZero();

        cancelFires();
        orders.cancel(MANAGER, placed.orderNo(), "不買了");
        assertThat(activities.flashLeft).isEqualTo(1);
        assertThat(allocationStates()).containsExactly("ACTIVITY|CANCELLED");
    }

    /** 改过价的行不给特价，也不占它的名额 */
    @Test
    void aRepricedLineLeavesTheFlashQuotaAlone() {
        currency = "TWD";
        flash(1);
        var placed = counter(List.of(new LineCmd(OrdItem.LINE_SKU, "SKU-A", 1, 2300L, null, null, null)), null, null, null,
                "FLASH");
        assertThat(money(placed)).isEqualTo("2300|0|2300;2300:2300:0");
        assertThat(activities.flashLeft).isEqualTo(1);
    }

    /** 报价之后最后一份被别人占走：不按特价建单，也不悄悄换成标价 */
    @Test
    void theLastPieceGoneBetweenQuoteAndOrderIsRefused() {
        flash(1);
        activities.running.add("FLASH");
        var quote = counter.create(MANAGER, new QuoteCmd("C-1", currency, List.of(line("SKU-A", 1)), null, null, null, null, null));
        assertThat(quote.totals().receivableMinor()).isEqualTo(2000);
        activities.flashLeft = 0;
        assertThatThrownBy(() -> counter.createOrder(MANAGER, new OrderCmd("K-1", quote.quoteNo(), quote.confirmationDigest(),
                "C-1", List.of(new OrderLine(OrdItem.LINE_SKU, "SKU-A", 1, 2500)), null, null, null, null)))
                .isInstanceOfSatisfying(ai.neargo.shop.common.BizDetailedException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ai.neargo.shop.common.ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
                    // 原因是会员营销给的，零售原样带出
                    assertThat(e.details()).containsEntry("activityNo", "FLASH").containsEntry("reason", "QUOTA_USED_UP");
                });
        assertThat(count("SELECT COUNT(*) FROM ord_store_order")).isZero();
        assertThatThrownBy(() -> counter.create(MANAGER, new QuoteCmd("C-1", currency, List.of(line("SKU-A", 1)), null,
                CounterQuoteService.ACTIVITY_EXPLICIT, List.of("FLASH"), null, null))).isInstanceOfSatisfying(ai.neargo.shop.common.BizDetailedException.class,
                e -> assertThat(e.details()).containsEntry("reason", "QUOTA_USED_UP"));
        // 重新试算就是标价
        assertThat(counter.create(MANAGER, new QuoteCmd("C-1", currency, List.of(line("SKU-A", 1)), null, null, null, null,
                null)).totals().receivableMinor()).isEqualTo(2500);
    }

    /** 美业送特价后的行金额：应收与以前一样，活动、名额与柜台一样记 */
    @Test
    void anIndustryOrderWithAFlashPriceRecordsItToo() {
        currency = "TWD";
        flash(5);
        var placed = industry(Caller.BEAUTY, Fulfillments.STORE_VERIFY, List.of(dish("SKU-A", 1, 2_000),
                dish("SKU-B", 2, 6_600)), List.of(), new Benefit(null, List.of(), "CP-1", 7900L));
        assertThat(money(placed)).startsWith("9100|1200|7900;2500:").contains(":500,");
        assertThat(activities.flashLeft).isEqualTo(4);
        cancelFires();
        orders.cancel(MANAGER, placed.orderNo(), "不做了");
        assertThat(activities.flashLeft).isEqualTo(5);
    }

    /** 没有报价的行业单还没换过来：照旧按特价建，不记活动（等 G29） */
    @Test
    void anIndustryOrderWithoutAQuoteStillSellsAtTheCurrentPrice() {
        flash(5);
        var view = orders.create(MANAGER, new CreateCmd("K-1", "C-1", null, currency, List.of(dish("SKU-A", 1, 2_000)),
                List.of(), null, null, null, null, null, new Source(Caller.BEAUTY, Fulfillments.STORE_VERIFY, null, null, null), null));
        assertThat(view.totalMinor()).isEqualTo(2000);
        assertThat(activities.flashLeft).isEqualTo(5);
    }

    // ------------------------------------------------------------------ 读端带出优惠明细（TDD-收银读端补字段与小修 §2.10）

    private OrdSubOrder stored(Placed placed) {
        return db.orders.selectOne(new QueryWrapper<OrdSubOrder>().eq("store_order_no", placed.orderNo()));
    }

    private ai.neargo.shop.trade.dto.MerchantOrderFullVO full(Placed placed) {
        // 商家详情用的是另一组 Mapper（同两张表），这里让它读到同一份数据
        var subs = mock(ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class);
        when(subs.selectOne(any())).thenReturn(stored(placed));
        var items = mock(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class);
        when(items.selectList(any())).thenReturn(db.items.selectList(
                new QueryWrapper<OrdItem>().eq("store_order_no", placed.orderNo()).orderByAsc("id")));
        var detail = new MerchantOrderServiceImpl(subs, items, mock(ai.neargo.shop.trade.order.mapper.PaymentMapper.class),
                mock(ai.neargo.shop.trade.service.OrderService.class),
                mock(ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper.class),
                mock(ai.neargo.shop.spi.user.UserQueryPort.class), null, null);
        detail.setStoreSaleDetail(mock(StoreSaleDetail.class));
        detail.setStoreSaleDiscounts(new StoreSaleDiscounts(db.quotes, db.facts, JsonMapper.builder().build()));
        detail.setLineDelivery(mock(OrderLineDelivery.class));
        detail.setPaymentExceptions(mock(ai.neargo.shop.trade.service.PaymentExceptionNotices.class));
        return detail.full("E1", "S1", placed.orderNo());
    }

    /** 商家完整详情：优惠的种类、名称、金额，加起来是优惠总额；每行的优惠与实付加起来是应付 */
    @Test
    void theFullDetailListsEveryDiscountAndWhatEachLinePaid() {
        currency = "TWD";
        var order = full(place(Sale.EVERYTHING)).order();
        assertThat(order.discountLines()).extracting(d -> d.kind() + "|" + d.name() + "|" + d.amountMinor() + "|" + d.funder())
                .containsExactly("ACTIVITY|活动 ITEM-10|700|MERCHANT", "ACTIVITY|活动 ORDER-13|1300|MERCHANT",
                        "COUPON|七元券|700|MERCHANT", "MANUAL|熟客|500|MERCHANT");
        assertThat(order.amount().discountMinor()).isEqualTo(3200);
        assertThat(order.items()).extracting(i -> i.amount() + ":" + i.discountMinor() + ":" + i.payableMinor())
                .containsExactly("7500:1400:6100", "3300:800:2500", "3400:1000:2400");
    }

    /** 门店订单查询：优惠总额与每行优惠；没有优惠的单是 0 */
    @Test
    void theStoreOrderCarriesItsDiscountTotalAndLines() {
        currency = "TWD";
        var view = orders.get(MANAGER, place(Sale.EVERYTHING).orderNo());
        assertThat(view.discountMinor()).isEqualTo(3200);
        assertThat(view.totalMinor()).isEqualTo(11000);
        assertThat(view.lines()).extracting(l -> l.discountMinor() + ":" + l.payableMinor())
                .containsExactly("1400:6100", "800:2500", "1000:2400");
    }

    /** 没有优惠：明细是空表，每行优惠 0 */
    @Test
    void anOrderWithoutDiscountsHasNoDiscountLines() {
        var placed = place(Sale.PLAIN);
        assertThat(full(placed).order().discountLines()).isEmpty();
        assertThat(orders.get(MANAGER, placed.orderNo()).discountMinor()).isZero();
        assertThat(full(placed).order().items()).allMatch(i -> i.discountMinor() == 0 && i.payableMinor() == i.amount());
    }

    /** 旧单：没有报价可读、没存过行实付，明细为空、每行不给，不报错；优惠总额照旧有 */
    @Test
    void ordersFromBeforeLeaveTheNewFieldsEmpty() {
        var placed = place(Sale.EVERYTHING);
        db.sql.update("DELETE FROM ord_price_quote");
        db.sql.update("UPDATE ord_item SET paid_share_minor=0");
        var order = full(placed).order();
        assertThat(order.discountLines()).isEmpty();
        assertThat(order.amount().discountMinor()).isEqualTo(stored(placed).getDiscountAmount()).isPositive();
        assertThat(order.items()).allMatch(i -> i.discountMinor() == null && i.payableMinor() == null);
        var view = orders.get(MANAGER, placed.orderNo());
        assertThat(view.discountMinor()).isEqualTo(stored(placed).getDiscountAmount());
        assertThat(view.lines()).allMatch(l -> l.discountMinor() == null && l.payableMinor() == null);
        assertThat(JsonMapper.builder().build().writeValueAsString(order.items().getFirst())).doesNotContain("payableMinor");
    }

    // ------------------------------------------------------------------ 名称进分摊表（TDD-试算与报价统一 §6.11）

    private List<String> discounts(Placed placed) {
        return full(placed).order().discountLines().stream()
                .map(d -> d.kind() + "|" + d.name() + "|" + d.amountMinor() + "|" + d.funder()).toList();
    }

    /** 正文里的字改掉：明细跟着变就是读的正文，不变就是读的分摊 */
    private void renameInBody(String from, String to) {
        assertThat(db.sql.update("UPDATE ord_price_quote SET result_snapshot=REPLACE(result_snapshot,?,?)"
                + " WHERE result_snapshot LIKE ?", from, to, "%" + from + "%")).isPositive();
    }

    private static final String[] EVERYTHING_TWD = {"ACTIVITY|活动 ITEM-10|700|MERCHANT", "ACTIVITY|活动 ORDER-13|1300|MERCHANT",
            "COUPON|七元券|700|MERCHANT", "MANUAL|熟客|500|MERCHANT"};

    /** 新单：名称与原因都在分摊里，不再翻正文 */
    @Test
    void newOrdersReadTheirDiscountsFromTheAllocations() {
        currency = "TWD";
        var placed = place(Sale.EVERYTHING);
        db.sql.update("UPDATE ord_price_quote SET result_snapshot=NULL");
        assertThat(discounts(placed)).containsExactly(EVERYTHING_TWD);
        assertThat(db.sql.queryForList("SELECT DISTINCT CONCAT_WS('|',step_order,COALESCE(benefit_name,'-'),COALESCE(reason,'-')) k"
                + " FROM ord_price_quote_allocation ORDER BY k", String.class))
                .containsExactly("0|活动 ITEM-10|-", "1|活动 ORDER-13|-", "2|七元券|-", "3|-|熟客");
    }

    @Test
    void theGradeNameIsReadFromTheAllocations() {
        gold(9000);
        var placed = counter(List.of(line("SKU-A", 3)), "M1", null, null);
        db.sql.update("UPDATE ord_price_quote SET result_snapshot=NULL");
        assertThat(discounts(placed)).containsExactly("MEMBER_PRICE|金卡|750|MERCHANT");
    }

    /** 行业门店单与柜台同一条路；活动、券、批次优惠都说得出 */
    @Test
    void industryOrdersReadTheAllocationsToo() {
        currency = "TWD";
        var placed = place(Sale.FOOD);
        var before = discounts(placed);
        assertThat(before).hasSize(3).contains("MANUAL|批次优惠|300|MERCHANT");
        db.sql.update("UPDATE ord_price_quote SET result_snapshot=NULL");
        assertThat(discounts(placed)).isEqualTo(before);
    }

    /** 减额与取整各是一组，各带各的原因；每行加起来还是报价行上那个数 */
    @Test
    void eachManualItemIsItsOwnAllocation() {
        currency = "TWD";
        var placed = place(Sale.REPRICED_AND_CUSTOM);
        assertThat(db.sql.queryForList("SELECT CONCAT_WS('|',step_order,allocation_kind,reason,SUM(amount_minor)) k"
                + " FROM ord_price_quote_allocation GROUP BY step_order,allocation_kind,reason ORDER BY k", String.class))
                .containsExactly("1|MANUAL|抹零|100", "2|MANUAL|取整|77");
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_line l WHERE l.manual_discount_minor<>(SELECT COALESCE(SUM("
                + "a.amount_minor),0) FROM ord_price_quote_allocation a WHERE a.quote_line_no=l.quote_line_no)")).isZero();
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE actor_no IS NOT NULL OR reason_code IS NOT NULL"))
                .as("操作人、原因码还没定，不写").isZero();
        db.sql.update("UPDATE ord_price_quote SET result_snapshot=NULL");
        assertThat(discounts(placed)).containsExactly("MANUAL|抹零|100|MERCHANT", "MANUAL|取整|77|MERCHANT");
    }

    /** 没有名称的旧单照旧读正文，一条不差 */
    @Test
    void ordersWithoutNamesStillReadTheBody() {
        currency = "TWD";
        var placed = place(Sale.EVERYTHING);
        db.sql.update("UPDATE ord_price_quote_allocation SET benefit_name=NULL,reason=NULL");
        assertThat(discounts(placed)).containsExactly(EVERYTHING_TWD);
        renameInBody("七元券", "正文里的券");
        assertThat(discounts(placed)).contains("COUPON|正文里的券|700|MERCHANT");
    }

    /** 几项人工优惠合成一条、不带原因的旧单：合计对得上也不能用，否则原因就丢了 */
    @Test
    void aMergedManualAllocationIsNotEnough() {
        currency = "TWD";
        var placed = place(Sale.REPRICED_AND_CUSTOM);
        db.sql.update("UPDATE ord_price_quote_allocation SET reason=NULL,step_order=1");
        assertThat(discounts(placed)).containsExactly("MANUAL|抹零|100|MERCHANT", "MANUAL|取整|77|MERCHANT");
    }

    /** 名称都在，但合计对不上订单优惠：整单退回正文，不拼半份 */
    @Test
    void allocationsThatDoNotAddUpFallBackToTheBody() {
        currency = "TWD";
        var placed = place(Sale.EVERYTHING);
        renameInBody("七元券", "正文里的券");
        assertThat(discounts(placed)).containsExactly(EVERYTHING_TWD);
        db.sql.update("DELETE FROM ord_price_quote_allocation WHERE allocation_kind='MANUAL'");
        assertThat(discounts(placed)).hasSize(4).contains("COUPON|正文里的券|700|MERCHANT", "MANUAL|熟客|500|MERCHANT");
    }

    /** 换包前的两套报价：订单指向的那套只有没名称的活动，名称在另一套的正文里 */
    @Test
    void ordersWithTwoQuotesReadTheOtherBody() {
        assertThat(discounts(twoQuotes())).containsExactly("ACTIVITY|活动 ORDER-13|1333|MERCHANT");
    }

    /** 券没有标题：单照建，名称留空，从正文读出来也是空的 */
    @Test
    void aCouponWithoutATitleStillPlacesTheOrder() {
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(700, true,
                List.of(new CouponPort.MerchantDiscount("E1", 700, "S1")), null));
        assertThat(discounts(place(Sale.COUPON))).containsExactly("COUPON|null|700|MERCHANT");
    }

    /** 没填原因照旧收，名称照旧是空的；太长放不下的不截断，仍从正文读全 */
    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 300})
    void reasonsTheColumnCannotHoldComeFromTheBody(int length) {
        String reason = length == 0 ? null : "长".repeat(length);
        var placed = counter(List.of(line("SKU-A", 1)), null, null,
                new ManualCmd(CounterQuoteService.MANUAL_AMOUNT, 100L, null, reason));
        assertThat(count("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE reason IS NOT NULL")).isZero();
        assertThat(discounts(placed)).containsExactly("MANUAL|" + reason + "|100|MERCHANT");
    }
}
