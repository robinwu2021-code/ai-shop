package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Benefit;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreAvailability;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.user.StoreState;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.service.create.CheckoutDigests;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.HoldCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.OrderLine;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.OfflineImportCmd;
import ai.neargo.shop.trade.service.StoreOrderService.OfflineLine;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.Source;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Answers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * 柜台与行业门店单建单时写了什么、按什么次序占用（TDD-建单收成一处 §5）：建单、报价的 SQL 是真的，跑在内存库上；
 * 外部的占用由替身记下来。{@link Sale} 里的值取自收口之前的代码（56f860fa89）。
 */
class StoreSalePlacementTest {

    /** 合并 G30 第 2 步后建单与报价都要问步长；用例都是台币 */
    private static final CashSteps STEPS = CashStepsFixture.taiwan();

    /*
     * 下面钉住的值是 G29 第 1 步收口之前在旧代码上取的。合并 G30 第 2 步（台币分摊落到整元）之后，
     * 三种带优惠的单各行实付变了、合计与订单金额都没变，期望值跟着改成整元：
     *   柜台带活动与券 6320+2780 → 6300+2800；离线补传 4929+1971 → 4900+2000；餐饮带活动与券 5844+2756 → 5800+2800。
     * 其余六种单的值仍是收口之前取的原值。
     */
    private static final Scope CASHIER = new Scope("E1", "S1", "U1", true, false);
    private static final String HOLD = "H1", TOKEN = "0123456789abcdef";
    private static final Instant SOLD_AT = Instant.now().minusSeconds(86_400);

    /** 每种单一张：订单;行/行;锁住门店归属之后的占用，按先后。订单号写成 #1 */
    enum Sale {
        COUNTER_PLAIN("#1|-|C-1|STORE_SALE|RETAIL|NORMAL|-|-|U1|-|WAIT_PAY|10800|0|10800|備註|有报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|3|2500|7500|7500|-|-/#1|SKU|SKU-B|品名 SKU-B|1|3300|3300|3300|-|-;"
                + "绑号 限量#1[SKU-A*3拦, SKU-B*1拦] 库存#1[SKU-A*3@S1, SKU-B*1@S1]"),
        COUNTER_ACTIVITY_COUPON("#1|-|C-1|STORE_SALE|RETAIL|NORMAL|-|USER-1|U1|-|WAIT_PAY|10800|1700|9100|備註|有报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|3|2500|7500|6300|-|-/#1|SKU|SKU-B|品名 SKU-B|1|3300|3300|2800|-|-;"
                + "活动#1ORDER-10/1000 券#1CP-1/USER-1 绑号 限量#1[SKU-A*3拦, SKU-B*1拦] 库存#1[SKU-A*3@S1, SKU-B*1@S1]"),
        HOLD_CLAIMED("#1|-|C-1|STORE_SALE|RETAIL|NORMAL|-|USER-1|U1|-|WAIT_PAY|9200|0|9200|備註|有报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|3|2500|7500|7500|-|-/#1|SKU|SKU-C|品名 SKU-C|1|1700|1700|1700|-|-;"
                + "锁挂单 绑号 限量#1[SKU-A*3拦, SKU-C*1拦] 库存#1[SKU-A*3@S1, SKU-C*1@S1] 挂单已建单#1"),
        HOLD_CASH("#1|-|POS-H1|STORE_SALE|RETAIL|NORMAL|-|-|U1|-|WAIT_PAY|9200|0|9200|-|无报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|3|2500|7500|7500|-|-/#1|SKU|SKU-C|品名 SKU-C|1|1700|1700|1700|-|-;"
                + "锁挂单 绑号 限量#1[SKU-A*3拦, SKU-C*1拦] 库存#1[SKU-A*3@S1, SKU-C*1@S1] 挂单已收款#1"),
        OFFLINE("#1|-|C-1|STORE_SALE|RETAIL|NORMAL|-|USER-1|STAFF-2|POS_OFFLINE|WAIT_PAY|7000|100|6900|離線單 L-7（機台 POS-9）|无报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|2|2500|5000|4900|-|-/#1|CUSTOM||手輸|1|2000|2000|2000|STANDARD|-/#1|SKU|SKU-B|品名 SKU-B|1|0|0|0|-|-;"
                + "绑号 限量#1[SKU-A*2计, *1计, SKU-B*1计]"),
        QUICK_PAY("#1|-|C-1|STORE_SALE|RETAIL|QUICK_PAY|-|-|U1|-|WAIT_PAY|5000|0|5000|-|无报价;"
                + "#1|CUSTOM||現場收款|1|5000|5000|5000|STANDARD|-;"
                + "绑号 限量#1[*1计]"),
        FOOD("#1|-|C-1|STORE_SALE|FOOD|NORMAL|DINE_IN|USER-1|U1|-|WAIT_PAY|10300|0|10300|-|无报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|3|2333|7000|7000|-|B1/#1|SKU|SKU-B|品名 SKU-B|1|3300|3300|3300|-|B1;"
                + "绑号"),
        FOOD_BENEFIT("#1|-|C-1|STORE_SALE|FOOD|NORMAL|DINE_IN|USER-1|U1|-|WAIT_PAY|10300|1700|8600|-|有报价;"
                + "#1|SKU|SKU-A|品名 SKU-A|3|2333|7000|5800|-|B1/#1|SKU|SKU-B|品名 SKU-B|1|3300|3300|2800|-|B1;"
                + "活动#1ORDER-10/1000 券#1CP-1/USER-1 绑号"),
        BEAUTY_WITH_GOODS("#1|-|C-1|STORE_SALE|BEAUTY|NORMAL|STORE_VERIFY|BUYER-9|U1|-|WAIT_PAY|14600|0|14600|-|无报价;"
                + "#1|SKU|SKU-CUT|品名 SKU-CUT|1|8000|8000|8000|-|B1/#1|SKU|SKU-B|品名 SKU-B|2|3300|6600|6600|-|B1;"
                + "绑号 限量#1[SKU-CUT*1计, SKU-B*2拦] 库存#1[SKU-B*2@S1]");

        final String before;

        Sale(String before) {
            this.before = before;
        }
    }

    private final QuotedSaleTables db = new QuotedSaleTables();
    /** 占用与锁，按发生的先后 */
    private final List<String> trace = new ArrayList<>();
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final PosHoldMapper holds = mock(PosHoldMapper.class);
    private final StockPort stock = mock(StockPort.class);
    private final StoreOwnershipWritePort ownership = mock(StoreOwnershipWritePort.class);
    private final StoreDirectoryPort stores = mock(StoreDirectoryPort.class);
    private StoreOrderServiceImpl orders;
    private PosHoldServiceImpl held;
    private CounterQuoteService counter;
    private IndustryBenefitOrderServiceImpl industry;

    @BeforeEach
    void wire() {
        var numbers = mock(DocumentNumberCoordinator.class);
        var members = mock(PosSaleMemberPort.class);
        var restrictions = mock(SaleRestrictionPort.class);
        var records = mock(OfflineRecordService.class, Answers.RETURNS_DEEP_STUBS);
        var json = JsonMapper.builder().build();
        var benefits = new OrderBenefitPortImpl(activities, coupons, STEPS, mock(ai.neargo.shop.spi.member.MemberQueryPort.class));
        orders = new StoreOrderServiceImpl(mock(OrderMapper.class), db.orders, db.items, mock(InvoiceDataFillMapper.class),
                goods, mock(GoodsPricingPolicyPort.class), ownership, numbers, none(), db.tx,
                mock(StoreOrderSettlementService.class));
        Map.of("posMembers", members, "stock", stock, "lineDelivery", mock(OrderLineDelivery.class), "benefits",
                benefits, "posFacts", db.facts, "counterQuotes", db.quotes, "saleRestrictions",
                restrictions, "storeDirectory", stores, "cashSteps", STEPS)
                .forEach((field, value) -> ReflectionTestUtils.setField(orders, field, value));
        held = new PosHoldServiceImpl(holds, goods, orders, records, json, mock(MerchantQueryPort.class));
        counter = new CounterQuoteServiceImpl(db.quotes, goods, restrictions, benefits, members, orders, held, json, STEPS,
                db.tx, 300);
        industry = new IndustryBenefitOrderServiceImpl(db.quotes, goods, benefits, members, orders, ownership,
                json, STEPS, 300);

        var sequence = new AtomicLong();
        when(numbers.withReservation(any(), any())).thenAnswer(a -> {
            trace.add("预留号" + a.getArgument(0) + inTransaction());
            return a.<Supplier<?>>getArgument(1).get();
        });
        when(numbers.takeReserved(DocumentType.TRADE_SUBORDER)).thenAnswer(a -> new ReservedDocumentNumber(
                DocumentType.TRADE_SUBORDER, LocalDate.now(), DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER,
                        LocalDate.now(), sequence.incrementAndGet())));
        doAnswer(a -> note("绑号")).when(numbers).bindReserved(any(), any());
        when(ownership.withStoreLock(any(), any(), any(), any())).thenAnswer(a -> {
            trace.add("归属锁" + a.getArgument(1) + "/" + a.getArgument(2) + inTransaction());
            return a.<Supplier<?>>getArgument(3).get();
        });
        doAnswer(a -> {
            var sale = a.<SaleRestrictionPort.Sale>getArgument(0);
            trace.add("限量" + sale.storeOrderNo() + sale.lines().stream().map(l -> l.skuNo() + "*" + l.qty()
                    + (l.enforce() ? "拦" : "计")).toList() + inTransaction());
            return null;
        }).when(restrictions).sell(any());
        when(stock.lock(anyString(), anyList())).thenAnswer(a -> {
            trace.add("库存" + a.getArgument(0) + a.<List<StockPort.SkuQty>>getArgument(1).stream()
                    .map(n -> n.skuNo() + "*" + n.qty() + "@" + n.storeNo()).toList() + inTransaction());
            return List.of();
        });
        doAnswer(a -> note("放库存" + a.getArgument(0))).when(stock).release(anyString());
        when(members.requireUser("MAIN", "E1", "S1", "M1")).thenReturn("USER-1");
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> {
            var out = new HashMap<String, SkuSnapshot>();
            a.<List<String>>getArgument(0).forEach(no -> out.put(no, sku(no)));
            return out;
        });
        when(goods.bookingSnapshot(any(), any(), any())).thenAnswer(a -> sku(a.getArgument(2)));
        // 唯一的活动：整单减 10 元，按行金额分
        when(activities.evaluate(any(), any(), any(), any(), any(), eq("ORDER-10"), anyList())).thenAnswer(a ->
                new OrderActivityService.Offer("ORDER-10", "减十元", 1000, weights(a.getArgument(6)), true));
        when(activities.itemOffers(any(), anyList())).thenReturn(Set.of());
        when(activities.apply(any(), any(), any(), any(), any(), any(), any(), any(), anyLong(), anyList()))
                .thenAnswer(a -> {
                    trace.add("活动" + a.getArgument(4) + a.getArgument(7) + "/" + a.getArgument(8) + inTransaction());
                    return new OrderActivityService.Use("USE-1", "V-1", weights(a.getArgument(9)), true);
                });
        when(coupons.allocate(eq("USER-1"), eq("CP-1"), anyList())).thenReturn(new CouponPort.Allocation(700, true,
                List.of(new CouponPort.MerchantDiscount("E1", 700, "S1")), "七元券"));
        doAnswer(a -> note("券" + a.getArgument(2) + a.getArgument(1) + "/" + a.getArgument(0) + inTransaction()))
                .when(coupons).markUsed(any(), any(), any(), any());
        var row = new PosHoldMapper.Row(HOLD, "digest", "TWD", 9200, "[{\"skuNo\":\"SKU-A\",\"title\":\"A\","
                + "\"quantity\":3,\"unitPriceMinor\":2500},{\"skuNo\":\"SKU-C\",\"title\":\"C\",\"quantity\":1,"
                + "\"unitPriceMinor\":1700}]", PosHoldStatus.CLAIMED, "U1", CheckoutDigests.hash(TOKEN), null, null, 1, 1,
                0, 0L, "U1", 0);
        when(holds.find(any(), eq(HOLD))).thenReturn(row);
        when(holds.lock(any(), eq(HOLD))).thenAnswer(a -> {
            trace.add("锁挂单" + inTransaction());
            return row;
        });
        when(holds.ordered(any(), any(), any(), any())).thenAnswer(a -> {
            trace.add("挂单已建单" + a.getArgument(3) + inTransaction());
            return 1;
        });
        when(holds.finish(any(), any(), any(), any(), any())).thenAnswer(a -> {
            trace.add("挂单已收款" + a.getArgument(3) + inTransaction());
            return 1;
        });
        when(stores.state(any())).thenReturn(Optional.empty());
    }

    /** 记一笔，替身照旧没有返回值 */
    private Object note(String step) {
        trace.add(step);
        return null;
    }

    private static String inTransaction() {
        return TransactionSynchronizationManager.isActualTransactionActive() ? "" : "（事务外）";
    }

    private static long[] weights(List<OrderActivityService.Line> lines) {
        return lines.stream().mapToLong(l -> l.quantity() * l.unitPriceMinor()).toArray();
    }

    private static <T> ObjectProvider<T> none() {
        @SuppressWarnings("unchecked")
        var type = (Class<T>) InvoicePort.class;
        return new StaticListableBeanFactory().getBeanProvider(type);
    }

    private static final Map<String, Long> PRICES = Map.of("SKU-A", 2500L, "SKU-B", 3300L, "SKU-C", 1700L, "SKU-CUT", 8000L);

    private static SkuSnapshot sku(String no) {
        boolean service = "SKU-CUT".equals(no);
        return new SkuSnapshot(no, "G-" + no, "E1", "品名 " + no, null, null, service ? GoodsTypes.SERVICE : GoodsTypes.NORMAL,
                "C1", PRICES.get(no), 10, true, List.of(), null, null, null, null, null, "S1");
    }

    // ------------------------------------------------------------------ 建单

    private void place(Sale sale) {
        switch (sale) {
            case COUNTER_PLAIN -> counter(new QuoteCmd("C-1", "TWD", cart(), null, null, null, null, null));
            case COUNTER_ACTIVITY_COUPON -> {
                when(activities.running(any(), any(), any())).thenReturn(List.of("ORDER-10"));
                counter(new QuoteCmd("C-1", "TWD", cart(), "M1", null, null, "CP-1", null));
            }
            case HOLD_CLAIMED -> counter(new QuoteCmd("C-1", "TWD", null, "M1", null, null, null, null,
                    new HoldCmd(HOLD, TOKEN)));
            case HOLD_CASH -> held.pay(new Counter("E1", "S1", "U1"), HOLD, TOKEN, 9200, "TWD");
            case OFFLINE -> orders.importOffline(CASHIER, new OfflineImportCmd("K-1", "C-1", "L-7", "POS-9", "STAFF-2", SOLD_AT,
                    "TWD", 6900, "M1", false, null, List.of(new OfflineLine("SKU-A", "A", 2, 2500, 100, false, null),
                            new OfflineLine(null, "手輸", 1, 2000, 0, false, "TAXABLE"),
                            new OfflineLine("SKU-B", "B", 1, 3300, 0, true, null))));
            case QUICK_PAY -> orders.create(CASHIER, cmd(new Source(null, null, StoreOrderService.KIND_QUICK_PAY), null,
                    new LineCmd(OrdItem.LINE_CUSTOM, null, 1, 5000, "現場收款", "TAXABLE", null)));
            case FOOD -> orders.create(CASHIER, food());
            case FOOD_BENEFIT -> industry.create(CASHIER, food(), new Benefit(null, List.of("ORDER-10"), "CP-1", null));
            case BEAUTY_WITH_GOODS -> orders.create(CASHIER, cmd(new Source(Caller.BEAUTY, Fulfillments.STORE_VERIFY, null,
                    null, "BUYER-9"), null, dish("SKU-CUT", 1, 8000), dish("SKU-B", 2, 6600)));
        }
    }

    private static List<CounterQuoteService.LineCmd> cart() {
        return List.of(new CounterQuoteService.LineCmd(OrdItem.LINE_SKU, "SKU-A", 3, null, null, null, null),
                new CounterQuoteService.LineCmd(OrdItem.LINE_SKU, "SKU-B", 1, null, null, null, null));
    }

    private void counter(QuoteCmd cmd) {
        var quote = counter.create(CASHIER, cmd);
        counter.createOrder(CASHIER, new OrderCmd("K-1", quote.quoteNo(), quote.confirmationDigest(), quote.clientOrderNo(),
                quote.lines().stream().map(l -> new OrderLine(l.kind(), l.skuNo(), l.quantity(), l.unitPriceMinor())).toList(),
                null, null, null, "備註"));
    }

    private static CreateCmd food() {
        return cmd(new Source(Caller.FOOD, Fulfillments.DINE_IN, null), "M1", dish("SKU-A", 3, 7000), dish("SKU-B", 1, 3300));
    }

    private static LineCmd dish(String skuNo, int qty, long amount) {
        return new LineCmd(OrdItem.LINE_SKU, skuNo, qty, amount / qty, "品名", null, null, "B1", amount);
    }

    private static CreateCmd cmd(Source source, String memberNo, LineCmd... lines) {
        return cmd("K-1", "C-1", source, memberNo, lines);
    }

    private static CreateCmd cmd(String key, String client, Source source, String memberNo, LineCmd... lines) {
        return new CreateCmd(key, client, "POS", "TWD", List.of(lines), List.of(), null, null, null, memberNo, null, source,
                null, null);
    }

    private static CreateCmd plain(String key, String client) {
        return cmd(key, client, Source.RETAIL, null, new LineCmd(OrdItem.LINE_SKU, "SKU-A", 1, 2500, null, null, null));
    }

    // ------------------------------------------------------------------ 读回

    private long orderCount() {
        return db.sql.queryForObject("SELECT COUNT(*) FROM ord_store_order", Long.class);
    }

    private String written() {
        String order = db.sql.queryForObject("""
                SELECT CONCAT_WS('|',store_order_no,COALESCE(pay_group_no,'-'),client_order_no,admission_kind,caller,order_kind,
                  COALESCE(fulfillment,'-'),COALESCE(user_no,'-'),operator_no,COALESCE(pay_scene,'-'),status,goods_amount,
                  discount_amount,pay_amount,COALESCE(remark,'-'),CASE WHEN quote_no IS NULL THEN '无报价' ELSE '有报价' END)
                FROM ord_store_order""", String.class);
        String lines = String.join("/", db.sql.queryForList("""
                SELECT CONCAT_WS('|',store_order_no,line_kind,sku_no,title,qty,price,amount,paid_share_minor,
                  COALESCE(tax_class,'-'),COALESCE(source_batch_no,'-')) FROM ord_item ORDER BY id""", String.class));
        assertThat(trace.subList(0, 2)).as("先预留号、再锁归属，都在事务外")
                .containsExactly("预留号{TRADE_SUBORDER=1}（事务外）", "归属锁E1/S1（事务外）");
        return numbered(order + ";" + lines + ";" + String.join(" ", trace.subList(2, trace.size())));
    }

    private static String numbered(String text) {
        return text.replaceAll(DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER, LocalDate.now(), 1)
                .replaceAll("\\d+$", "") + "\\d*?0*([1-9])(?!\\d)", "#$1");
    }

    @ParameterizedTest
    @EnumSource
    @DisplayName("★★ 每种单写的订单、行、占用与先后，和收口之前一样")
    void writesTheSame(Sale sale) {
        place(sale);
        assertThat(written()).isEqualTo(sale.before);
    }

    // ------------------------------------------------------------------ 建不成的

    @Test
    @DisplayName("★★ 停业的店：柜台与挂单都不开新单，什么都不占；离线补传照收")
    void aClosedStoreTakesNoNewSale() {
        when(stores.state("S1")).thenReturn(Optional.of(StoreState.of(StoreAvailability.ACTIVE, StoreAvailability.PAUSED,
                StoreAvailability.PAUSE_OPS, null, false, false)));
        for (Sale sale : List.of(Sale.COUNTER_PLAIN, Sale.HOLD_CLAIMED, Sale.HOLD_CASH, Sale.FOOD)) {
            assertThatThrownBy(() -> place(sale)).as(sale.name()).isInstanceOf(BizException.class)
                    .extracting("errorCode").hasToString("STORE_NOT_ACCEPTING_ORDERS");
        }
        assertThat(trace).isEmpty();
        assertThat(orderCount()).isZero();
        place(Sale.OFFLINE);
        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("★★ 库存锁上之后事务没提交成：订单回滚，按订单号放库存")
    void aFailedCommitGivesTheStockBack() {
        doAnswer(a -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("提交失败");
                }
            });
            return List.of();
        }).when(stock).lock(anyString(), anyList());
        for (Sale sale : List.of(Sale.COUNTER_PLAIN, Sale.HOLD_CLAIMED)) {
            trace.clear();
            assertThatThrownBy(() -> place(sale)).as(sale.name()).hasMessage("提交失败");
            assertThat(trace.getLast()).as(sale.name()).startsWith("放库存");
        }
        assertThat(orderCount()).isZero();
    }

    @Test
    @DisplayName("★★ 挂单建好单却没标成已建单：整单回滚，放库存")
    void aHoldThatCannotBeMarkedRollsBack() {
        doReturn(0).when(holds).ordered(any(), any(), any(), any());
        assertThatThrownBy(() -> place(Sale.HOLD_CLAIMED)).extracting("errorCode").hasToString("CONFLICT");
        assertThat(trace.getLast()).startsWith("放库存");
        assertThat(orderCount()).isZero();
    }

    // ------------------------------------------------------------------ 重放

    @Test
    @DisplayName("同一单号重送回原单；同一幂等键换单号回冲突；都不再占用")
    void replays() {
        var first = orders.create(CASHIER, plain("K-1", "C-1"));
        trace.clear();
        assertThat(orders.create(CASHIER, plain("K-2", "C-1")).storeOrderNo()).isEqualTo(first.storeOrderNo());
        assertThatThrownBy(() -> orders.create(CASHIER, plain("K-1", "C-2"))).extracting("errorCode").hasToString("CONFLICT");
        assertThat(trace).isEmpty();
        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("同一单号两个请求同时到：撞唯一键的那个读回先建成的")
    void theLoserReadsTheWinner() {
        var winner = new ArrayList<String>();
        doAnswer(a -> {
            if (winner.isEmpty()) {
                winner.add("");
                winner.set(0, orders.create(CASHIER, plain("K-2", "C-1")).storeOrderNo());
                throw new DuplicateKeyException("uk_store_client_no");
            }
            return a.<Supplier<?>>getArgument(3).get();
        }).when(ownership).withStoreLock(any(), any(), any(), any());
        assertThat(orders.create(CASHIER, plain("K-1", "C-1")).storeOrderNo()).isEqualTo(winner.getFirst());
        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("被替代的原单要是本店的门店销售单，记在新单上")
    void replacesAnOrderOfThisStore() {
        var original = orders.create(CASHIER, plain("K-1", "C-1"));
        var again = new CreateCmd("K-2", "C-2", "POS", "TWD", plain("K-2", "C-2").lines(), List.of(), null, null, null, null,
                original.storeOrderNo(), Source.RETAIL, null, null);
        var made = orders.create(CASHIER, again);
        assertThat(db.sql.queryForObject("SELECT replaces_store_order_no FROM ord_store_order WHERE store_order_no=?",
                String.class, made.storeOrderNo())).isEqualTo(original.storeOrderNo());
        trace.clear();
        var unknown = new CreateCmd("K-3", "C-3", "POS", "TWD", again.lines(), List.of(), null, null, null, null, "NOPE",
                Source.RETAIL, null, null);
        assertThatThrownBy(() -> orders.create(CASHIER, unknown)).extracting("errorCode").hasToString("NOT_FOUND");
        assertThat(trace).isEmpty();
    }
}
