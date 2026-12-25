package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.common.pricing.EffectivePricingConfig;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.common.pricing.PricingConfigCompiler;
import ai.neargo.shop.common.pricing.PricingRuleCatalog;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.SystemConstraints;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.marketing.AttributionPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyFacts;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Activities;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Manual;
import ai.neargo.shop.spi.trade.PricingCheckoutPort.Selection;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Fee;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Definition;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;
import ai.neargo.shop.trade.service.PricingFeeRuleService;
import ai.neargo.shop.store.mapper.QuoteMappers.PricingDefinitionMapper;
import ai.neargo.shop.trade.assembler.PricingQuoteAssembler;
import ai.neargo.shop.trade.dto.PricingPreparation.Prepared;
import ai.neargo.shop.trade.dto.PricingPreparation.RuntimeConfig;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.order.policy.PaymentImpactPolicy;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.policy.PricingDefinitions;
import ai.neargo.shop.trade.policy.PricingRuntimeConfigPolicy;
import ai.neargo.shop.trade.port.StoreTerminalPaymentResultPortImpl;
import ai.neargo.shop.trade.service.CloseRuleService;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.IndustryFulfillmentService;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.impl.IndustryFulfillmentServiceImpl;
import ai.neargo.shop.trade.service.impl.IndustryOrderAmendmentServiceImpl;
import ai.neargo.shop.trade.service.impl.IndustryOrderServiceImpl;
import ai.neargo.shop.trade.service.impl.OrderServiceImpl;
import ai.neargo.shop.trade.service.impl.PrepaidOrderBenefits;
import ai.neargo.shop.trade.service.impl.PriceQuoteServiceImpl;
import ai.neargo.shop.trade.service.impl.PricingCheckoutServiceImpl;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * 非餐饮行业的到店服务单（{@code STORE_VERIFY} 先付）在真实 MySQL 9 上从试算走到退完（TDD-美业与零售隔离 §2.1）：
 * 试算 → 建单 → 现金 / 刷卡 / 付款链接到账 → 记履约 → 按行部分退 → 全退；另有重复到账、收款中超时关单、取消后到账。
 *
 * <p>行业来源是测试里声明的一个（来源系统 {@code BEAUTY}、行业码 {@code DEMO_SERVICE}），行业插件不参与。
 * 试算、建单、收款、关单、履约、退款、发件箱都是真实服务；替身只有来源资料、商品资料、主体门店资料和支付服务。
 * 建库与跳过条件同 {@link StoreOrderMysqlTest}。
 */
@SpringJUnitConfig(StoreOrderMysqlTest.Config.class)
@DirtiesContext // 收尾会删掉自己的库，缓存的上下文不能留给用同一份配置的 StoreOrderMysqlTest
class IndustryServiceOrderMysqlTest {
    private static final PricingSourceFactsPort.Scope SCOPE = new PricingSourceFactsPort.Scope("MAIN", "E1", "S1");
    private static final StoreOrderRefundService.Scope REFUND =
            new StoreOrderRefundService.Scope("E1", "S1", "U1", true, true);
    private static final StoreTerminalPaymentService.Scope TILL = StoreOrderMysqlTest.TILL;
    private static final String INDUSTRY = "DEMO_SERVICE";
    private static final IndustrySourceDeclaration DECLARED = new IndustrySourceDeclaration("BEAUTY", INDUSTRY,
            List.of("WORK_ORDER"), Set.of("WORK_ORDER"), Set.of("WORK_ORDER"), Set.of("WORK_ORDER"),
            Set.of(Fulfillments.STORE_VERIFY), true);
    /** 甲 33.5 × 3 份、乙 200.5 × 1 份，合计 301 元 */
    private static final long TOTAL = 30_100;

    /** 储值付的款退回卡里；这里没有储值付款，只是退款服务要它。 */
    @org.springframework.test.context.bean.override.mockito.MockitoBean
    ai.neargo.shop.spi.marketing.StoredValueReturnPort storedValueReturns;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tx;
    @Autowired SqlSessionFactory sessions;
    @Autowired org.springframework.context.ApplicationContext context;
    @Autowired StoreOrderSettlementService settlements;
    @Autowired OfflineRecordService cash;
    @Autowired StoreTerminalPaymentService terminal;
    @Autowired StoreTerminalRefundService terminalRefunds;
    @Autowired StoreOrderRefundService refunds;
    @Autowired CollectionAttempts collections;
    @Autowired ai.neargo.shop.trade.service.StoreOrderService storeOrders;
    @Autowired StoreOrderMysqlTest.FakeTerminal terminalPay;
    @Autowired StoreOrderMysqlTest.FakeRefunds refundPay;
    @Autowired StoreOrderMysqlTest.FakeCollectionRefunds collectionRefunds;
    @Autowired StoreOrderMysqlTest.FakeCollectionStatuses collectionStatuses;
    @Autowired StoreOrderMysqlTest.FakeStock stock;
    @Autowired StoreOrderMysqlTest.FakeCoupons coupons;
    @Autowired OrderActivityService activities;
    @Autowired PosSaleMemberPort members;
    @Autowired OrderBenefitPort benefits;
    @Autowired ai.neargo.shop.trade.service.AbnormalPaymentService abnormalPayments;

    private final PricingPreparationService preparations = mock(PricingPreparationService.class);
    private PricingCheckoutServiceImpl checkout;
    private IndustryOrderServiceImpl orders;
    private IndustryFulfillmentService fulfillments;
    private OrderService mall;
    private ai.neargo.shop.spi.trade.IndustryStoreOrderPort store;

    @BeforeAll
    static void tables() throws Exception {
        StoreOrderMysqlTest.Db.dataSource();
        var root = new JdbcTemplate(new DriverManagerDataSource(StoreOrderMysqlTest.Db.URL, StoreOrderMysqlTest.Db.USER,
                StoreOrderMysqlTest.Db.PASS));
        var jdbc = new JdbcTemplate(StoreOrderMysqlTest.Db.ds);
        for (var table : List.of("ord_pricing_definition")) {
            jdbc.execute(root.queryForMap("SHOW CREATE TABLE " + StoreOrderMysqlTest.Db.TEMPLATE + "." + table)
                    .get("Create Table").toString().replaceAll(" AUTO_INCREMENT=[0-9]+", ""));
        }
        // 正式库没有 ord_industry_fulfillment*、ord_industry_amendment* 与应收调整表，这里也不建（零售-行业履约改用现有表-对照方案）
        var design = Files.readString(Path.of(System.getProperty("user.dir")).getParent().getParent()
                .resolve("docs/technical/design/schema/ddl/05-n_trade.sql"));
        var fulfillment = Pattern.compile("CREATE TABLE `ord_fulfillment` \\(.*?\\n\\) ENGINE[^;]*", Pattern.DOTALL)
                .matcher(design);
        assertTrue(fulfillment.find());
        jdbc.execute(fulfillment.group());
    }

    @AfterAll
    static void drop() {
        StoreOrderMysqlTest.Db.drop();
    }

    @BeforeEach
    void wire() throws Exception {
        terminalPay.clear();
        refundPay.clear();
        collectionStatuses.clear();
        collectionRefunds.status = "SUCCEEDED";
        collectionRefunds.fails = null;
        collectionRefunds.arrives = null;
        collectionRefunds.failCode = null;
        collectionRefunds.pending = null;
        collectionRefunds.calls.clear();
        stock.calls.clear();
        coupons.amounts.clear();
        coupons.usedBy.clear();
        org.mockito.Mockito.clearInvocations(activities);
        when(members.userOf("MAIN", "E1", "S1", "M-U")).thenReturn("U");
        when(members.userOf("MAIN", "E1", "S1", "M-OTHER")).thenReturn("U-OTHER");
        pricing();
        var quotes = new PriceQuoteServiceImpl(mapper(ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteLineMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteAllocationMapper.class),
                new PricingDefinitions(mapper(PricingDefinitionMapper.class)), new Receipts(),
                new PricingQuoteAssembler(), tx);
        checkout = new PricingCheckoutServiceImpl(preparations, quotes, new PricingQuoteAssembler(), goods(),
                context.getBean(OrderBenefitPort.class), context.getBean(PosSaleMemberPort.class),
                context.getBean(CashSteps.class));
        orders = placement(quotes);
        fulfillments = fulfillment();
        mall = mall();
        ReflectionTestUtils.setField(storeOrders, "unpaidCloser",
                new StaticListableBeanFactory(Map.of("orders", mall)).getBeanProvider(OrderService.class));
        store = new ai.neargo.shop.trade.port.IndustryStoreOrderPortImpl(storeOrders,
                mock(ai.neargo.shop.trade.service.IndustryBenefitOrderService.class),
                mock(ai.neargo.shop.trade.mapper.OfflinePaymentMapper.class), null);
        orders.unpaidCloser(new StaticListableBeanFactory(Map.of("orders", mall)).getBeanProvider(OrderService.class));
    }

    /** 主线：现金 + 刷卡 + 付款链接收齐 → 做一部分 → 退一部分 → 剩下的做完 → 全退 */
    @Test
    void quotedServiceOrderIsCollectedFulfilledPartlyRefundedAndFinallyRefundedInFull() {
        var order = place("W-MAIN");
        assertEquals("WAIT_PAY|0", state(order));

        cashIn(order, 10_000);
        assertEquals("WAIT_PAY|0", state(order), "没收齐不转已付");
        assertTrue(settlements.attachCollection(link(order, "PYO-MAIN", 10_100)));
        assertFalse(settlements.attachCollection(link(order, "PYO-MAIN", 10_100)), "同一笔重复通知不再记");
        assertEquals("WAIT_PAY|0", state(order));
        // 刷卡只能收剩下的全部
        var card = terminal.create(TILL, order.subOrderNo(),
                new StoreTerminalPaymentService.CreateCmd("CARD-MAIN", "P3-01", null, "TWD"));
        assertEquals(10_000, card.amountMinor());
        terminalPay.pay(card.attemptNo(), 10_000);
        for (int i = 0; i < 2; i++) terminal.get(TILL, order.subOrderNo(), card.attemptNo(), true);

        assertEquals("PAID", jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?", String.class,
                order.orderNo()));
        assertEquals(1, eventsOf(order, "STORE_ORDER_PAID").size(), "付清只发一次");
        samePaid(order, eventsOf(order, "STORE_ORDER_PAID").getFirst());
        assertEquals(TOTAL, settlements.paidMinor("E1", "S1", order.subOrderNo(), "TWD"));

        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        var started = done(order, "F1", Map.of(a, 1));
        assertEquals("PARTIAL", started.status());

        // 甲退 1 份：33.5 元向下取整到 33 元；先退刷卡那笔，要在终端上刷完才算退成
        var first = refunds.refund(REFUND, lines(order, "RF-1", new LineQty(a, 1)));
        assertEquals(3_300, first.amountMinor());
        assertEquals("0|0", refundedLine(a));
        settleCardRefunds(order);
        assertEquals("1|3300", refundedLine(a));
        assertEquals("PARTIAL", progress(order));
        assertEquals(3_300, store.get("E1", "S1", order.subOrderNo()).refundedMinor(), "行业账单靠它算净收");
        assertEquals(1, eventsOf(order, "STORE_ORDER_REFUNDED").size());
        samePaid(order, eventsOf(order, "STORE_ORDER_REFUNDED").getFirst());

        // X57：退过一项的单按净收开票
        var invoiced = context.getBean(ai.neargo.shop.invoicebridge.port.SubOrderInvoiceSourcePortImpl.class).load(
                new ai.neargo.shop.spi.invoice.InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER",
                order.subOrderNo());
        assertEquals(TOTAL - 3_300, invoiced.totalMinor());
        assertEquals(TOTAL - 3_300, invoiced.lines().stream().mapToLong(l -> l.amountMinor()).sum());
        assertEquals("退款|-3300", invoiced.lines().getLast().name() + "|" + invoiced.lines().getLast().amountMinor());

        // 退款推进过版本号：拿旧版本记履约会被拒，重读后照常做完
        assertConflict(() -> fulfillments.fulfill(command(order, started.subOrderVersion(), Map.of(a, 2, b, 1)), "F2-OLD"));
        assertConflict(() -> done(order, "F2-OVER", Map.of(a, 3, b, 1)));
        assertEquals("COMPLETED", done(order, "F2", Map.of(a, 2, b, 1)).subOrderStatus());

        // 剩下的全退：取整的零头一起退掉
        var preview = refunds.preview(REFUND, order.subOrderNo(), null, List.of(new LineQty(a, 2), new LineQty(b, 1)));
        assertEquals(TOTAL - 3_300, preview.refundableMinor());
        var rest = refunds.refund(REFUND, lines(order, "RF-2", new LineQty(a, 2), new LineQty(b, 1)));
        assertEquals(TOTAL - 3_300, rest.amountMinor());
        settleCardRefunds(order);
        assertEquals("REFUNDED|" + TOTAL, state(order));
        assertEquals("FULL", progress(order));
        var seen = store.get("E1", "S1", order.subOrderNo());
        assertEquals("REFUNDED|" + TOTAL + "|" + TOTAL, seen.status() + "|" + seen.totalMinor() + "|" + seen.paidMinor(),
                "paidMinor 是收进来的合计，退款不减");
        assertEquals(TOTAL, seen.refundedMinor());
        assertEquals("3|10050", refundedLine(a), "行上记的是这一行实付的金额");
        assertEquals("1|20050", refundedLine(b));
        assertTrue(stock.calls.isEmpty(), "服务单从头到尾不碰库存：" + stock.calls);
    }

    /** 没做的都退了、做过的都做完了：不会再有人来记履约，退款到账时就完成 */
    @Test
    void refundingEverythingStillToDoCompletesTheOrder() {
        var order = place("W-REST");
        cashIn(order, TOTAL);
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        done(order, "F-REST", Map.of(a, 2));

        refunds.refund(REFUND, lines(order, "RF-REST", new LineQty(a, 1), new LineQty(b, 1)));

        assertEquals("COMPLETED", state(order).split("\\|")[0]);
        assertEquals(1, eventsOf(order, "SUB_ORDER_COMPLETED").size());
    }

    /** 自送任务也在 ord_fulfillment，待交付的服务也在 ord_fulfillment_unit：各看各的，互不挡、互不改 */
    @Test
    void deliveriesOfOtherKindsInTheSameTablesAreLeftAlone() {
        var order = place("W-SHARED");
        cashIn(order, TOTAL);
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        jdbc.update("INSERT INTO ord_fulfillment(tenant_no,fulfillment_no,entity_no,store_no,store_order_no,"
                + "source_system,source_type,source_no,fulfillment_kind,status,stage) VALUES('MAIN','DT-SHARED','E1','S1',?,'SELF',"
                + "'SUB_ORDER',?,'SELF_DELIVERY','PENDING','ASSIGNED')", order.subOrderNo(), order.subOrderNo());

        assertEquals("PARTIAL", done(order, "F-SHARED-1", Map.of(a, 1)).status());
        assertEquals("DOING|1.000000|INDUSTRY_ORDER", jdbc.queryForObject("SELECT CONCAT_WS('|',state,done_qty,"
                + "source_kind) FROM ord_fulfillment_unit WHERE order_item_id=?", String.class, a));
        assertTrue(new OrderLineDelivery(mapper(OrderItemMapper.class),
                mapper(FulfillmentUnitMapper.class))
                .services(List.of(mapper(StoreOrderMapper.class).selectOne(
                        Wrappers.<OrdSubOrder>query()
                                .eq("store_order_no", order.subOrderNo())))).isEmpty(), "不能列成待认领的服务");
        var last = done(order, "F-SHARED-2", Map.of(a, 3, b, 1));
        assertEquals("VERIFIED", last.status());
        assertEquals(last.fulfillmentNo(), done(order, "F-SHARED-2", Map.of(a, 3, b, 1), last.subOrderVersion() - 1)
                .fulfillmentNo(), "同一个键重放，拿回同一张");
        fulfillments.recover(200);
        assertEquals("PENDING|ASSIGNED", jdbc.queryForObject("SELECT CONCAT_WS('|',status,stage) FROM ord_fulfillment"
                + " WHERE fulfillment_no='DT-SHARED'", String.class));

        // 顾客确认收货要先有一张出过库的交付单：分两次交付只有最后那张算
        var subs = mapper(StoreOrderMapper.class);
        assertEquals(0, subs.countIndustryFulfillmentReceipts("MAIN", "E1", "S1", order.orderNo(), order.subOrderNo()));
        jdbc.update("UPDATE ord_fulfillment SET inventory_receipt_json='{}' WHERE store_order_no=?", order.subOrderNo());
        assertEquals(1, subs.countIndustryFulfillmentReceipts("MAIN", "E1", "S1", order.orderNo(), order.subOrderNo()));
    }

    /** 退款还在处理：份数占着但不算退成，订单行不动；到账后才记，重复到账不重复记 */
    @Test
    void pendingRefundHoldsTheQuantityAndOnlyCountsOnceItArrives() {
        var order = place("W-PENDING");
        assertTrue(settlements.attachCollection(link(order, "PYO-PENDING", TOTAL)));
        long a = item(order, "SKU-S1");
        collectionRefunds.status = "PROCESSING";

        var pending = refunds.refund(REFUND, lines(order, "RF-P", new LineQty(a, 2)));
        assertEquals("0|0", refundedLine(a));
        assertEquals(1, refunds.preview(REFUND, order.subOrderNo(), null, List.of()).lines().stream()
                .filter(l -> l.orderItemId() == a).findFirst().orElseThrow().refundableQty(), "在途的两份不能再退");
        assertThrows(BizException.class, () -> refunds.refund(REFUND, lines(order, "RF-P2", new LineQty(a, 2))));

        String refundNo = jdbc.queryForObject("SELECT authority_proof FROM ord_refund_obligation WHERE execution_no=?",
                String.class, pending.refundNo());
        for (int i = 0; i < 2; i++) {
            settlements.recordCollectionRefund("PYO-PENDING", refundNo, pending.amountMinor(),
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1");
        }
        assertEquals("2|6700", refundedLine(a));
        assertEquals("FULFILLING", state(order).split("\\|")[0]);
        assertEquals(1, eventsOf(order, "STORE_ORDER_REFUNDED").size());
    }

    /** 一次退款跨两笔收款、其中一笔没退成：份数不记，同样几行再退只补差额 */
    @Test
    void partlyFailedLineRefundIsContinuedForTheDifferenceOnly() {
        var order = place("W-FAIL");
        assertTrue(settlements.attachCollection(link(order, "PYO-FAIL", 20_000)));
        cashIn(order, 10_100);
        long b = item(order, "SKU-S2");
        collectionRefunds.status = "FAILED";
        collectionRefunds.failCode = "CHANNEL_REJECTED";

        var failed = refunds.refund(REFUND, lines(order, "RF-F1", new LineQty(b, 1)));
        long arrived = refundedMinor(order);
        assertEquals("0|0", refundedLine(b));
        assertTrue(arrived < failed.amountMinor(), "有一笔没退成");

        collectionRefunds.status = "SUCCEEDED";
        collectionRefunds.failCode = null;
        var again = refunds.refund(REFUND, lines(order, "RF-F2", new LineQty(b, 1)));
        assertEquals(20_000 - arrived, again.amountMinor());
        assertEquals("1|20000", refundedLine(b));
        assertEquals(20_000, refundedMinor(order));
    }

    /** 退款成功的事件比应答先到（应答是成功、处理中、超时三种）：份数都要记上，且只记一次，同几份不能再退 */
    @Test
    void refundEventArrivingBeforeTheReplyStillCountsThePieces() {
        for (String reply : List.of("SUCCEEDED", "PROCESSING", "TIMEOUT")) {
            var order = place("W-EARLY-" + reply);
            String payOrderNo = "PYO-EARLY-" + reply;
            assertTrue(settlements.attachCollection(link(order, payOrderNo, TOTAL)));
            long a = item(order, "SKU-S1");
            collectionRefunds.arrives = (pay, refundNo, amount) -> settlements.recordCollectionRefund(pay, refundNo, amount,
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1");
            collectionRefunds.status = "TIMEOUT".equals(reply) ? "SUCCEEDED" : reply;
            collectionRefunds.fails = "TIMEOUT".equals(reply) ? new IllegalStateException("read timed out") : null;

            var done = refunds.refund(REFUND, lines(order, "RF-E-" + reply, new LineQty(a, 3)));
            if ("TIMEOUT".equals(reply)) {
                assertEquals("0|0", refundedLine(a), "还不知道退款号，份数先占着");
                assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refunds.refund(REFUND,
                        lines(order, "RF-E-AGAIN", new LineQty(a, 1))));
                collectionRefunds.fails = null;
                refunds.get(REFUND, order.subOrderNo(), done.refundNo());
            }
            assertEquals("3|10000", refundedLine(a), reply);
            assertEquals(10_000, refundedMinor(order), reply);
            assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refunds.refund(REFUND,
                    lines(order, "RF-E2-" + reply, new LineQty(a, 1))));
            assertEquals(1, eventsOf(order, "STORE_ORDER_REFUNDED").size(), reply);
        }
    }

    /** 退 2 份只退成一部分，之后换份数再退：已付出的钱都抵掉；失败那笔后来又到，不多记份数、钱留给下一次抵 */
    @Test
    void changingThePiecesAfterAPartialFailureDeductsWhatWasRefunded() {
        var order = place("W-GROW");
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        var two = failedPart(order, "PYO-GROW", 2_000, new LineQty(a, 2));
        assertEquals(1_300, preview(order, new LineQty(a, 1)), "只退 1 份：33 元里 20 元已付出");
        assertEquals(8_000, refunds.refund(REFUND, lines(order, "RF-G2", new LineQty(a, 3))).amountMinor());
        assertEquals("3|10000", refundedLine(a));
        assertEquals(10_000, refundedMinor(order));

        settlements.recordCollectionRefund("PYO-GROW", failedProof(two), 4_700, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1");
        assertEquals("3|10000", refundedLine(a), "上一次的份数已算在后一次里");
        assertEquals("0|0", refundedLine(b));
        assertEquals(TOTAL - 14_700, preview(order, new LineQty(b, 1)));
    }

    /** 接着退的那次还在途时再退别的份数：同一笔已付出的钱只抵一次；在途那次失败后，行上金额仍等于付出去的钱 */
    @Test
    void moneyAlreadyRefundedIsDeductedOnlyOnceWhileTheNextRefundIsInFlight() {
        for (String outcome : List.of("SUCCEEDED", "FAILED")) {
            var order = place("W-CHAIN-" + outcome);
            String pay = "PYO-CHAIN-" + outcome;
            long a = item(order, "SKU-S1");
            failedPart(order, pay, 2_000, new LineQty(a, 1));

            collectionRefunds.status = "PROCESSING";
            var second = refunds.refund(REFUND, lines(order, "RF-C2-" + outcome, new LineQty(a, 1)));
            assertEquals(1_300, second.amountMinor());
            assertEquals(3_400, preview(order, new LineQty(a, 1)), "20 元已经给在途那次抵了");
            collectionRefunds.status = "SUCCEEDED";
            refunds.refund(REFUND, lines(order, "RF-C3-" + outcome, new LineQty(a, 1)));
            assertEquals("1|3400", refundedLine(a));

            collectionRefunds.status = outcome;
            collectionRefunds.failCode = "FAILED".equals(outcome) ? "CHANNEL_REJECTED" : null;
            if ("SUCCEEDED".equals(outcome)) {
                settlements.recordCollectionRefund(pay, proof(second.refundNo()), 1_300, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1");
                assertEquals("2|6700", refundedLine(a));
                assertEquals(6_700, refundedMinor(order));
            } else {
                jdbc.update("UPDATE ord_refund_obligation SET state='FAILED' WHERE execution_no=?", second.refundNo());
                assertEquals("1|3400", refundedLine(a));
                // 第 2 份按累计 67 元算还差 33，再抵掉 20
                assertEquals(1_300, preview(order, new LineQty(a, 1)));
            }
        }
    }

    /** 没退成又被重试取代的那次：之后别的行只退成一部分，不能拿那边付出的钱给自己记份数 */
    @Test
    void supersededRefundNeverTakesMoneyPaidForOtherLines() {
        var order = place("W-VOID");
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        assertTrue(settlements.attachCollection(link(order, "PYO-VOID-1", 18_100)));
        failedPart(order, "PYO-VOID-2", 10_000, 2_000, new LineQty(a, 1));
        assertEquals(1_300, refunds.refund(REFUND, lines(order, "RF-O2", new LineQty(a, 1))).amountMinor());
        assertEquals("1|3300", refundedLine(a));

        // 乙 200 元：先退成链接 2 剩的 87 元，链接 1 的 113 元没退成
        collectionRefunds.arrives = (pay, no, amount) -> collectionRefunds.status = pay.endsWith("-1") ? "FAILED" : "SUCCEEDED";
        refunds.refund(REFUND, lines(order, "RF-O3", new LineQty(b, 1)));
        assertEquals(12_000, refundedMinor(order));
        assertEquals("1|3300", refundedLine(a), "甲没有人再要求退");
        assertEquals("0|0", refundedLine(b));

        collectionRefunds.arrives = null;
        collectionRefunds.status = "SUCCEEDED";
        assertEquals(11_300, refunds.refund(REFUND, lines(order, "RF-O4", new LineQty(b, 1))).amountMinor());
        assertEquals("1|20000", refundedLine(b));
        assertEquals("1|3300", refundedLine(a));
        assertEquals(23_300, refundedMinor(order));
    }

    /** 渠道一直拒绝其中一笔：已付够的那几份改成单独退，不再付钱也能记上份数，不会没有出口 */
    @Test
    void piecesAlreadyPaidForAreRecordedWithoutPayingAgain() {
        var order = place("W-ENOUGH");
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        // 最近的收款先退：链接 2 的 200 元退成，链接 1 的 33 元一直被拒
        assertTrue(settlements.attachCollection(link(order, "PYO-ENOUGH-1", TOTAL - 20_000)));
        assertTrue(settlements.attachCollection(link(order, "PYO-ENOUGH-2", 20_000)));
        collectionRefunds.arrives = (pay, no, amount) -> collectionRefunds.status = pay.endsWith("-1") ? "FAILED" : "SUCCEEDED";
        refunds.refund(REFUND, lines(order, "RF-N1", new LineQty(a, 1), new LineQty(b, 1)));
        assertEquals(20_000, refundedMinor(order));
        assertEquals("0|0", refundedLine(b));

        assertCode(ErrorCode.CONFLICT, () -> refunds.refund(REFUND, lines(order, "RF-N2", new LineQty(a, 1))));
        assertTrue(refunds.preview(REFUND, order.subOrderNo(), null, List.of(new LineQty(b, 1))).legs().isEmpty());
        var only = lines(order, "RF-N3", new LineQty(b, 1));
        assertEquals("0|0|false", brief(refunds.refund(REFUND, only)));
        assertEquals("0|0|true", brief(refunds.refund(REFUND, only)), "同键重放不再记一次");
        assertEquals("1|20000", refundedLine(b));
        assertEquals("0|0", refundedLine(a));
        assertEquals(20_000, refundedMinor(order), "没有再付钱");

        collectionRefunds.arrives = null;
        collectionRefunds.status = "SUCCEEDED";
        assertEquals(3_300, refunds.refund(REFUND, lines(order, "RF-N4", new LineQty(a, 1))).amountMinor());
        assertEquals("1|3300", refundedLine(a));
    }

    private static String brief(StoreOrderRefundService.RefundResult r) {
        return r.amountMinor() + "|" + r.legs().size() + "|" + r.replayed();
    }

    /** 两次同时在途：后一次全失败，前一次只退成一部分，不能拿前一次付出的钱给后一次记份数 */
    @Test
    void failedLatestRefundNeverUsesMoneyPaidByAnUnfinishedEarlierOne() {
        var order = place("W-BOTH");
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        assertTrue(settlements.attachCollection(link(order, "PYO-BOTH-1", TOTAL - 4_000)));
        assertTrue(settlements.attachCollection(link(order, "PYO-BOTH-2", 4_000)));
        collectionRefunds.status = "PROCESSING";
        var first = refunds.refund(REFUND, lines(order, "RF-B1", new LineQty(b, 1)));
        collectionRefunds.status = "FAILED";
        refunds.refund(REFUND, lines(order, "RF-B2", new LineQty(a, 1)));

        // 前一次：40 元退成，160 元失败
        settlements.recordCollectionRefund("PYO-BOTH-2", first.legs().getFirst().refundNo(), 4_000,
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1");
        jdbc.update("UPDATE ord_refund_obligation SET next_attempt_at=0 WHERE execution_no=? AND state='PROCESSING'",
                first.refundNo());
        refunds.reconcile(10);
        assertEquals(4_000, refundedMinor(order));
        assertEquals("0|0", refundedLine(a), "后一次失败了，没有付出过钱");
        assertEquals("0|0", refundedLine(b));
    }

    /** 接着退又失败、先前失败的那笔晚到：付出的钱够最近一次要退的份数，就记上，不留在退不动的状态 */
    @Test
    void lateSuccessThatCoversTheLatestRefundRecordsItsPieces() {
        var order = place("W-COVER");
        long a = item(order, "SKU-S1");
        var first = failedPart(order, "PYO-COVER", 2_000, new LineQty(a, 2));
        collectionRefunds.status = "FAILED";
        collectionRefunds.failCode = "CHANNEL_REJECTED";
        var again = refunds.refund(REFUND, lines(order, "RF-V2", new LineQty(a, 2)));
        assertEquals(4_700, again.amountMinor());
        assertEquals("0|0", refundedLine(a));

        settlements.recordCollectionRefund("PYO-COVER", failedProof(first), 4_700, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1");
        assertEquals("2|6700", refundedLine(a), "两次要退的是同样 2 份，只记一次");
        assertEquals(6_700, refundedMinor(order));
        collectionRefunds.status = "SUCCEEDED";
        collectionRefunds.failCode = null;
        assertEquals(3_300, refunds.refund(REFUND, lines(order, "RF-V3", new LineQty(a, 1))).amountMinor());
        assertEquals("3|10000", refundedLine(a));
    }

    /** 先付款链接、后现金 {@code cashMinor}：按行退时现金那笔退成、链接那笔没退成 */
    private StoreOrderRefundService.RefundResult failedPart(IndustryOrderPort.Result order, String payOrderNo, long cashMinor,
            LineQty line) {
        return failedPart(order, payOrderNo, TOTAL - cashMinor, cashMinor, line);
    }

    private StoreOrderRefundService.RefundResult failedPart(IndustryOrderPort.Result order, String payOrderNo, long linkMinor,
            long cashMinor, LineQty line) {
        assertTrue(settlements.attachCollection(link(order, payOrderNo, linkMinor)));
        cashIn(order, cashMinor);
        collectionRefunds.status = "FAILED";
        collectionRefunds.failCode = "CHANNEL_REJECTED";
        var result = refunds.refund(REFUND, lines(order, "RF-FP-" + payOrderNo, line));
        assertEquals(cashMinor, refundedMinor(order));
        collectionRefunds.status = "SUCCEEDED";
        collectionRefunds.failCode = null;
        return result;
    }

    private long preview(IndustryOrderPort.Result order, LineQty line) {
        return refunds.preview(REFUND, order.subOrderNo(), null, List.of(line)).legs().stream()
                .mapToLong(StoreOrderRefundService.PlanLeg::amountMinor).sum();
    }

    private String failedProof(StoreOrderRefundService.RefundResult refund) {
        return jdbc.queryForObject("SELECT authority_proof FROM ord_refund_obligation WHERE execution_no=?"
                + " AND state='FAILED'", String.class, refund.refundNo());
    }

    private String proof(String executionNo) {
        return jdbc.queryForObject("SELECT authority_proof FROM ord_refund_obligation WHERE execution_no=?", String.class,
                executionNo);
    }

    /** 分两次退完：先退完的那一行，零头在最后一次补到行上，行合计等于订单已退 */
    @Test
    void tailsOfLinesRefundedEarlierAreRecordedWithTheLastRefund() {
        var order = place("W-TAIL");
        cashIn(order, TOTAL);
        long a = item(order, "SKU-S1"), b = item(order, "SKU-S2");
        refunds.refund(REFUND, lines(order, "RF-T1", new LineQty(a, 3)));
        assertEquals("3|10000", refundedLine(a));
        assertEquals(TOTAL - 10_000, refunds.refund(REFUND, lines(order, "RF-T2", new LineQty(b, 1))).amountMinor());
        assertEquals("3|10050", refundedLine(a));
        assertEquals("1|20050", refundedLine(b));
        assertEquals("REFUNDED|" + TOTAL, state(order));
    }

    /** 到点关单时另一边正在记部分现金：关单要等那边提交再看，不把收到的钱留在已取消的单上 */
    @Test
    void timeoutWaitsForACollectionThatIsBeingRecorded() throws Exception {
        var order = place("W-RACE");
        var recorded = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var cashier = pool.submit(() -> new TransactionTemplate(tx).executeWithoutResult(t -> {
                cashIn(order, 100);
                recorded.countDown();
                sleep(1_500);
            }));
            assertTrue(recorded.await(20, java.util.concurrent.TimeUnit.SECONDS));
            var closer = pool.submit(() -> close(order));
            cashier.get(30, java.util.concurrent.TimeUnit.SECONDS);
            closer.get(30, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals("WAIT_PAY|0", state(order));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void lineRefundRejectsForeignLinesTooManyPiecesAndMismatchedAmounts() {
        var order = place("W-BAD");
        var other = place("W-BAD-OTHER");
        cashIn(order, TOTAL);
        long a = item(order, "SKU-S1");
        assertCode(ErrorCode.BAD_REQUEST, () -> refunds.refund(REFUND,
                lines(order, "BAD-1", new LineQty(item(other, "SKU-S1"), 1))));
        assertCode(ErrorCode.BAD_REQUEST, () -> refunds.refund(REFUND,
                lines(order, "BAD-2", new LineQty(a, 1), new LineQty(a, 1))));
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refunds.refund(REFUND,
                lines(order, "BAD-3", new LineQty(a, 4))));
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refunds.refund(REFUND,
                new RefundCmd(order.subOrderNo(), 3_400L, "客人不做了", "BAD-4", List.of(new LineQty(a, 1)))));
        assertEquals("0|0", refundedLine(a));
        assertEquals(0, refundedMinor(order));
    }

    /** 行业按门店现价建的到店单（美业默认走这条）也能按行退；行业按行查得到退了几份。只按金额退的不动份数 */
    @Test
    void storePricedServiceOrderIsRefundedByLineToo() {
        when(context.getBean(GoodsQueryPort.class).bookingSnapshot("E1", "S1", "SKU-A"))
                .thenReturn(sku("SKU-A", "G-A", 2_500));
        var order = store.create(new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand("E1", "S1", "U1",
                "BEAUTY", Fulfillments.STORE_VERIFY, "BTSU-LINE", "K-BTSU-LINE", "TWD",
                List.of(new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line("BTSL-1", "SKU-A", null, 2, 5_000),
                        new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line("BTSL-2", "SKU-A", null, 1, 2_500)), 0));
        String no = order.storeOrderNo();
        assertEquals("STORE_SALE", jdbc.queryForObject("SELECT admission_kind FROM ord_store_order WHERE store_order_no=?",
                String.class, no));
        cash.record(new OfflineRecordService.Scope("E1", "S1", "U1"), new OfflineRecordService.RecordCmd(
                "CASH-" + UUID.randomUUID(), 7_500, "TWD", "CASH", no, null, null, null));

        var lines = refunds.preview(REFUND, no, null, List.of()).lines();
        assertEquals(List.of(2, 1), lines.stream().map(StoreOrderRefundService.RefundableLine::refundableQty).toList());
        refunds.refund(REFUND, new RefundCmd(no, 100L, "补偿", "RF-SP-1", List.of()));
        var port = new ai.neargo.shop.trade.port.IndustryOrderRefundPortImpl(refunds,
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper.class),
                new StaticListableBeanFactory().getBeanProvider(ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.class),
                stock, null, JsonMapper.builder().build(), amendments());
        assertEquals(List.of(0, 0), port.items("E1", "S1", no).stream().map(i -> i.refundedQuantity()).toList());

        assertEquals(2_500, refunds.refund(REFUND, new RefundCmd(no, null, "只做一项", "RF-SP-2",
                List.of(new LineQty(lines.getFirst().orderItemId(), 1)))).amountMinor());
        assertEquals(List.of("BTSL-1|1", "BTSL-2|0"), port.items("E1", "S1", no).stream()
                .map(i -> i.sourceBatchNo() + "|" + i.refundedQuantity()).toList());
        // 每行实付与按份退掉的钱；只按金额退的 100 分不到行上
        assertEquals(List.of("5000|2500", "2500|0"), port.items("E1", "S1", no).stream()
                .map(i -> i.paidMinor() + "|" + i.refundedMinor()).toList());
        assertEquals(2_600, store.get("E1", "S1", no).refundedMinor());

        // 按份退又给了金额：对不上就拒绝，一分不退；对得上照退，同一个键重放不多退
        long second = port.items("E1", "S1", no).get(1).orderItemId();
        assertEquals(ErrorCode.AFTERSALE_AMOUNT_INVALID, org.junit.jupiter.api.Assertions.assertThrows(BizException.class,
                () -> port.refund(both(no, second, 2_000L, "RF-SP-3"))).errorCode());
        assertEquals(2_600, store.get("E1", "S1", no).refundedMinor());
        assertEquals(2_500, port.refund(both(no, second, 2_500L, "RF-SP-4")).amountMinor());
        port.refund(both(no, second, 2_500L, "RF-SP-4"));
        assertEquals(5_100, store.get("E1", "S1", no).refundedMinor());
    }

    /**
     * 整桌附加费从规则走到退款（零售-整桌附加费只读接口 §8）：规则存进计价定义表，算出来的费用一项一行进门店订单，
     * 课税别是规则的；菜退完、费用没退，单还是已付，退完费用才算整单退款。费用累计那几张表这个库里没有，读到就会报错。
     */
    @Test
    void tableFeesArePricedByRuleAndKeptAsTheirOwnTaxedLines() {
        var fees = feeRules();
        var other = new PricingSourceFactsPort.Scope("MAIN", "E1", "S2");
        saveFee(fees, SCOPE, "FEE-TEA", -1, tea(1_000), "DISABLED");
        saveFee(fees, SCOPE, "FEE-TEA", 0, tea(1_000), "ACTIVE");
        var tea = saveFee(fees, SCOPE, "FEE-TEA", 1, tea(2_000), "ACTIVE");
        saveFee(fees, other, "FEE-TEA", -1, tea(9_900), "ACTIVE");
        saveFee(fees, SCOPE, "FEE-SERVICE", -1, new Definition(Kind.SERVICE, Method.PERCENT, "TABLE", "TWD", 0, 1_000,
                TaxClass.STANDARD), "ACTIVE");
        assertEquals(List.of("1|DISABLED", "2|DISABLED", "3|ACTIVE"), jdbc.queryForList("SELECT CONCAT_WS('|',version_no,"
                + "status) FROM ord_pricing_definition WHERE definition_kind='FEE_RULE' AND store_no='S1'"
                + " AND template_code='FEE-TEA' ORDER BY version_no", String.class));

        var query = new IndustryTableFeePort.Query(SCOPE, "TWD", List.of(new IndustryTableFeePort.Line("D1", 20_000, null)),
                List.of(new Fee("FEE-SERVICE", null, Kind.SERVICE, BigDecimal.ONE, "TABLE", null),
                        new Fee("FEE-TEA", tea.revisionNo(), Kind.TEA, BigDecimal.valueOf(4), "PERSON", null)));
        var port = new ai.neargo.shop.trade.port.IndustryTableFeePortImpl(fees, context.getBean(CashSteps.class));
        var quote = port.quote(query);
        assertEquals(List.of(2_000L, 8_000L), quote.fees().stream().map(f -> f.amountMinor()).toList());
        assertEquals(quote, port.quote(query));

        context.getBean(StoreOrderMysqlTest.FakeInvoices.class).settings =
                new ai.neargo.shop.spi.invoice.InvoicePort.StoreSettings("TAXABLE", "MANUAL");
        var service = quote.fees().getFirst();
        var perHead = quote.fees().getLast();
        String no = store.create(new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand("E1", "S1", "U1", "FOOD",
                Fulfillments.DINE_IN, "FSET-FEE", "K-FSET-FEE", "TWD", List.of(
                        new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line("B1", "SKU-DISH", "牛肉麵", 1, 20_000),
                        new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line(null, null, "服务费", 1,
                                service.amountMinor(), service.taxClass()),
                        new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line(null, null, "茶位", 1,
                                perHead.amountMinor(), perHead.taxClass())), 0)).storeOrderNo();
        assertEquals(List.of("牛肉麵|STANDARD|B1", "服务费|STANDARD", "茶位|EXEMPT"), jdbc.queryForList("SELECT CONCAT_WS('|',"
                + "title,tax_class,source_batch_no) FROM ord_item WHERE store_order_no=? ORDER BY id", String.class, no));

        cash.record(new OfflineRecordService.Scope("E1", "S1", "U1"), new OfflineRecordService.RecordCmd(
                "CASH-" + UUID.randomUUID(), 30_000, "TWD", "CASH", no, null, null, null));
        assertEquals("PAID", store.get("E1", "S1", no).status());
        assertEquals(List.of("TAXABLE|20000", "TAXABLE|2000", "EXEMPT|8000"), context.getBean(
                ai.neargo.shop.invoicebridge.port.SubOrderInvoiceSourcePortImpl.class).load(
                        new ai.neargo.shop.spi.invoice.InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", no)
                .lines().stream().map(l -> l.taxType() + "|" + l.amountMinor()).toList());
        refunds.refund(REFUND, new RefundCmd(no, 20_000L, "菜全退了", "RF-FEE-1", List.of()));
        assertEquals("PAID", store.get("E1", "S1", no).status());
        refunds.refund(REFUND, new RefundCmd(no, null, "附加费也退", "RF-FEE-2", List.of()));
        assertEquals("REFUNDED", store.get("E1", "S1", no).status());
    }

    private PricingFeeRuleService feeRules() {
        return new ai.neargo.shop.trade.service.impl.PricingFeeRuleServiceImpl(
                new ai.neargo.shop.trade.mapper.PricingFeeRuleMapper(StoreOrderMysqlTest.Db.ds),
                JsonMapper.builder().build(), context.getBean(CashSteps.class),
                new PricingDefinitions(mapper(PricingDefinitionMapper.class)), new Receipts());
    }

    private PricingFeeFacts.Rule saveFee(PricingFeeRuleService fees, PricingSourceFactsPort.Scope scope, String no,
            long version, Definition definition, String status) {
        return new TransactionTemplate(tx).execute(t -> fees.save(scope, "U1", no,
                new PricingFeeRuleService.SaveReq(version, definition, status, "附加费"), UUID.randomUUID().toString()));
    }

    private static Definition tea(long perHead) {
        return new Definition(Kind.TEA, Method.PER_QUANTITY, "PERSON", "TWD", perHead, null, TaxClass.EXEMPT);
    }

    /** 服务单里随单卖的实物（TDD-美业随单买商品）：建单锁、付清扣、按行退才还；服务行从不碰库存；取消放回、缺货不建 */
    @Test
    void goodsSoldWithServicesLockDeductAndRestoreStock() {
        var goodsPort = context.getBean(ai.neargo.shop.spi.product.GoodsQueryPort.class);
        when(goodsPort.bookingSnapshot("E1", "S1", "SKU-CREAM")).thenReturn(new GoodsQueryPort.SkuSnapshot("SKU-CREAM",
                "G-CREAM", "E1", "修護霜", null, null, ai.neargo.shop.spi.product.GoodsTypes.NORMAL, null, 3_000, 10, true,
                List.of(), null, null, null, null, null, "S1"));
        when(goodsPort.bookingSnapshot("E1", "S1", "SKU-S1")).thenReturn(sku("SKU-S1", "G-S1", 5_000));
        String no = serviceWithGoods("BTSU-GOODS").storeOrderNo();
        assertEquals(1, stock.callsOf(no).size());
        assertTrue(stock.callsOf(no).getFirst().endsWith(":SKU-CREAM*2@S1"), stock.callsOf(no)::toString);
        cash.record(new OfflineRecordService.Scope("E1", "S1", "U1"), new OfflineRecordService.RecordCmd(
                "CASH-" + UUID.randomUUID(), 11_000, "TWD", "CASH", no, null, null, null));
        assertTrue(stock.callsOf(no).getLast().startsWith("confirm:"), stock.callsOf(no)::toString);

        var lines = refunds.preview(REFUND, no, null, List.of()).lines();
        assertEquals(List.of("SERVICE", "NORMAL"),
                lines.stream().map(StoreOrderRefundService.RefundableLine::goodsType).toList());
        int before = stock.calls.size();
        refunds.refund(REFUND, new RefundCmd(no, null, "只退服务", "RF-G-1",
                List.of(new LineQty(lines.getFirst().orderItemId(), 1))));
        assertEquals(before, stock.calls.size(), "退服务行不动库存");
        refunds.refund(REFUND, new RefundCmd(no, null, "退一瓶", "RF-G-2",
                List.of(new LineQty(lines.getLast().orderItemId(), 1))));
        assertEquals(List.of("SKU-CREAM*1@S1"), stock.calls.subList(before, stock.calls.size()).stream()
                .filter(call -> call.startsWith("restore:")).map(call -> call.substring(call.lastIndexOf(':') + 1)).toList());

        String dropped = serviceWithGoods("BTSU-GOODS-2").storeOrderNo();
        store.cancel("E1", "S1", "U1", dropped, "改項目");
        assertTrue(stock.callsOf(dropped).getLast().startsWith("release:"), stock.callsOf(dropped)::toString);

        stock.shortSkus.add("SKU-CREAM");
        try {
            assertCode(ErrorCode.STOCK_SHORT_ITEMS, () -> serviceWithGoods("BTSU-GOODS-3"));
        } finally {
            stock.shortSkus.remove("SKU-CREAM");
        }
    }

    private ai.neargo.shop.spi.trade.IndustryStoreOrderPort.View serviceWithGoods(String clientNo) {
        return store.create(new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand("E1", "S1", "U1",
                "BEAUTY", Fulfillments.STORE_VERIFY, clientNo, "K-" + clientNo, "TWD",
                List.of(new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line("BTSL-G", "SKU-S1", null, 1, 5_000),
                        new ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line("BTGL-G", "SKU-CREAM", null, 2, 6_000)), 0));
    }

    private static ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command both(String no, long line, Long amount,
            String key) {
        return new ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command("E1", "S1", "U1", no,
                List.of(new ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Line(line, 1)), amount, "一点没做", key);
    }

    /** 正在当面收款或已收了一部分：到点不关；撤掉收款之后才关，发取消事件 */
    @Test
    void timeoutLeavesAnOrderBeingCollectedAloneAndClosesItOnceNothingIsInFlight() {
        var collecting = place("W-CLOSE");
        var attempt = terminal.create(TILL, collecting.subOrderNo(),
                new StoreTerminalPaymentService.CreateCmd("CARD-CLOSE", "P3-01", null, "TWD"));
        close(collecting);
        assertEquals("WAIT_PAY|0", state(collecting));
        terminalPay.pay(attempt.attemptNo(), TOTAL);
        terminal.get(TILL, collecting.subOrderNo(), attempt.attemptNo(), true);
        assertEquals("FULFILLING|0", state(collecting));

        var partly = place("W-CLOSE-PART");
        cashIn(partly, 100);
        close(partly);
        assertEquals("WAIT_PAY|0", state(partly), "已收了一部分款也不关");

        var idle = place("W-CLOSE-IDLE");
        close(idle);
        assertEquals("CANCELLED|0", state(idle));
        assertEquals(1, eventsOf(idle, "STORE_ORDER_CANCELLED").size());
        same(idle, eventsOf(idle, "STORE_ORDER_CANCELLED").getFirst());
    }

    /** 行业自己看单、取消（送审后又改项目）：没收钱的能取消、重复取消原样返回；刷卡进行中、已收一部分、已付清的都拒 */
    @Test
    void industryReadsAndCancelsItsOwnUnpaidOrderOnly() {
        var idle = place("W-CANCEL");
        assertEquals("AWAITING_PAYMENT", store.get("E1", "S1", idle.subOrderNo()).status());
        for (int i = 0; i < 2; i++) {
            assertEquals("CANCELLED", store.cancel("E1", "S1", "U1", idle.subOrderNo(), "改项目").status());
        }
        assertEquals("CLOSED", jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?",
                String.class, idle.orderNo()));
        assertEquals(1, eventsOf(idle, "STORE_ORDER_CANCELLED").size());
        assertEquals("CANCEL", JsonMapper.builder().build().readTree(eventsOf(idle, "STORE_ORDER_CANCELLED").getFirst())
                .path("event").asText());
        assertCode(ErrorCode.NOT_FOUND, () -> store.cancel("E1", "S2", "U1", idle.subOrderNo(), "别家门店"));

        var partly = place("W-CANCEL-PART");
        cashIn(partly, 100);
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> store.cancel("E1", "S1", "U1", partly.subOrderNo(), "改项目"));
        var card = place("W-CANCEL-CARD");
        terminal.create(TILL, card.subOrderNo(),
                new StoreTerminalPaymentService.CreateCmd("CARD-CANCEL", "P3-01", null, "TWD"));
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS,
                () -> store.cancel("E1", "S1", "U1", card.subOrderNo(), "改项目"));
        assertEquals("WAIT_PAY|0", state(partly));
        assertEquals("WAIT_PAY|0", state(card));

        cashIn(partly, TOTAL - 100);
        assertEquals("PAID", store.get("E1", "S1", partly.subOrderNo()).status());
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> store.cancel("E1", "S1", "U1", partly.subOrderNo(), "改项目"));
    }

    /** 取消之后才到账：钱记成异常收款等退回，订单不复活，也不发付款事件 */
    @Test
    void moneyArrivingAfterCancellationIsHeldAsAbnormal() {
        var order = place("W-LATE");
        close(order);
        assertTrue(settlements.attachCollection(link(order, "PYO-W-LATE", TOTAL)));
        assertEquals("CANCELLED|0", state(order));
        assertTrue(eventsOf(order, "STORE_ORDER_PAID").isEmpty());
        assertEquals("LATE", jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no='PYO-W-LATE'",
                String.class));
        // 晚到的由定时任务原路退回，不算订单退款、不发退款事件
        new ai.neargo.shop.paybridge.LateCollectionReturnJob(context.getBean(
                ai.neargo.shop.trade.mapper.OfflinePaymentMapper.class), settlements, collectionRefunds, java.time.Clock.systemUTC()).run(null);
        assertEquals(List.of("PYO-W-LATE/" + TOTAL + "/"
                + ai.neargo.shop.paybridge.LateCollectionReturnJob.outRefundNo("PYO-W-LATE", 0)), collectionRefunds.calls);
        assertEquals("CANCELLED|0", state(order));
        assertTrue(eventsOf(order, "STORE_ORDER_REFUNDED").isEmpty());
    }

    /** 付清之后又到一笔：记异常，不改已付、不再发付款事件 */
    @Test
    void secondPaymentAfterFullPaymentIsAbnormalToo() {
        var order = place("W-DUP");
        cashIn(order, TOTAL);
        assertTrue(settlements.attachCollection(link(order, "PYO-W-DUP", TOTAL)));
        assertEquals("FULFILLING|0", state(order));
        assertEquals(1, eventsOf(order, "STORE_ORDER_PAID").size());
        assertEquals(1, abnormalPayments.list("E1", "S1", false, 200).stream()
                .filter(i -> order.subOrderNo().equals(i.storeOrderNo())).count());
    }

    // ------------------------------------------------------------------ 步骤

    /** 报价带活动与折扣：三列、每行、分摊都落库，读回来与给出去的一样 */
    @Test
    void aQuoteKeepsWhatEachBenefitTookOffEachLine() {
        var source = source("W-BENEFIT-QUOTE");
        var prepared = prepared(source);
        when(preparations.staff(SCOPE, source)).thenReturn(prepared);
        when(preparations.confirmStaff(SCOPE, source, prepared.preparationHash())).thenReturn(prepared);
        activity("ACT-PRE", 5_000);

        var quote = checkout.quoteStaff(SCOPE, "STAFF", source, new Selection(List.of(), null, null,
                new Activities(null, List.of("ACT-PRE")), null, new Manual("PERCENT", null, 9_000, "熟客")), "Q-BENEFIT");

        // 301 − 50 = 251，九折减 25 元，剩 226
        assertEquals(22_600, quote.totals().receivableMinor());
        assertEquals("30100|5000|0|2500|22600", jdbc.queryForObject("SELECT CONCAT_WS('|',goods_minor,"
                + "activity_discount_minor,coupon_discount_minor,manual_discount_minor,receivable_minor)"
                + " FROM ord_price_quote WHERE quote_no=?", String.class, quote.quoteNo()));
        assertEquals(List.of("5000", "2500"), jdbc.queryForList("SELECT CAST(SUM(amount_minor) AS CHAR)"
                + " FROM ord_price_quote_allocation WHERE quote_no=? GROUP BY step_order ORDER BY step_order",
                String.class, quote.quoteNo()));
        assertEquals(22_600L, jdbc.queryForObject("SELECT SUM(receivable_minor) FROM ord_price_quote_line"
                + " WHERE quote_no=?", Long.class, quote.quoteNo()));
        assertEquals(quote, checkout.getStaff(SCOPE, "STAFF", source, quote.quoteNo()));
        assertEquals(quote, checkout.revalidateStaff(SCOPE, "STAFF", source, quote.quoteNo(),
                quote.confirmationDigest()));
    }

    /** 活动加券：占在门店订单号上，行、报价、发票三处的实付一致，分摊一项优惠一条，付清后生效 */
    @Test
    void placingTakesTheActivityAndTheCouponAndRecordsThemOnTheQuote() {
        activity("ACT-P1", 5_000);
        coupons.amounts.put("CP-P1", 3_000L);
        var placed = placeWith("W-P1", chosen("CP-P1", "M-U", null, "ACT-P1"));
        var order = placed.order();
        String no = order.subOrderNo();

        assertEquals("30100|8000|22100|" + placed.quoteNo(), jdbc.queryForObject("SELECT CONCAT_WS('|',goods_amount,"
                + "discount_amount,pay_amount,quote_no) FROM ord_store_order WHERE store_order_no=?",
                String.class, no));
        assertEquals(jdbc.queryForList("SELECT receivable_minor FROM ord_price_quote_line WHERE quote_no=?"
                + " ORDER BY sort_order", Long.class, placed.quoteNo()), jdbc.queryForList(
                "SELECT paid_share_minor FROM ord_item WHERE store_order_no=? ORDER BY id", Long.class, no));
        assertEquals(22_100L, jdbc.queryForObject("SELECT SUM(paid_share_minor) FROM ord_item WHERE store_order_no=?",
                Long.class, no));
        assertEquals(no, coupons.usedBy.get("CP-P1"));
        assertEquals(List.of("ACTIVITY|APPLIED|USE-ACT-P1|ACT-P1|滿額折|5000|U", "COUPON|APPLIED||CP-P1|券 CP-P1|3000|U"),
                recorded(placed.quoteNo()));
        assertEquals(List.of("ACTIVITY|滿額折|5000", "COUPON|券 CP-P1|3000"), shown(no));

        cashIn(order, 22_100);
        assertEquals("FULFILLING|0", state(order));
        assertEquals(List.of("COMMITTED"), statuses(placed.quoteNo()));
        assertEquals(22_100L, context.getBean(
                ai.neargo.shop.invoicebridge.port.SubOrderInvoiceSourcePortImpl.class).load(
                        new ai.neargo.shop.spi.invoice.InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", no)
                .lines().stream().mapToLong(l -> l.amountMinor()).sum());

        // 退一份甲：退的是这一份减掉优惠之后的钱，券不退
        long a = item(order, "SKU-S1");
        long share = jdbc.queryForObject("SELECT paid_share_minor FROM ord_item WHERE id=?", Long.class, a);
        long back = refunds.refund(REFUND, lines(order, "RF-P1-1", new LineQty(a, 1))).amountMinor();
        assertEquals(share / 3 / 100 * 100, back);
        deliverRefunds(no);
        assertEquals(no, coupons.usedBy.get("CP-P1"));
        verify(activities, never()).release(no);
        refunds.refund(REFUND, new RefundCmd(no, null, "全退", "RF-P1-2", List.of()));
        assertEquals("REFUNDED|22100", state(order));
        deliverRefunds(no);
        assertFalse(coupons.usedBy.containsKey("CP-P1"));
        verify(activities, atLeastOnce()).release(no);
    }

    /** 活动加整单九折：折扣没有名额可占，也留一条带原因的记录；付款链接收齐同样生效 */
    @Test
    void placingWithAManualDiscountKeepsItsReason() {
        activity("ACT-P2", 5_000);
        var placed = placeWith("W-P2", chosen(null, null, new Manual("PERCENT", null, 9_000, "熟客"), "ACT-P2"));
        String no = placed.order().subOrderNo();

        assertEquals("7500|22600", jdbc.queryForObject("SELECT CONCAT_WS('|',discount_amount,pay_amount)"
                + " FROM ord_store_order WHERE store_order_no=?", String.class, no));
        assertEquals(List.of("ACTIVITY|APPLIED|USE-ACT-P2|ACT-P2|滿額折|5000|", "MANUAL||||熟客|2500|"),
                recorded(placed.quoteNo()));
        assertEquals(List.of("ACTIVITY|滿額折|5000", "MANUAL|熟客|2500"), shown(no));
        assertTrue(settlements.attachCollection(link(placed.order(), "PYO-P2", 22_600)));
        assertEquals("FULFILLING|0", state(placed.order()));
        assertEquals(List.of("COMMITTED"), statuses(placed.quoteNo()));
    }

    /** 报价带整单折扣、行业没说谁授权的：不建单、不占名额。补上授权人用同一个键能下，记在那一条折扣上；重放不看授权人 */
    @Test
    void aManualDiscountNobodyApprovedIsNotPlaced() {
        activity("ACT-P7", 5_000);
        var quote = quoteWith("W-P7", chosen(null, null, new Manual("PERCENT", null, 9_000, "熟客"), "ACT-P7"));
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> place("W-P7", quote, null));
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> place("W-P7", quote, " "));
        assertEquals(0, ordersOf("W-P7"));
        verify(activities, never()).apply(any(), any(), any(), any(), any(), any(), any(), eq("ACT-P7"),
                org.mockito.ArgumentMatchers.anyLong(), anyList());

        var order = place("W-P7", quote, "MANAGER");
        assertEquals(List.of("MANAGER"), jdbc.queryForList("SELECT DISTINCT JSON_VALUE(evidence_snapshot,"
                + "'$.approvedBy') FROM ord_price_quote_allocation WHERE quote_no=? AND deleted=0"
                + " AND allocation_kind='MANUAL'", String.class, quote.quoteNo()));
        assertEquals(order.orderNo(), place("W-P7", quote, null).orderNo());
    }

    /** 不带优惠的先付单不写报价号，与以前一样 */
    @Test
    void anOrderWithoutBenefitsKeepsNoQuoteNumber() {
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ord_store_order WHERE store_order_no=?"
                + " AND quote_no IS NOT NULL", Integer.class, place("W-PLAIN").subOrderNo()));
    }

    /** 报价按别的会员算的不能由这位下单；没带会员号的照常 */
    @Test
    void aQuoteForAnotherMemberCannotBePlaced() {
        activity("ACT-P3", 5_000);
        var other = quoteWith("W-P3", chosen(null, "M-OTHER", null, "ACT-P3"));
        assertConflict(() -> place("W-P3", other));
        assertEquals(0, ordersOf("W-P3"));
        verify(activities, never()).apply(any(), any(), any(), any(), any(), any(), any(), eq("ACT-P3"),
                org.mockito.ArgumentMatchers.anyLong(), anyList());

        assertEquals("WAIT_PAY|0", state(placeWith("W-P3-WALK-IN", chosen(null, null, null, "ACT-P3")).order()));
    }

    /** 报价之后券被别的单用掉：建单被拒，不留订单；活动名额用完也一样 */
    @Test
    void aBenefitTakenAfterTheQuoteStopsThePlacement() {
        coupons.amounts.put("CP-P4", 3_000L);
        var quote = quoteWith("W-P4", chosen("CP-P4", "M-U", null));
        coupons.usedBy.put("CP-P4", "SOMEONE-ELSE");
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> place("W-P4", quote));
        assertEquals(0, ordersOf("W-P4"));
        assertEquals("SOMEONE-ELSE", coupons.usedBy.get("CP-P4"));

        activity("ACT-P4", 5_000);
        var full = quoteWith("W-P4-FULL", chosen(null, null, null, "ACT-P4"));
        when(activities.apply(any(), any(), any(), any(), any(), any(), any(), eq("ACT-P4"),
                org.mockito.ArgumentMatchers.anyLong(), anyList()))
                .thenThrow(BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE));
        assertCode(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE, () -> place("W-P4-FULL", full));
        assertEquals(0, ordersOf("W-P4-FULL"));
    }

    /** 报价备两次、下单备两次。落单前现查发现价变了：不留订单，券与活动都没被占；价没变的再下一次就成 */
    @Test
    void aPriceChangeFoundLastLeavesTheBenefitsAlone() {
        activity("ACT-LATE", 5_000);
        coupons.amounts.put("CP-LATE", 3_000L);
        var quote = quoteWith("W-LATE-PRICE", chosen("CP-LATE", "M-U", null, "ACT-LATE"));
        var source = source("W-LATE-PRICE");
        verify(preparations, times(1)).staff(SCOPE, source);
        verify(preparations, times(1)).confirmStaff(eq(SCOPE), eq(source), any());

        var prepared = prepared(source);
        when(preparations.confirmStaff(SCOPE, source, prepared.preparationHash()))
                .thenThrow(BizException.of(ErrorCode.CONFLICT));
        assertConflict(() -> place("W-LATE-PRICE", quote));
        assertEquals(0, ordersOf("W-LATE-PRICE"));
        assertFalse(coupons.usedBy.containsKey("CP-LATE"));
        assertEquals(List.of(), recorded(quote.quoteNo()).stream().filter(b -> b.contains("|APPLIED|")).toList());

        org.mockito.Mockito.doReturn(prepared).when(preparations)
                .confirmStaff(SCOPE, source, prepared.preparationHash());
        org.mockito.Mockito.clearInvocations(preparations);
        var order = place("W-LATE-PRICE", quote);
        verify(preparations, times(1)).staff(SCOPE, source);
        verify(preparations, times(1)).confirmStaff(eq(SCOPE), eq(source), any());
        assertEquals(order.subOrderNo(), coupons.usedBy.get("CP-LATE"));
        assertEquals(1, ordersOf("W-LATE-PRICE"));
    }

    /** 没付就取消、到点关单：由同一事务的取消事件放回，券能再用；没放成的重投能补上；重复关单、重复投递不多放别人的 */
    @Test
    void cancellingOrClosingGivesTheBenefitsBack() {
        activity("ACT-P5", 5_000);
        coupons.amounts.put("CP-P5", 3_000L);
        var cancelled = placeWith("W-P5", chosen("CP-P5", "M-U", null, "ACT-P5"));
        cancel(cancelled.order(), false);
        assertEquals("CANCELLED|0", state(cancelled.order()));
        assertEquals(cancelled.order().subOrderNo(), coupons.usedBy.get("CP-P5"), "等事件来放");
        org.mockito.Mockito.doThrow(new IllegalStateException("会员营销库不可用")).doNothing()
                .when(activities).release(cancelled.order().subOrderNo());
        assertThrows(IllegalStateException.class, () -> deliverCancellation(cancelled.order()));
        deliverCancellation(cancelled.order());
        assertFalse(coupons.usedBy.containsKey("CP-P5"));
        verify(activities, org.mockito.Mockito.times(2)).release(cancelled.order().subOrderNo());
        assertEquals(List.of("CANCELLED"), statuses(cancelled.quoteNo()));

        var closed = placeWith("W-P5-2", chosen("CP-P5", "M-U", null, "ACT-P5"));
        assertEquals(closed.order().subOrderNo(), coupons.usedBy.get("CP-P5"));
        close(closed.order());
        deliverCancellation(closed.order());
        assertFalse(coupons.usedBy.containsKey("CP-P5"));

        var third = placeWith("W-P5-3", chosen("CP-P5", "M-U", null));
        close(closed.order());
        deliverCancellation(closed.order());
        assertEquals(third.order().subOrderNo(), coupons.usedBy.get("CP-P5"));
    }

    /** 带优惠的单取消、优惠已放回，钱才到：收款码与线上付款都按实付全额原路退；券已被下一张单用掉也不受影响 */
    @Test
    void moneyArrivingAfterTheBenefitsWentBackIsReturnedInFull() {
        activity("ACT-GONE", 5_000);
        coupons.amounts.put("CP-GONE", 3_000L);
        var order = placeWith("W-GONE", chosen("CP-GONE", "M-U", null, "ACT-GONE")).order();
        long paid = TOTAL - 8_000;
        assertEquals(paid, jdbc.queryForObject("SELECT pay_amount FROM ord_store_order WHERE store_order_no=?",
                Long.class, order.subOrderNo()));
        cancel(order, false);
        deliverCancellation(order);
        var next = placeWith("W-GONE-NEXT", chosen("CP-GONE", "M-U", null)).order();

        assertTrue(settlements.attachCollection(link(order, "PYO-GONE-CODE", paid)));
        assertTrue(settlements.recordLateOnline(order.orderNo(), "PYO-GONE-ONLINE", "PAY_GROUP", paid, "TWD",
                "LINEPAY"));
        var online = mock(ai.neargo.shop.trade.payment.OnlinePaymentService.class);
        when(online.refundLate(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any(), any(), any()))
                .thenReturn(new ai.neargo.shop.spi.pay.PaymentPort.RefundHandle("PRF-GONE", "SUCCEEDED", null));
        var job = new ai.neargo.shop.paybridge.LateCollectionReturnJob(context.getBean(
                ai.neargo.shop.trade.mapper.OfflinePaymentMapper.class), settlements, collectionRefunds,
                java.time.Clock.systemUTC());
        job.setOnline(online);
        job.run(null);
        job.run(null);

        assertEquals(List.of("PYO-GONE-CODE/" + paid + "/"
                + ai.neargo.shop.paybridge.LateCollectionReturnJob.outRefundNo("PYO-GONE-CODE", 0)),
                collectionRefunds.calls);
        verify(online, org.mockito.Mockito.times(1)).refundLate(eq("PAY_GROUP"), eq("PYO-GONE-ONLINE"), eq(paid), any(),
                any(), any());
        assertEquals(0L, jdbc.queryForObject("SELECT SUM(amount_minor) FROM ord_payment WHERE store_order_no=?",
                Long.class, order.subOrderNo()), "收到多少退回多少");
        assertEquals("CANCELLED|0", state(order));
        assertTrue(eventsOf(order, "STORE_ORDER_PAID").isEmpty());
        assertTrue(eventsOf(order, "STORE_ORDER_REFUNDED").isEmpty());
        assertEquals(next.subOrderNo(), coupons.usedBy.get("CP-GONE"));
    }

    /** 取消没提交成：券仍被这张单占着，不会被别的单用掉 */
    @Test
    void aCancellationThatRollsBackKeepsTheCoupon() {
        activity("ACT-P6", 5_000);
        coupons.amounts.put("CP-P6", 3_000L);
        var order = placeWith("W-P6", chosen("CP-P6", "M-U", null, "ACT-P6")).order();
        cancel(order, true);
        assertEquals("WAIT_PAY|0", state(order));
        assertEquals(order.subOrderNo(), coupons.usedBy.get("CP-P6"));

        new TransactionTemplate(tx).executeWithoutResult(t -> {
            mall.closeUnpaid(order.orderNo(), "支付超时");
            t.setRollbackOnly();
        });
        assertEquals("WAIT_PAY|0", state(order));
        assertEquals(order.subOrderNo(), coupons.usedBy.get("CP-P6"));
        verify(activities, never()).release(order.subOrderNo());
        assertEquals(List.of(), eventsOf(order, "STORE_ORDER_CANCELLED"));
    }

    private record Placed(IndustryOrderPort.Result order, String quoteNo) {}

    private static Selection chosen(String coupon, String member, Manual manual, String... activityNos) {
        return new Selection(coupon == null ? List.of() : List.of(coupon), null, null,
                new Activities(null, List.of(activityNos)), member, manual);
    }

    private Placed placeWith(String workOrder, Selection selection) {
        var quote = quoteWith(workOrder, selection);
        return new Placed(place(workOrder, quote), quote.quoteNo());
    }

    private ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO quoteWith(String workOrder, Selection selection) {
        var source = source(workOrder);
        var prepared = prepared(source);
        when(preparations.staff(SCOPE, source)).thenReturn(prepared);
        when(preparations.confirmStaff(SCOPE, source, prepared.preparationHash())).thenReturn(prepared);
        return checkout.quoteStaff(SCOPE, "STAFF", source, selection, "Q-" + workOrder);
    }

    private IndustryOrderPort.Result place(String workOrder,
            ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO quote) {
        return place(workOrder, quote, quote.manual() == null ? null : "STAFF");
    }

    private IndustryOrderPort.Result place(String workOrder,
            ai.neargo.shop.spi.trade.PricingCheckoutPort.QuoteVO quote, String manualApprovedBy) {
        return orders.placeForService(new IndustryOrderPort.Command(
                new IndustryOrderPort.Identity("MAIN", "E1", "S1", "U", "STAFF"), source(workOrder), null,
                quote.quoteNo(), quote.confirmationDigest(), IndustryOrderPort.Mode.PREPAY, "B_APP", manualApprovedBy),
                "P-" + workOrder, Fulfillments.STORE_VERIFY, true);
    }

    private void cancel(IndustryOrderPort.Result order, boolean rollback) {
        new TransactionTemplate(tx).executeWithoutResult(t -> {
            mall.cancelByMerchant(order.orderNo(), "客人不要了", "U1");
            if (rollback) t.setRollbackOnly();
        });
    }

    private void deliverCancellation(IndustryOrderPort.Result order) {
        var consumer = new ai.neargo.shop.trade.service.impl.StoreOrderCancelBenefitReturnConsumer(
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper.class), benefits);
        eventsOf(order, "STORE_ORDER_CANCELLED").forEach(p -> consumer.consumePayload("EV", order.subOrderNo(), p));
    }

    private void deliverRefunds(String no) {
        var consumer = new ai.neargo.shop.trade.service.impl.StoreOrderBenefitReturnConsumer(
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper.class), benefits, (key, def) -> def,
                JsonMapper.builder().build());
        jdbc.queryForList("SELECT event_no,payload FROM sys_outbox WHERE aggregate_id=?"
                + " AND event_type='STORE_ORDER_REFUNDED' ORDER BY id", no).forEach(row -> consumer.consumePayload(
                        (String) row.get("event_no"), no, (String) row.get("payload")));
    }

    private int ordersOf(String workOrder) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ord_industry_order_source b JOIN ord_store_order s"
                + " ON s.store_order_no=b.sub_order_no WHERE b.source_no=?", Integer.class, workOrder);
    }

    /** 一项优惠一条：种类、状态、占用号、是哪个、名称或原因、金额、会员 */
    private List<String> recorded(String quoteNo) {
        return jdbc.queryForList("SELECT CONCAT_WS('|',allocation_kind,COALESCE(status,''),"
                + "IF(allocation_kind='COUPON','',COALESCE(application_ref,'')),COALESCE(benefit_ref,''),"
                + "COALESCE(benefit_name,reason,''),SUM(amount_minor),COALESCE(user_no,''))"
                + " FROM ord_price_quote_allocation WHERE quote_no=? AND deleted=0"
                + " GROUP BY step_order,allocation_kind,status,application_ref,benefit_ref,benefit_name,reason,user_no ORDER BY step_order", String.class, quoteNo);
    }

    /** 订单页读到的 */
    private List<String> shown(String no) {
        return mapper(PosActivitySaleMapper.class).recordedDiscounts("MAIN", no).stream()
                .map(d -> d.kind() + "|" + (d.name() == null ? d.reason() : d.name()) + "|" + d.amountMinor()).toList();
    }

    private List<String> statuses(String quoteNo) {
        return jdbc.queryForList("SELECT DISTINCT status FROM ord_price_quote_allocation WHERE quote_no=? AND deleted=0"
                + " AND allocation_kind IN ('ACTIVITY','COUPON')", String.class, quoteNo);
    }

    /** 整单活动，按每行金额摊 */
    private void activity(String no, long minor) {
        when(context.getBean(OrderActivityService.class).evaluate(any(), any(), any(), any(), any(), eq(no), anyList()))
                .thenAnswer(call -> new OrderActivityService.Offer(no, "滿額折", minor,
                        weights(call.getArgument(6)), true));
        when(activities.apply(any(), any(), any(), any(), any(), any(), eq("TWD"), eq(no), eq(minor), anyList()))
                .thenAnswer(call -> new OrderActivityService.Use("USE-" + no, "AV-1",
                        weights(call.getArgument(9)), true));
    }

    private static long[] weights(List<OrderActivityService.Line> lines) {
        return lines.stream().mapToLong(l -> l.quantity() * l.unitPriceMinor()).toArray();
    }

    private IndustryOrderPort.Result place(String workOrder) {
        var source = source(workOrder);
        var prepared = prepared(source);
        when(preparations.staff(SCOPE, source)).thenReturn(prepared);
        when(preparations.confirmStaff(SCOPE, source, prepared.preparationHash())).thenReturn(prepared);
        var quote = checkout.quoteStaff(SCOPE, "STAFF", source, Selection.none(), "Q-" + workOrder);
        assertEquals(TOTAL, quote.totals().receivableMinor());
        var command = new IndustryOrderPort.Command(new IndustryOrderPort.Identity("MAIN", "E1", "S1", "U", "STAFF"),
                source, null, quote.quoteNo(), quote.confirmationDigest(), IndustryOrderPort.Mode.PREPAY, "B_APP");
        var placed = orders.placeForService(command, "P-" + workOrder, Fulfillments.STORE_VERIFY, true);
        assertEquals(placed.orderNo(), orders.placeForService(command, "P-" + workOrder, Fulfillments.STORE_VERIFY, true)
                .orderNo(), "同键重放回同一张单");
        assertEquals("LEGACY_FUNDED|NORMAL|BEAUTY|STORE_VERIFY|ONLINE", jdbc.queryForObject("SELECT CONCAT_WS('|',"
                + "admission_kind,order_kind,caller,fulfillment,order_channel)"
                + " FROM ord_store_order WHERE store_order_no=?",
                String.class, placed.subOrderNo()));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ord_item WHERE store_order_no=? AND COALESCE("
                + "line_kind,invoice_name,tax_class,invoice_data_source) IS NOT NULL", Integer.class,
                placed.subOrderNo()), "美业先付单不冻结开票资料，开票照旧看报价的课税别（X47）");
        return placed;
    }

    private void cashIn(IndustryOrderPort.Result order, long amount) {
        cash.record(new OfflineRecordService.Scope("E1", "S1", "U1"), new OfflineRecordService.RecordCmd(
                "CASH-" + UUID.randomUUID(), amount, "TWD", "CASH", order.subOrderNo(), null, null, null));
    }

    private static PaidCollection link(IndustryOrderPort.Result order, String payOrderNo, long amount) {
        return new PaidCollection(payOrderNo, "S1", order.subOrderNo(), "TWD", amount, "NEWEBPAY");
    }

    private void close(IndustryOrderPort.Result order) {
        // 与 closeUnpaid 上标的隔离级别一致（这里直接调实现，注解不生效）
        var closing = new TransactionTemplate(tx);
        closing.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_READ_COMMITTED);
        closing.executeWithoutResult(t -> mall.closeUnpaid(order.orderNo(), "支付超时"));
    }

    private IndustryFulfillmentPort.Receipt done(IndustryOrderPort.Result order, String key, Map<Long, Integer> cumulative) {
        return fulfillments.fulfill(command(order, version(order), cumulative), key);
    }

    private IndustryFulfillmentPort.Receipt done(IndustryOrderPort.Result order, String key,
            Map<Long, Integer> cumulative, long version) {
        return fulfillments.fulfill(command(order, version, cumulative), key);
    }

    private IndustryFulfillmentPort.Fulfill command(IndustryOrderPort.Result order, long version,
            Map<Long, Integer> cumulative) {
        var source = jdbc.queryForObject("SELECT source_no FROM ord_industry_order_source WHERE order_no=?",
                String.class, order.orderNo());
        var targets = new ArrayList<IndustryFulfillmentPort.ItemTarget>();
        cumulative.forEach((id, qty) -> {
            var row = jdbc.queryForMap("SELECT source_component_ref c, quantity_unit u FROM ord_item WHERE id=?", id);
            targets.add(new IndustryFulfillmentPort.ItemTarget(id, (String) row.get("c"), BigDecimal.valueOf(qty),
                    (String) row.get("u")));
        });
        return new IndustryFulfillmentPort.Fulfill(new IndustryFulfillmentPort.Reference(SCOPE, source(source),
                order.orderNo(), order.subOrderNo()), "STAFF", version, Fulfillments.STORE_VERIFY, "OP-1", null, null,
                null, null, targets);
    }

    private static RefundCmd lines(IndustryOrderPort.Result order, String key, LineQty... lines) {
        return new RefundCmd(order.subOrderNo(), null, "客人不做了", key, List.of(lines));
    }

    /** 刷卡那几笔要在终端上刷原卡：near-pay 回查已退、再推退款成功 */
    private void settleCardRefunds(IndustryOrderPort.Result order) {
        for (var row : jdbc.queryForList("SELECT refund_no n, amount_minor m, payment_attempt_no p, pay_order_no o"
                + " FROM ord_terminal_refund WHERE store_order_no=? AND status='PREPARED'", order.subOrderNo())) {
            long amount = ((Number) row.get("m")).longValue();
            String attempt = (String) row.get("p"), no = (String) row.get("n");
            long total = jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM ord_terminal_refund"
                    + " WHERE payment_attempt_no=? AND status='SUCCEEDED'", Long.class, attempt) + amount;
            terminalPay.refund(attempt, total == terminalPay.byAttempt.get(attempt).paidMinor() ? "REFUNDED" : "PARTIALLY_REFUNDED",
                    total);
            for (int i = 0; i < 2; i++) {
                new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds).refunded(attempt,
                        "REFUND_SUCCEEDED|" + no + "|1", new StoreTerminalPaymentResultPort.RefundFacts(
                        (String) row.get("o"), no, amount, total, "TWD", "REFUND", 1_765_400_000_000L, "U9"));
            }
        }
    }

    // ------------------------------------------------------------------ 查库

    private String state(IndustryOrderPort.Result order) {
        return jdbc.queryForObject("SELECT CONCAT(status,'|',refunded_minor) FROM ord_store_order WHERE store_order_no=?",
                String.class, order.subOrderNo());
    }

    private long refundedMinor(IndustryOrderPort.Result order) {
        return jdbc.queryForObject("SELECT refunded_minor FROM ord_store_order WHERE store_order_no=?", Long.class,
                order.subOrderNo());
    }

    private String progress(IndustryOrderPort.Result order) {
        return jdbc.queryForObject("SELECT refund_progress FROM ord_store_order WHERE store_order_no=?", String.class,
                order.subOrderNo());
    }

    private long version(IndustryOrderPort.Result order) {
        return jdbc.queryForObject("SELECT version FROM ord_store_order WHERE store_order_no=?", Long.class,
                order.subOrderNo());
    }

    private long item(IndustryOrderPort.Result order, String skuNo) {
        return jdbc.queryForObject("SELECT id FROM ord_item WHERE store_order_no=? AND sku_no=?", Long.class,
                order.subOrderNo(), skuNo);
    }

    private String refundedLine(long id) {
        return jdbc.queryForObject("SELECT CONCAT(refunded_qty,'|',refunded_minor) FROM ord_item WHERE id=?", String.class,
                id);
    }

    private List<String> eventsOf(IndustryOrderPort.Result order, String type) {
        return jdbc.queryForList("SELECT payload FROM sys_outbox WHERE aggregate_id=? AND event_type=? ORDER BY id",
                String.class, order.subOrderNo(), type);
    }

    /** 行业靠这几个字段认领自己的单 */
    private static void same(IndustryOrderPort.Result order, String payload) {
        var json = JsonMapper.builder().build().readTree(payload);
        assertEquals("BEAUTY", json.path("caller").asText(), payload);
        assertEquals(order.subOrderNo(), json.path("storeOrderNo").asText(), payload);
        assertEquals(order.orderNo(), json.path("payGroupNo").asText(), payload);
        assertEquals("E1", json.path("entityNo").asText(), payload);
        assertEquals("S1", json.path("storeNo").asText(), payload);
    }

    /** 付清、退款事件都带付清信息：会员靠它入会和累计，退款先到也算得对 */
    private static void samePaid(IndustryOrderPort.Result order, String payload) {
        same(order, payload);
        var json = JsonMapper.builder().build().readTree(payload);
        assertEquals("TWD", json.path("currency").asText(), payload);
        assertEquals(TOTAL, json.path("payAmount").asLong(), payload);
        assertTrue(json.path("paidAt").asLong() > 0, payload);
    }

    private static void assertConflict(Runnable action) {
        assertCode(ErrorCode.CONFLICT, action);
    }

    private static void assertCode(ErrorCode expected, Runnable action) {
        assertEquals(expected, assertThrows(BizException.class, action::run).errorCode());
    }

    // ------------------------------------------------------------------ 装配

    private <T> T mapper(Class<T> type) {
        var found = context.getBeanProvider(type).stream().findFirst();
        return found.orElseGet(() -> {
            if (!sessions.getConfiguration().hasMapper(type)) sessions.getConfiguration().addMapper(type);
            return new org.mybatis.spring.SqlSessionTemplate(sessions).getMapper(type);
        });
    }

    private static PricingSourceRef source(String no) {
        return new PricingSourceRef("BEAUTY", "WORK_ORDER", no, 1, null, null);
    }

    private static PricingUnit unit(String line, String goods, String sku, int qty, long price) {
        return new PricingUnit(line, (sku.endsWith("1") ? "e" : "f").repeat(64), goods, sku, "V1", "I-" + line,
                BigDecimal.ZERO, BigDecimal.valueOf(qty), new MoneyMinor("TWD", price), new MoneyMinor("TWD", price * qty));
    }

    private static EffectivePricingConfig config;

    /** 门店为这个行业启用的一份定价配置：种子模板，行业码换成测试行业的 */
    private void pricing() throws Exception {
        if (config == null) {
            String definition = JsonMapper.builder().build().readTree(Files.readString(Path.of(
                    "../../docs/technical/design/schema/pricing-merchant-tax-initial-data.example.json")))
                    .path("industryTemplates").get(0).path("definition").toString();
            config = new PricingConfigCompiler().compile(definition, "{}", SystemConstraints.standard(),
                    new PricingCapabilities(8, 4, true, true, true)).config();
        }
        if (jdbc.queryForObject("SELECT COUNT(*) FROM ord_pricing_definition WHERE definition_kind='TEMPLATE'",
                Long.class) > 0) return;
        String insert = "INSERT INTO ord_pricing_definition(template_no,version_no,revision_no,status,definition_kind,"
                + "scope_type,industry_code,entity_no,store_no,template_code,base_definition_no,base_version_no,"
                + "schema_version,engine_spec_version,rule_catalog_version,content)"
                + " VALUES(?,1,?,'ACTIVE',?,?,?,?,?,?,?,?,3,?,?,"
                + "JSON_OBJECT(?,CAST(? AS JSON),'hash',?,'override',JSON_OBJECT()))";
        String engine = PricingRuleCatalog.registryVersion(3);
        String catalog = PricingRuntimeConfigPolicy.catalogHash(config);
        jdbc.update(insert, "TEMPLATE", "TR", "TEMPLATE", "INDUSTRY", INDUSTRY, "", "", "DEFAULT", null, null, engine,
                catalog, "definition", config.canonicalJson(), config.configHash());
        jdbc.update(insert, "CONF", "R1", "STORE_CONFIG", "STORE", INDUSTRY, "E1", "S1", "", "TEMPLATE", 1, engine,
                catalog, "effective", config.canonicalJson(), config.configHash());
    }

    private static Prepared prepared(PricingSourceRef source) {
        var snapshot = PricingSourceFacts.freeze(SCOPE, null, source, "POS", "a".repeat(64), List.of(
                new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN, unit("L1", "G-S1", "SKU-S1", 3, 3_350)),
                new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN, unit("L2", "G-S2", "SKU-S2", 1, 20_050))));
        var rules = new RuntimeConfig(SCOPE, INDUSTRY, "CONF", "R1", 1, "TR", PricingRuleCatalog.registryVersion(3),
                PricingRuntimeConfigPolicy.catalogHash(config), config, null, "b".repeat(64));
        var policies = GoodsPricingPolicyFacts.freeze(new GoodsPricingPolicyPort.Scope("MAIN", "E1", "S1"),
                List.of(new GoodsPricingPolicyPort.Policy("P1", "G-S1", "SKU-S1", 1, true, TaxClass.STANDARD),
                        new GoodsPricingPolicyPort.Policy("P2", "G-S2", "SKU-S2", 1, true, TaxClass.STANDARD)));
        var tax = new MerchantTaxSnapshot("MAIN", "E1", "S1", 1, MerchantTaxSnapshot.Source.PLATFORM_DEFAULT, "PLATFORM",
                1, 500, PriceTaxMode.INCLUSIVE, new TaxSettingDefinition(true, 500, PriceTaxMode.INCLUSIVE)
                        .snapshotHash("PLATFORM_DEFAULT:PLATFORM", 1));
        return new Prepared(snapshot, rules, tax, policies, Instant.now().plusSeconds(180), "d".repeat(64));
    }

    private static IndustrySourceRegistry registry() {
        PricingSourceFactsPort port = new PricingSourceFactsPort() {
            @Override public String sourceSystem() { return DECLARED.sourceSystem(); }
            @Override public IndustrySourceDeclaration declaration() { return DECLARED; }
            @Override public Snapshot staff(Scope scope, PricingSourceRef source) { throw new AssertionError(); }
            @Override public Snapshot customer(PricingSourceRef source, Credentials c) { throw new AssertionError(); }
        };
        return new IndustrySourceRegistry(new StaticListableBeanFactory(Map.of("demo", port))
                .getBeanProvider(PricingSourceFactsPort.class));
    }

    private static MerchantScopeFactsPort owners() {
        var owners = mock(MerchantScopeFactsPort.class);
        when(owners.entityActive("MAIN", "E1")).thenReturn(true);
        when(owners.storesOwned("MAIN", "E1", Set.of("S1"))).thenReturn(true);
        return owners;
    }

    private static GoodsQueryPort goods() {
        var goods = mock(GoodsQueryPort.class);
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-S1", sku("SKU-S1", "G-S1", 3_350),
                "SKU-S2", sku("SKU-S2", "G-S2", 20_050)));
        return goods;
    }

    private IndustryOrderServiceImpl placement(PriceQuoteServiceImpl quotes) {
        var goods = goods();
        var stores = mock(StoreDirectoryPort.class);
        when(stores.cards(List.of("S1"))).thenReturn(Map.of("S1", new StoreDirectoryPort.StoreCard("S1", "Store", "E1",
                null, "ACTIVE", true, null, null, null, null, 0, 0)));
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.find("E1")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E1", "Merchant", true, true,
                null, 0, 0, true, 0, false)));
        // 只收现金的店：没有支付方式，也没有收款通道
        when(merchants.payCapabilityOf("E1", "S1"))
                .thenReturn(new MerchantQueryPort.PayCapability(Set.of(), false, 100_000_000, 0));
        when(merchants.marketOf("E1")).thenReturn("TW");
        var markets = mock(MarketPort.class);
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "Taiwan", "TWD", 2, "Asia/Taipei", 4.4, true)));
        var users = mock(ai.neargo.shop.spi.user.UserScopeFactsPort.class);
        when(users.findActive("MAIN", "U"))
                .thenReturn(Optional.of(new ai.neargo.shop.spi.user.UserScopeFactsPort.ActiveUser("U", "Buyer")));
        var attribution = mock(AttributionPort.class);
        when(attribution.resolveTrafficSource("U", "E1")).thenReturn(AttributionPort.MERCHANT_OWNED);
        var closeRules = mock(CloseRuleService.class);
        when(closeRules.unpaidMinutes()).thenReturn(15);
        var service = new IndustryOrderServiceImpl(mapper(ai.neargo.shop.trade.order.mapper.CreateIntentMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.PaymentMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper.class), preparations, checkout, quotes,
                mock(ai.neargo.shop.trade.service.PricingSourceService.class), context.getBean(OutboxEventBus.class),
                new StaticListableBeanFactory().getBeanProvider(InventoryReservationPort.class), numbers(), goods, owners(),
                stores, merchants, users, mock(ai.neargo.shop.spi.user.UserQueryPort.class),
                mock(ai.neargo.shop.spi.user.AdmissionPort.class), attribution,
                mock(ai.neargo.shop.trade.service.impl.PurchaseLimitGuard.class), closeRules, tx, registry(), Set::copyOf);
        service.setMarkets(markets);
        service.setOwnershipWrites(context.getBean(ai.neargo.shop.spi.user.StoreOwnershipWritePort.class));
        service.setInvoiceFacts(mock(ai.neargo.shop.spi.product.GoodsPricingPolicyPort.class),
                new StaticListableBeanFactory().getBeanProvider(ai.neargo.shop.spi.invoice.InvoicePort.class));
        service.setStatusWriter(context.getBean(ai.neargo.shop.trade.order.transition.TradeStatusWriter.class));
        service.setProjection(context.getBean(ai.neargo.shop.trade.order.projection.StoreOrderProjection.class));
        // 正式环境现在是这样：库存归商城。到店服务不占库存，照收（归库存服务的一侧由 IndustryOrderServiceTest 覆盖）
        ReflectionTestUtils.setField(service, "stockAuthority", "PLATFORM");
        // 下单返回、订单查询都要读改单，正式环境装配着这两个
        service.amendmentProjection(amendmentRows());
        service.amendmentSourceProjection(amendments());
        service.setBenefits(new PrepaidOrderBenefits(benefits, mapper(PosActivitySaleMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteLineMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteAllocationMapper.class),
                context.getBean(CashSteps.class)));
        return service;
    }

    private static GoodsQueryPort.SkuSnapshot sku(String skuNo, String goodsNo, long price) {
        return new GoodsQueryPort.SkuSnapshot(skuNo, goodsNo, "E1", "服务 " + skuNo, null, "60 分钟", GoodsKinds.TYPE_SERVICE,
                "CATEGORY", price, 0, true, List.of(Fulfillments.STORE_VERIFY), null, null, "NORMAL", null, null, "S1");
    }

    private static final AtomicLong SEQUENCE = new AtomicLong(700_000);

    private ai.neargo.shop.numbering.store.DocumentNumberCoordinator numbers() {
        var generator = mock(ai.neargo.shop.numbering.DocumentNumberGenerator.class);
        when(generator.reserve(any(), any(Instant.class))).thenAnswer(call -> {
            ai.neargo.shop.numbering.DocumentType type = call.getArgument(0);
            var today = LocalDate.now();
            return new ai.neargo.shop.numbering.ReservedDocumentNumber(type, today,
                    ai.neargo.shop.numbering.DocumentNumberFormatter.format(type, today, SEQUENCE.incrementAndGet()));
        });
        return new ai.neargo.shop.numbering.store.DocumentNumberCoordinator(
                new ai.neargo.shop.numbering.store.JdbcDocumentNumberRepository(
                        ai.neargo.shop.numbering.DocumentOwner.CORE, (DataSourceTransactionManager) tx), generator, tx);
    }

    private IndustryOrderAmendmentMapper amendmentRows() {
        return new IndustryOrderAmendmentMapper(jdbc.getDataSource());
    }

    private IndustryOrderAmendmentServiceImpl amendments() {
        var none = new StaticListableBeanFactory();
        return new IndustryOrderAmendmentServiceImpl(amendmentRows(),
                context.getBean(ai.neargo.shop.trade.order.transition.TradeStatusWriter.class),
                context.getBean(OutboxEventBus.class), tx, JsonMapper.builder().build(),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.PaymentMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class), owners(),
                none.getBeanProvider(ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.class),
                none.getBeanProvider(ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort.class),
                none.getBeanProvider(ai.neargo.shop.spi.trade.PricingFeeScopePort.class), registry(),
                mock(ai.neargo.shop.trade.stock.IndustryStockHolds.class), progress());
    }

    private IndustryLineProgress progress() {
        return new IndustryLineProgress(mapper(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class),
                mapper(ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper.class));
    }

    private IndustryFulfillmentService fulfillment() {
        var service = new IndustryFulfillmentServiceImpl(
                mapper(ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentMapper.class),
                mapper(ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.PaymentMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.CreateIntentMapper.class), owners(),
                new StaticListableBeanFactory().getBeanProvider(InventoryReservationPort.class),
                context.getBean(ai.neargo.shop.trade.order.transition.TradeStatusWriter.class),
                context.getBean(OutboxEventBus.class), JsonMapper.builder().build(), tx,
                mapper(ai.neargo.shop.trade.order.mapper.StatusCasMapper.class), registry());
        service.configurePartial(progress(), amendmentRows(),
                new StaticListableBeanFactory().getBeanProvider(ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.class));
        return service;
    }

    /** 只用关单那一段；其余协作者给空替身 */
    private OrderService mall() throws Exception {
        var constructor = OrderServiceImpl.class.getConstructors()[0];
        Map<Class<?>, Object> real = Map.of(
                ai.neargo.shop.trade.order.mapper.PaymentMapper.class, mapper(ai.neargo.shop.trade.order.mapper.PaymentMapper.class),
                ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class,
                mapper(ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class),
                ai.neargo.shop.trade.order.mapper.OrderItemMapper.class,
                mapper(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class),
                OutboxEventBus.class, context.getBean(OutboxEventBus.class), StockPort.class, stock);
        var service = (OrderServiceImpl) constructor.newInstance(Arrays.stream(constructor.getParameterTypes())
                .map(type -> real.containsKey(type) ? real.get(type) : mock(type)).toArray());
        service.setStatusWriter(context.getBean(ai.neargo.shop.trade.order.transition.TradeStatusWriter.class));
        ReflectionTestUtils.setField(service, "storeSettlements", context.getBeanProvider(StoreOrderSettlementService.class));
        ReflectionTestUtils.setField(service, "saleQuotes", saleQuotes());
        ReflectionTestUtils.setField(service, "orderBenefits", context.getBean(OrderBenefitPort.class));
        service.setPaymentImpact(new PaymentImpactPolicy(mapper(ai.neargo.shop.trade.order.mapper.PaymentMapper.class),
                mapper(ai.neargo.shop.trade.order.mapper.StoreOrderMapper.class), mock(MerchantQueryPort.class),
                context.getBeanProvider(StoreTerminalPaymentService.class),
                context.getBeanProvider(StoreOrderSettlementService.class)));
        return service;
    }

    /** 关单要把线上报价作废；这个类只在它自己的包里可见 */
    private Object saleQuotes() throws Exception {
        var constructor = Class.forName("ai.neargo.shop.trade.service.impl.OnlineSaleQuote")
                .getDeclaredConstructor(PosActivitySaleMapper.class, CashSteps.class);
        constructor.setAccessible(true);
        return constructor.newInstance(mapper(PosActivitySaleMapper.class), mock(CashSteps.class));
    }

    /** 请求防重放在平台库，不属于这条链路：内存里照同样的语义 */
    private static final class Receipts implements RequestIdempotencyPort {
        private final Map<String, Object> done = new ConcurrentHashMap<>();

        @Override public <T> T execute(String key, String endpoint, String user, Class<T> type, Supplier<T> action) {
            return execute(key, endpoint, user, null, type, action);
        }

        @Override public <T> T execute(String key, String endpoint, String user, String hash, Class<T> type,
                Supplier<T> action) {
            var id = key + "|" + endpoint + "|" + user;
            var value = done.get(id);
            if (value == null) done.put(id, value = action.get());
            return type.cast(value);
        }

        @Override public <T> Optional<T> findCompleted(String key, String endpoint, String user, String hash,
                Class<T> type) {
            return Optional.ofNullable(type.cast(done.get(key + "|" + endpoint + "|" + user)));
        }
    }
}
