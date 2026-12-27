package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeHandler;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.common.data.scope.DataScopeTableRegistry;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.GlobalExceptionHandler;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.OutboxPump;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.SysOutboxMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.invoicebridge.InvoiceAutoIssueConsumer;
import ai.neargo.shop.invoicebridge.InvoiceRefundAdjustConsumer;
import ai.neargo.shop.invoicebridge.port.SubOrderInvoiceSourcePortImpl;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.inner.DataPermissionInterceptor;
import java.time.ZoneId;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.numbering.store.CosIdSequences;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.port.GoodsPricingPolicyPortImpl;
import ai.neargo.shop.product.service.impl.GoodsPricingPolicyServiceImpl;
import ai.neargo.shop.spi.marketing.StoredValueReturnPort;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort;
import ai.neargo.shop.spi.invoice.InvoiceSourcePort.Line;
import ai.neargo.shop.spi.pay.CollectionStatusPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.merchant.port.StoreOwnershipWritePortImpl;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.service.impl.StoreOrderBenefitReturnConsumer;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.MoneySummaryMapper;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteLineMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.service.CounterQuoteService;
import ai.neargo.shop.trade.service.CounterQuoteService.HoldCmd;
import ai.neargo.shop.trade.service.CounterQuoteService.QuoteView;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.PosHoldService;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.PosHoldStatus;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.AdjustmentCmd;
import ai.neargo.shop.trade.service.StoreOrderService.BuyerCmd;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.FillCmd;
import ai.neargo.shop.trade.service.StoreOrderService.FillLineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.MissingView;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.Source;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalPaymentService;
import ai.neargo.shop.trade.service.impl.StoreTerminalPaymentServiceImpl;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.spi.trade.StoreMoneyPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort.Outcome;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.service.impl.OfflineRecordServiceImpl;
import ai.neargo.shop.trade.service.impl.PosHoldServiceImpl;
import ai.neargo.shop.trade.service.impl.StoreOrderServiceImpl;
import ai.neargo.shop.trade.service.impl.StoreOrderSettlementServiceImpl;
import ai.neargo.shop.trade.service.impl.StoreSaleDetail;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.settle.StoreTerminalRefundPort;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Actor;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import ai.neargo.shop.trade.port.IndustryStoreOrderPortImpl;
import ai.neargo.shop.trade.port.StoreMoneyPortImpl;
import ai.neargo.shop.trade.payment.OrderPaymentTimes;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.service.impl.StoreOrderClosingServiceImpl;
import ai.neargo.shop.trade.port.StoreTerminalPaymentResultPortImpl;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.impl.StoreTerminalRefundServiceImpl;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 门店零售单在真实 MySQL 9 上的验收（TDD-统一订单与开票资料 §5，P1：AC1–6、AC9、AC10、AC15；
 * P2：AC6 门店默认税别、AC7 / AC16 收款挂单与付清、AC8 付清自动开票、AC11 常用品项）。
 *
 * <p><b>表结构从哪来</b>：平台迁移不能在空 MySQL 上从零重放（V1–V574 是 MariaDB 方言，见 run-local），所以这里
 * 从本机模板库只读复制表结构到随机库。模板用 {@code STORE_ORDER_MYSQL_TEMPLATE} 指定，须是按当前测试建库脚本
 * （schema-mysql-test.sql，已含交易设计表 {@code ord_payment} 与设计列）建出来的库，例如 SHOP_TEST_DB=mysql 留下的 shopt_* 库。
 * 旧库设置已从代码里清掉（TDD-交易域旧库配置清理 C2）：门店单、活动事实、线下收款只走设计表。
 *
 * <p>连接串沿用 {@code COMMERCE_MYSQL_URL/USER/PASSWORD}（只认 127.0.0.1），没配连接时跳过。
 * 未指定模板且默认模板不存在时，按仓内测试脚本临时建库，复制后立即移除。
 * 商品快照与发票域用替身：前者不是本次改动，后者在 shop-app 只能经 spi 使用（InvoiceOptionalTest）。
 * 现金记录走真实 {@code OfflineRecordServiceImpl}，事件走真实 {@code OutboxEventBus}（写 {@code sys_outbox}），
 * 自动开票走真实 {@code InvoiceAutoIssueConsumer}；支付域的「已成功支付单」用替身（{@link FakeCollections}）。
 */
@SpringJUnitConfig(StoreOrderMysqlTest.Config.class)
@org.springframework.test.annotation.DirtiesContext // 收尾删库，上下文不留给同配置的用例
class StoreOrderMysqlTest {

    static final Scope CLERK = new Scope("E1", "S1", "U1", false, false);
    static final Scope MANAGER = new Scope("E1", "S1", "U2", true, true);
    static final BuyerCmd CARRIER = new BuyerCmd("CARRIER", null, null, "3J0002", "/ABC+123", null);

    @Autowired OrderActivityService activities;
    @Autowired ai.neargo.shop.common.CashSteps cashSteps;
    @Autowired ai.neargo.shop.spi.marketing.OrderBenefitPort benefits;
    @Autowired PosSaleMemberPort members;
    @Autowired PosActivitySaleMapper saleFacts;
    @Autowired StoreOrderService orders;
    @Autowired SubOrderInvoiceSourcePortImpl invoiceSource;
    @Autowired FakeInvoices invoices;
    @Autowired JdbcTemplate jdbc;
    @Autowired OfflineRecordService cash;
    @Autowired StoreOrderSettlementService settlements;
    @Autowired FakeCollections payOrders;
    @Autowired InvoiceAutoIssueConsumer autoIssue;
    @Autowired SysOutboxMapper outbox;
    @Autowired FakeStock stock;
    @Autowired FakeTableBills tableBills;
    @Autowired StoreTerminalPaymentService terminal;
    @Autowired FakeTerminal terminalPay;
    @Autowired StoreTerminalRefundService terminalRefunds;
    @Autowired FakeRefunds refundPay;
    @Autowired FakeGrants grants;
    @Autowired FakeOpenCollections openCollections;
    @Autowired ai.neargo.shop.trade.service.CollectionAttempts collectionAttempts;
    @Autowired FakeCollectionStatuses collectionStatuses;
    @Autowired ai.neargo.shop.trade.service.StoreOrderRefundService refunds;
    @Autowired FakeCollectionRefunds collectionRefunds;
    @Autowired ai.neargo.shop.trade.service.AbnormalPaymentService abnormalPayments;
    @Autowired ai.neargo.shop.trade.service.OrderPageQueryService queries;
    @Autowired ai.neargo.shop.trade.service.MoneySummaryService moneySummary;
    @Autowired MoneySummaryMapper moneyMapper;
    @Autowired SubOrderMapper subOrders;
    @Autowired ai.neargo.shop.trade.service.CounterQuoteService counter;
    @Autowired PosHoldService holds;
    @Autowired OrderLineDelivery delivery;
    @Autowired FakeCoupons coupons;
    @Autowired tools.jackson.databind.ObjectMapper objectMapper;

    @BeforeEach
    void reset() {
        coupons.amounts.clear();
        coupons.usedBy.clear();
        invoices.buyers.clear();
        invoices.active.clear();
        invoices.items.clear();
        invoices.settings = new InvoicePort.StoreSettings(null, "MANUAL");
        payOrders.byNo.clear();
        stock.calls.clear();
        tableBills.byTable.clear();
        tableBills.asked.clear();
        stock.shortSkus.clear();
        stock.locked.clear();
        stock.settled.clear();
        terminalPay.clear();
        refundPay.clear();
        grants.byNo.clear();
        grants.consumed.clear();
        openCollections.voided.clear();
        openCollections.clear = true;
        collectionStatuses.clear();
        collectionRefunds.status = "PROCESSING";
        collectionRefunds.fails = null;
        collectionRefunds.failCode = null;
        collectionRefunds.pending = null;
        collectionRefunds.calls.clear();
        collectionRefunds.byOut.clear();
    }

    @Test
    void splitPlatformOwnershipFenceIsHeldDuringTradeRollback() {
        var platform = new JdbcTemplate(Db.platform);
        invoices.beforeRememberBuyer = () -> {
            var claims = new TransactionTemplate(new DataSourceTransactionManager(Db.platform));
            var blocked = CompletableFuture.supplyAsync(() -> {
                try {
                    claims.executeWithoutResult(tx -> platform.queryForList(
                            "SELECT entity_no FROM mch_entity WHERE entity_no='E1' FOR UPDATE NOWAIT"));
                    return false;
                } catch (UncategorizedSQLException locked) {
                    assertEquals(3572, locked.getSQLException().getErrorCode());
                    return true;
                }
            }).join();
            assertTrue(blocked, "A claim must wait for the order's trade transaction");
        };
        try {
            assertCode(ErrorCode.INVOICE_BUYER_INVALID, () -> create(CLERK, "POS-OWN-ROLLBACK", "K-OWN-ROLLBACK",
                    List.of(custom(1, 100, "Tea", "TAXABLE")), List.of(),
                    new BuyerCmd("CARRIER", null, null, "3J0002", "invalid", null)));
        } finally {
            invoices.beforeRememberBuyer = () -> {};
        }
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-OWN-ROLLBACK'"));
        assertEquals(1, platform.update("UPDATE mch_entity SET ownership_change_no='CLAIM' WHERE entity_no='E1'"));
        try {
            assertCode(ErrorCode.CONFLICT, () -> create(CLERK, "POS-OWN-FROZEN", "K-OWN-FROZEN",
                    List.of(custom(1, 100, "Tea", "TAXABLE")), List.of(), null));
        } finally {
            platform.update("UPDATE mch_entity SET ownership_change_no=NULL WHERE entity_no='E1'");
        }
    }

    // ------------------------------------------------------------------ AC1 / AC2 / AC3 / AC4

    @Test
    void ac1MixedOrderFreezesSkuDataAndListsExactlyWhatTheCustomLineMisses() {
        var view = create(CLERK, "POS-AC1", "K-AC1", List.of(sku("SKU-A", 1, 2500), custom(1, 1000, null, null)),
                List.of(new AdjustmentCmd("DISCOUNT", "整單 9 折", -350)), CARRIER);
        assertEquals("AWAITING_PAYMENT", view.status());
        assertEquals(3150, view.totalMinor());
        assertEquals(0, view.paidMinor());
        // 订单改造 K3：单店零售单不建合并支付单，对外单号就是门店订单号
        assertTrue(view.storeOrderNo().startsWith("OS"));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_pay_group WHERE client_order_no='POS-AC1'"));
        var l1 = view.lines().get(0);
        assertEquals(List.of(1, "Test Tissue", "TAXABLE", 2500L, true),
                List.of(l1.lineNo(), l1.name(), l1.taxType(), l1.amountMinor(), l1.frozen()));
        var l2 = view.lines().get(1);
        assertEquals(List.of(2, 1000L, false), List.of(l2.lineNo(), l2.amountMinor(), l2.frozen()));
        assertNull(l2.name());
        assertNull(l2.taxType());
        assertEquals("NEEDS_INFO", view.invoiceReadiness().state());
        assertEquals(List.of(new MissingView(2, List.of("name", "taxType"))), view.invoiceReadiness().missing());
        assertTrue(view.invoiceReadiness().buyerSet());
        assertNull(view.invoiceReadiness().invoiceNo());
        // 落库口径：新的一支当事人组合 + 整单优惠落子单 discount_amount + 行实付分摊快照
        var row = jdbc.queryForMap("SELECT customer_kind,admission_kind,caller,user_no,client_order_no,currency,"
                + "goods_amount,discount_amount,pay_amount,status,pay_group_no,operation_no FROM ord_store_order"
                + " WHERE store_order_no=?", view.storeOrderNo());
        assertEquals(List.of("WALK_IN", "STORE_SALE", "RETAIL", "POS-AC1", "TWD", 3500L, 350L, 3150L, "WAIT_PAY"),
                List.of(row.get("customer_kind"), row.get("admission_kind"), row.get("caller"),
                        row.get("client_order_no"), row.get("currency"), row.get("goods_amount"),
                        row.get("discount_amount"), row.get("pay_amount"), row.get("status")));
        assertNull(row.get("pay_group_no"));
        assertNotNull(row.get("operation_no"));
        assertNull(row.get("user_no"));
        assertEquals(List.of("SKU|STANDARD|Test Tissue|GOODS|2250", "CUSTOM|null|null|null|900"),
                jdbc.queryForList("SELECT CONCAT_WS('|',line_kind,IFNULL(tax_class,'null'),IFNULL(invoice_name,'null'),"
                        + "IFNULL(invoice_data_source,'null'),paid_share_minor) FROM ord_item WHERE store_order_no=? "
                        + "ORDER BY id", String.class, view.storeOrderNo()));
        assertEquals("NEEDS_INFO", orders.get(CLERK, view.storeOrderNo()).invoiceReadiness().state(), "详情同口径");
    }

    @Test
    void ac2SkuWithoutStoreTaxClassIsPendingAndRepriceNeedsPermission() {
        var view = create(CLERK, "POS-AC2", "K-AC2", List.of(sku("SKU-X", 2, 600)), List.of(), null);
        assertEquals(List.of(new MissingView(1, List.of("taxType"))), view.invoiceReadiness().missing(),
                "未设课税别（或 OUT_OF_SCOPE）不猜，按待补");
        assertFalse(view.invoiceReadiness().buyerSet());
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN,
                () -> create(CLERK, "POS-AC2-R", "K-AC2-R", List.of(sku("SKU-A", 1, 2000)), List.of(), null));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-AC2-R'"));
        assertEquals(2000, create(MANAGER, "POS-AC2-R", "K-AC2-R2", List.of(sku("SKU-A", 1, 2000)), List.of(), null)
                .totalMinor());
        assertCode(ErrorCode.NOT_FOUND,
                () -> create(CLERK, "POS-AC2-N", "K-AC2-N", List.of(sku("SKU-OTHER-STORE", 1, 100)), List.of(), null));
        assertCode(ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> create(CLERK, "POS-AC2-T", "K-AC2-T",
                List.of(custom(1, 100, "x", "TAXABLE")), List.of(new AdjustmentCmd("DISCOUNT", null, -101)), null));
        assertCode(ErrorCode.STORE_ORDER_STORE_ITEM_UNAVAILABLE, () -> create(CLERK, "POS-AC2-I", "K-AC2-I",
                List.of(new LineCmd("CUSTOM", null, 1, 100, null, null, "SI-1")), List.of(), null));
    }

    @Test
    void ac3CustomLineWithNameAndTaxTypeIsFrozenAtOnce() {
        var view = create(CLERK, "POS-AC3", "K-AC3", List.of(custom(2, 500, "清潔用品", "TAXABLE")), List.of(), null);
        assertEquals("NOT_PAID", view.invoiceReadiness().state());
        assertTrue(view.invoiceReadiness().missing().isEmpty());
        assertTrue(view.lines().getFirst().frozen());
        assertEquals("ENTERED", jdbc.queryForObject("SELECT invoice_data_source FROM ord_item WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
    }

    // ------------------------------------------------------------------ AC15 幂等

    @Test
    void ac15SameClientOrderNoReturnsTheOriginalEvenWithANewKey() {
        var first = create(CLERK, "POS-AC15", "K-AC15", List.of(custom(1, 700, null, null)), List.of(), null);
        var offline = create(CLERK, "POS-AC15", "K-AC15-UPLOAD", List.of(custom(1, 700, null, null)), List.of(), null);
        assertEquals(first.storeOrderNo(), offline.storeOrderNo());
        assertEquals(1, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-AC15'"));
        // 设计表 uk_store_client_no（tenant_no, store_no, client_order_no，订单改造 K3 从合并支付单搬来）：库层同样只认一张
        assertThrows(DuplicateKeyException.class, () -> jdbc.update("INSERT INTO ord_store_order(store_order_no,"
                + "customer_kind,admission_kind,caller,entity_no,store_no,operation_no,client_order_no,currency,status,"
                + "tenant_no,created_at,updated_at) SELECT 'OS-AC15-DUP',customer_kind,admission_kind,caller,entity_no,"
                + "store_no,'op',client_order_no,currency,status,tenant_no,NOW(),NOW() FROM ord_store_order"
                + " WHERE store_order_no=?", first.storeOrderNo()));
        assertCode(ErrorCode.CONFLICT,
                () -> create(CLERK, "POS-AC15-OTHER", "K-AC15", List.of(custom(1, 1, null, null)), List.of(), null));
    }

    @Test
    void invalidBuyerRollsBackTheWholeOrder() {
        assertCode(ErrorCode.INVOICE_BUYER_INVALID, () -> create(CLERK, "POS-BUYER", "K-BUYER",
                List.of(custom(1, 100, null, null)), List.of(), new BuyerCmd("CARRIER", null, null, "3J0002", "bad", null)));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-BUYER'"));
    }

    // ------------------------------------------------------------------ AC5 / AC6 补资料

    @Test
    void ac5FillCompletesTheOrderButUnpaidStaysNotPaidAndEveryFieldIsAudited() {
        var view = create(CLERK, "POS-AC5", "K-AC5", List.of(sku("SKU-A", 1, 2500), custom(1, 1000, null, null)),
                List.of(), null);
        var filled = orders.fillInvoiceData(CLERK, view.storeOrderNo(), new FillCmd("F-AC5",
                List.of(new FillLineCmd(2, "清潔用品", "TAXABLE", null)),
                new BuyerCmd("COMPANY", "50766768", "創科系統有限公司", null, null, null), "輸入金額補品名"));
        assertEquals("NOT_PAID", filled.invoiceReadiness().state());
        assertTrue(filled.invoiceReadiness().missing().isEmpty());
        assertTrue(filled.invoiceReadiness().buyerSet());
        assertTrue(filled.lines().get(1).frozen());
        assertEquals(List.of("2|NAME|清潔用品|U1|輸入金額補品名", "2|TAX_CLASS|STANDARD|U1|輸入金額補品名",
                        "0|BUYER|COMPANY|U1|輸入金額補品名"),
                jdbc.queryForList("SELECT CONCAT_WS('|',line_no,field_code,new_value,operator_no,reason) "
                        + "FROM ord_invoice_data_fill WHERE sub_order_no=? ORDER BY id", String.class, view.storeOrderNo()));
        assertEquals("FILLED", jdbc.queryForObject("SELECT invoice_data_source FROM ord_item WHERE store_order_no=? "
                + "ORDER BY id DESC LIMIT 1", String.class, view.storeOrderNo()));
        // 同一幂等键再送：原样返回，不再记稽核
        orders.fillInvoiceData(CLERK, view.storeOrderNo(), new FillCmd("F-AC5",
                List.of(new FillLineCmd(2, "清潔用品", "TAXABLE", null)), null, "retry"));
        assertEquals(3, count("SELECT COUNT(*) FROM ord_invoice_data_fill WHERE sub_order_no='" + view.storeOrderNo() + "'"));
        // 已补过（或 SKU 冻结）的字段给不同值：冻结
        assertCode(ErrorCode.INVOICE_DATA_FROZEN, () -> orders.fillInvoiceData(CLERK, view.storeOrderNo(),
                new FillCmd("F-AC5-2", List.of(new FillLineCmd(2, "別的名字", null, null)), null, null)));
        assertCode(ErrorCode.INVOICE_DATA_FROZEN, () -> orders.fillInvoiceData(CLERK, view.storeOrderNo(),
                new FillCmd("F-AC5-3", List.of(new FillLineCmd(1, null, "EXEMPT", null)), null, null)));
        assertCode(ErrorCode.INVOICE_DATA_FROZEN, () -> orders.fillInvoiceData(CLERK, view.storeOrderNo(),
                new FillCmd("F-AC5-4", List.of(), CARRIER, null)));
    }

    @Test
    void ac6ZeroRatedOrExemptOnACustomLineNeedsTheOverridePermission() {
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> create(CLERK, "POS-AC6", "K-AC6",
                List.of(custom(1, 100, "外銷品", "ZERO_RATED")), List.of(), null));
        var view = create(CLERK, "POS-AC6", "K-AC6-2", List.of(custom(1, 100, "書籍", null)), List.of(), null);
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> orders.fillInvoiceData(CLERK, view.storeOrderNo(),
                new FillCmd("F-AC6", List.of(new FillLineCmd(1, null, "EXEMPT", null)), null, null)));
        assertEquals("EXEMPT", orders.fillInvoiceData(MANAGER, view.storeOrderNo(),
                new FillCmd("F-AC6-M", List.of(new FillLineCmd(1, null, "EXEMPT", null)), null, null)).lines().getFirst().taxType());
    }

    // ------------------------------------------------------------------ 取消

    private String orderState(StoreSaleView view) {
        return jdbc.queryForObject("SELECT CONCAT(status,'|',refunded_minor) FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo());
    }

    private ai.neargo.shop.trade.service.StoreOrderRefundService.RefundResult refund(StoreSaleView view, Long amount,
            String key) {
        return refunds.refund(new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true),
                new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(view.storeOrderNo(), amount, "客人退货", key));
    }

    private static ai.neargo.shop.trade.service.OrderPageQueryService.Query storeTab(List<String> payStates, String cursor,
            int size) {
        return new ai.neargo.shop.trade.service.OrderPageQueryService.Query(List.of("STORE"), payStates, null, null, null,
                "RETAIL", cursor, size, null, null, null);
    }

    /** 订单改造 Q1：门店订单 › 订单按付款状态筛选、计数，游标翻页，行上带付款状态、商品摘要 */
    @Test
    void storeOrderTabFiltersByPayStateCountsAndPagesByCursor() {
        var before = queries.summary("E1", List.of("S1"), storeTab(null, null, 1));
        var paid = create(CLERK, "POS-Q1-PAID", "K-Q1-PAID", List.of(custom(2, 500, "茶葉", "TAXABLE")), List.of(), null);
        pay(paid, 1000);
        var unpaid = sale("POS-Q1-UNPAID");
        var cancelled = sale("POS-Q1-CNL");
        orders.cancel(CLERK, cancelled.storeOrderNo(), null);
        var after = queries.summary("E1", List.of("S1"), storeTab(null, null, 1));
        for (String state : List.of("PAID", "UNPAID", "CANCELLED")) {
            assertEquals(before.getOrDefault(state, 0L) + 1, after.get(state), state);
        }
        // 计数和列表对得上：未付标签的行数 = 计数
        var unpaidRows = new java.util.ArrayList<ai.neargo.shop.trade.service.OrderPageQueryService.Row>();
        String cursor = null;
        do {
            var page = queries.page("E1", List.of("S1"), storeTab(List.of("UNPAID"), cursor, 50));
            unpaidRows.addAll(page.items());
            cursor = page.nextCursor();
        } while (cursor != null);
        assertEquals(after.get("UNPAID"), (long) unpaidRows.size());
        assertTrue(unpaidRows.stream().allMatch(r -> "UNPAID".equals(r.payState())));
        assertTrue(unpaidRows.stream().anyMatch(r -> r.storeOrderNo().equals(unpaid.storeOrderNo())));
        // 最新的在前；两行一页，第二页接着第一页
        var first = queries.page("E1", List.of("S1"), storeTab(null, null, 2));
        assertEquals(List.of(cancelled.storeOrderNo(), unpaid.storeOrderNo()),
                first.items().stream().map(ai.neargo.shop.trade.service.OrderPageQueryService.Row::storeOrderNo).toList());
        var second = queries.page("E1", List.of("S1"), storeTab(null, first.nextCursor(), 1));
        assertEquals(paid.storeOrderNo(), second.items().getFirst().storeOrderNo());
        var row = second.items().getFirst();
        assertEquals(List.of("PAID", "茶葉", 2, 1000L), List.of(row.payState(), row.itemSummary(), row.itemCount(),
                row.payAmount()));
        assertNotNull(row.checkoutAt());
        assertEquals(List.of(), queries.page("E1", List.of(), storeTab(null, null, 5)).items(), "没有门店权限一行不给");
        assertCode(ErrorCode.BAD_REQUEST, () -> queries.page("E1", List.of("S1"),
                new ai.neargo.shop.trade.service.OrderPageQueryService.Query(List.of("STORE", "ONLINE"), null, null,
                        null, null, null, null, 5, null, null, null)));
    }

    /** 订单改造 K6：取消后才付成功的收款记 LATE，任务原路退全额并记一行退回；订单仍是已取消、已退不变；重跑不再退 */
    @Test
    void lateCollectionOnACancelledOrderIsReturnedAutomaticallyOnce() {
        var view = sale("POS-K6-LATE");
        orders.cancel(CLERK, view.storeOrderNo(), "不要了");
        settlements.attachCollection(collection("PYO-K6-LATE", "S1", view.storeOrderNo(), "TWD", 1000));
        assertEquals("LATE", jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no='PYO-K6-LATE'",
                String.class));
        var job = new ai.neargo.shop.paybridge.LateCollectionReturnJob(collectionRows, settlements, collectionRefunds,
                java.time.Clock.systemUTC());
        collectionRefunds.status = "PROCESSING";
        job.run(null);
        assertEquals(0, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND store_order_no='"
                + view.storeOrderNo() + "'"), "处理中先不记");
        collectionRefunds.status = "SUCCEEDED";
        job.run(null);
        job.run(null);
        assertEquals(List.of("PYO-K6-LATE/1000/" + ai.neargo.shop.paybridge.LateCollectionReturnJob.outRefundNo("PYO-K6-LATE", 0)),
                collectionRefunds.calls.stream().filter(c -> c.startsWith("PYO-K6-LATE/")).distinct().toList(),
                "同一个外部退款号");
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND note='RETURN' AND amount_minor=-1000"
                + " AND store_order_no='" + view.storeOrderNo() + "'"));
        assertEquals(2, collectionRefunds.calls.stream().filter(c -> c.startsWith("PYO-K6-LATE/")).count(),
                "退回记上之后不再找 near-pay");
        assertEquals("CANCELLED|0", orderState(view));
    }

    /** 清单 A2：M6a 起付款链接也有收款尝试行；取消后链接才付成功，仍要自动原路退一次（不能当终端单排除） */
    @Test
    void lateLinkPaymentWithAnAttemptRowIsStillReturnedAutomaticallyOnce() {
        var view = sale("POS-A2-LATE");
        collect(view, "A2-LATE", "LINK");
        collected("A2-LATE");
        collectionAttempts.cancel("A2-LATE", "U1");
        orders.cancel(CLERK, view.storeOrderNo(), "不要了");
        assertTrue(settlements.attachCollection(collection("PYO-A2-LATE", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertEquals("LATE", jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no='PYO-A2-LATE'",
                String.class));
        var job = new ai.neargo.shop.paybridge.LateCollectionReturnJob(collectionRows, settlements, collectionRefunds,
                java.time.Clock.systemUTC());
        collectionRefunds.status = "SUCCEEDED";
        job.run(null);
        job.run(null);
        assertEquals(1, collectionRefunds.calls.stream().filter(c -> c.startsWith("PYO-A2-LATE/")).count(), "只退一次");
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND note='RETURN' AND amount_minor=-1000"
                + " AND store_order_no='" + view.storeOrderNo() + "'"));
    }

    /** G32 第 1 步：上一笔明确失败才换退款号；处理中、支付服务报错都还用原来的号，也不算失败 */
    @Test
    void aFailedAutomaticReturnIsRetriedWithANewRefundNumber() {
        var view = lateSale("POS-G32-RETRY", "PYO-G32-RETRY");
        var job = lateReturnJob(null);
        collectionRefunds.status = "PROCESSING";
        job.run(null);
        collectionRefunds.fails = new IllegalStateException("pay service down");
        job.run(null);
        collectionRefunds.fails = null;
        collectionRefunds.status = "FAILED";
        collectionRefunds.failCode = "CHANNEL_REJECTED";
        job.run(null);
        assertEquals(1, failedReturns("PYO-G32-RETRY"), "只有明确失败的那次算数");
        collectionRefunds.status = "PROCESSING";
        job.run(null);
        collectionRefunds.status = "SUCCEEDED";
        job.run(null);
        job.run(null);

        var numbers = lateRefundNumbers("PYO-G32-RETRY");
        String first = numbers.getFirst(), second = numbers.getLast();
        assertNotEquals(first, second, "明确失败后换号");
        assertEquals(List.of(first, first, first, first, second, first, second), numbers,
                "明确失败之前同一个号；之后每轮先问旧号，仍是失败才用新号；退成之后不再找支付服务");
        assertEquals("RETURN_FAILED|CHANNEL_REJECTED", jdbc.queryForObject("SELECT CONCAT(JSON_UNQUOTE(JSON_EXTRACT("
                + "offline_history,'$[0].action')),'|',JSON_UNQUOTE(JSON_EXTRACT(offline_history,'$[0].failCode')))"
                + " FROM ord_payment WHERE pay_order_no='PYO-G32-RETRY'", String.class));
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND note='RETURN' AND store_order_no='"
                + view.storeOrderNo() + "'"));
        assertEquals(List.of(), abnormal("S1", false, view), "自动退着的不进待办");
        assertEquals(List.of(), abnormal("S1", true, view), "自动退成的也不进");
        assertEquals("CANCELLED|0", orderState(view));
    }

    /** 换版时在途的退款要接得上：第一次的退款号不能变 */
    @Test
    void theFirstAutomaticReturnKeepsTheRefundNumberItAlwaysHad() {
        lateSale("POS-G32-FIRST", "PYO-G32-FIRST");
        lateReturnJob(null).run(null);
        assertEquals(List.of("LTR" + ai.neargo.shop.idem.IdempotencyScope.requestHash("LATE_RETURN_V1", "PYO-G32-FIRST")
                .substring(0, 29).toUpperCase(java.util.Locale.ROOT)), lateRefundNumbers("PYO-G32-FIRST"));
    }

    /** G32 第 1 步：失败满 3 次就停，进店里和运营的待办；人确认后再换一个号退 */
    @Test
    void anAutomaticReturnStopsAfterThreeFailuresAndWaitsForAPerson() {
        var view = lateSale("POS-G32-STOP", "PYO-G32-STOP");
        var job = lateReturnJob(null);
        collectionRefunds.status = "FAILED";
        for (int i = 0; i < 2; i++) job.run(null);
        assertEquals(List.of(), abnormal("S1", false, view), "没满 3 次还在自动退");
        assertCode(ErrorCode.NOT_FOUND, () -> abnormalPayments.confirm("E1", "S1", "PYO-G32-STOP", "U1"));
        for (int i = 0; i < 3; i++) job.run(null);
        assertEquals(1 + 2 + 3, lateRefundNumbers("PYO-G32-STOP").size(), "满 3 次不再自动退；每次换号前先问旧号");
        assertEquals(3, java.util.Set.copyOf(lateRefundNumbers("PYO-G32-STOP")).size(), "三次三个号");
        assertEquals(List.of("PYO-G32-STOP|LATE|1000"), abnormal("S1", false, view));
        assertEquals(List.of(), abnormal("S2", false, view), "别的门店看不到");
        assertTrue(abnormalPayments.list(null, null, false, 200).stream().anyMatch(i -> "PYO-G32-STOP".equals(i.payOrderNo())),
                "运营端也看得到");

        assertEquals("FAILED", abnormalPayments.confirm("E1", "S1", "PYO-G32-STOP", "U1").status());
        collectionRefunds.status = "SUCCEEDED";
        assertEquals("SUCCEEDED", abnormalPayments.confirm(null, null, "PYO-G32-STOP", "OPS1").status());
        assertEquals(5, java.util.Set.copyOf(lateRefundNumbers("PYO-G32-STOP")).size(), "人工每次失败后也换号");
        int sent = lateRefundNumbers("PYO-G32-STOP").size();
        job.run(null);
        assertEquals(sent, lateRefundNumbers("PYO-G32-STOP").size());
        assertEquals(List.of(), abnormal("S1", false, view));
        assertEquals(List.of("PYO-G32-STOP|LATE|1000"), abnormal("S1", true, view));
        assertEquals("CANCELLED|0", orderState(view));
    }

    /** 线上关单后到账的同一套：失败换号、满 3 次停、进待办、人工按原业务类型退 */
    @Test
    void aStoppedOnlineReturnIsFinishedFromTheTodoList() {
        var view = sale("POS-G32-ONLINE");
        orders.cancel(CLERK, view.storeOrderNo(), "逾期");
        assertTrue(settlements.recordLateOnline(view.storeOrderNo(), "PYO-G32-ONLINE", "MALL_ORDER", 1000, "TWD", "LINEPAY"));
        var calls = new java.util.ArrayList<String>();
        // 支付服务没装时什么都没发出去，不能算失败
        lateReturnJob(onlineReturns(null, calls)).run(null);
        assertEquals(0, failedReturns("PYO-G32-ONLINE"));
        var job = lateReturnJob(onlineReturns("REJECTED", calls));
        for (int i = 0; i < 4; i++) job.run(null);
        assertEquals(1 + 2 + 3, calls.size(), "满 3 次不再自动退；每次换号前先问旧号");
        assertEquals(3, java.util.Set.copyOf(calls).size(), "三次三个号");
        calls.forEach(c -> collectionRefunds.byOut.put(c.substring(c.lastIndexOf('/') + 1), "FAILED"));
        assertEquals(List.of("PYO-G32-ONLINE|LATE|1000"), abnormal("S1", false, view));

        collectionRefunds.status = "SUCCEEDED";
        var done = abnormalPayments.confirm("E1", "S1", "PYO-G32-ONLINE", "U1");
        assertEquals("SUCCEEDED", done.status());
        assertTrue(collectionRefunds.calls.getLast().startsWith("MALL_ORDER/PYO-G32-ONLINE/1000/"), "按原业务类型退");
        assertEquals("U1", jdbc.queryForObject("SELECT recorded_by FROM ord_payment WHERE purpose='REFUND' AND note='RETURN'"
                + " AND source='ONLINE' AND store_order_no=?", String.class, view.storeOrderNo()), "谁退的要留下");
        assertEquals(List.of(), abnormal("S1", false, view));
        assertEquals(List.of("PYO-G32-ONLINE|LATE|1000"), abnormal("S1", true, view));
    }

    /** 合并付款记的是几家店合计的钱：单店看不到也退不了；运营要能看到全部门店才给 */
    @Test
    void aStoppedOnlineReturnOfSeveralStoresIsLeftToOperatorsWhoSeeThemAll() {
        var mine = sale("POS-G32-PG1");
        var other = sale("POS-G32-PG2");
        for (var v : List.of(mine, other)) orders.cancel(CLERK, v.storeOrderNo(), "逾期");
        jdbc.update("UPDATE ord_store_order SET pay_group_no='PG-G32' WHERE store_order_no IN (?,?)", mine.storeOrderNo(),
                other.storeOrderNo());
        assertTrue(settlements.recordLateOnline("PG-G32", "PYO-G32-PG", "PAY_GROUP", 2000, "TWD", "LINEPAY"));
        var row = jdbc.queryForMap("SELECT store_order_no FROM ord_payment WHERE pay_order_no='PYO-G32-PG'");
        var second = mine.storeOrderNo().equals(row.get("store_order_no")) ? other : mine;
        jdbc.update("UPDATE ord_store_order SET entity_no='E-OTHER',store_no='S-OTHER' WHERE store_order_no=?",
                second.storeOrderNo());
        var job = lateReturnJob(onlineReturns("FAILED", new java.util.ArrayList<>()));
        for (int i = 0; i < 3; i++) job.run(null);

        assertTrue(abnormalPayments.list("E1", "S1", false, 200).stream().noneMatch(i -> "PYO-G32-PG".equals(i.payOrderNo())),
                "单店看不到别家的钱");
        assertCode(ErrorCode.NOT_FOUND, () -> abnormalPayments.confirm("E1", "S1", "PYO-G32-PG", "U1"));
        try {
            DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, java.util.Set.of("E1")));
            assertTrue(abnormalPayments.list(null, null, false, 200).stream()
                    .noneMatch(i -> "PYO-G32-PG".equals(i.payOrderNo())), "只管其中一家的运营也看不到");
            DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, java.util.Set.of("E1", "E-OTHER")));
            assertTrue(abnormalPayments.list(null, null, false, 200).stream().anyMatch(i -> "PYO-G32-PG".equals(i.payOrderNo())));
            collectionRefunds.status = "SUCCEEDED";
            assertEquals("SUCCEEDED", abnormalPayments.confirm(null, null, "PYO-G32-PG", "OPS1").status());
        } finally {
            DataScopeContext.clear();
        }
    }

    /** 换号重试碰上旧号后来退成：自动任务认旧号那一笔，不发新号，也不多记失败 */
    @Test
    void theAutomaticRetryTakesAnEarlierReturnThatSucceededLater() {
        var view = lateSale("POS-LR-AUTO", "PYO-LR-AUTO");
        var job = lateReturnJob(null);
        collectionRefunds.status = "FAILED";
        for (int i = 0; i < 2; i++) job.run(null);
        String second = LTR("PYO-LR-AUTO", 1);
        collectionRefunds.byOut.put(second, "SUCCEEDED");
        collectionRefunds.calls.clear();
        for (int i = 0; i < 2; i++) job.run(null);
        assertEquals(List.of(LTR("PYO-LR-AUTO", 0), second), lateRefundNumbers("PYO-LR-AUTO"), "问到第二个号已退就停，不发第三个号");
        assertEquals(List.of(refundNoOf(second) + "|RETURN"), refundRows(view));
        assertEquals(2, failedReturns("PYO-LR-AUTO"));
        assertEquals("CANCELLED|0", orderState(view));
    }

    /** 旧号有一笔不再是失败、但也还没成功，或者问不到：都不能换号 */
    @Test
    void noNewRefundNumberWhileAnEarlierOneIsNotKnownToHaveFailed() {
        var view = lateSale("POS-LR-WAIT", "PYO-LR-WAIT");
        var job = lateReturnJob(null);
        collectionRefunds.status = "FAILED";
        job.run(null);
        collectionRefunds.calls.clear();
        String first = LTR("PYO-LR-WAIT", 0);
        collectionRefunds.byOut.put(first, "PROCESSING");
        job.run(null);
        collectionRefunds.fails = BizException.of(ErrorCode.PAY_FORBIDDEN);
        job.run(null);
        assertEquals(List.of(first, first), lateRefundNumbers("PYO-LR-WAIT"));
        assertEquals(1, failedReturns("PYO-LR-WAIT"));
        assertEquals(List.of(), refundRows(view));
    }

    /** 自动退失败满 3 次转人工之后，自动退的一个旧号才退成：人工确认要按自动退的号去问，不能拿人工的号，否则等于又发一笔 */
    @Test
    void aPersonConfirmingTakesAnAutomaticReturnThatSucceededLater() {
        var view = lateSale("POS-LR-MANUAL", "PYO-LR-MANUAL");
        var job = lateReturnJob(null);
        collectionRefunds.status = "FAILED";
        for (int i = 0; i < 3; i++) job.run(null);
        assertEquals("FAILED", abnormalPayments.confirm("E1", "S1", "PYO-LR-MANUAL", "U1").status());
        collectionRefunds.calls.clear();
        // 又失败一次：三个自动的号加一个人工的号都问过，再换新号
        assertEquals("FAILED", abnormalPayments.confirm("E1", "S1", "PYO-LR-MANUAL", "U1").status());
        assertEquals(List.of(LTR("PYO-LR-MANUAL", 0), LTR("PYO-LR-MANUAL", 1), LTR("PYO-LR-MANUAL", 2),
                ABR("PYO-LR-MANUAL", 3), ABR("PYO-LR-MANUAL", 4)), lateRefundNumbers("PYO-LR-MANUAL"));

        String third = LTR("PYO-LR-MANUAL", 2);
        collectionRefunds.byOut.put(third, "SUCCEEDED");
        collectionRefunds.status = "PROCESSING";
        collectionRefunds.calls.clear();
        var done = abnormalPayments.confirm("E1", "S1", "PYO-LR-MANUAL", "U2");
        assertEquals(List.of("SUCCEEDED", refundNoOf(third)), List.of(done.status(), done.refundNo()));
        assertEquals(List.of(LTR("PYO-LR-MANUAL", 0), LTR("PYO-LR-MANUAL", 1), third), lateRefundNumbers("PYO-LR-MANUAL"),
                "只问了自动退用过的号，没有发新退款");
        assertEquals(List.of(refundNoOf(third) + "|RETURN"), refundRows(view));
        assertEquals(List.of(), abnormal("S1", false, view));
    }

    /** 旧号的成功由推送先到：记一行退回、离开待办，之后自动任务和人都不再退；换号后又退成的才留待人工 */
    @Test
    void aPushedLateSuccessEndsTheRetriesAndASecondOneIsLeftForReview() {
        var view = lateSale("POS-LR-PUSH", "PYO-LR-PUSH");
        var job = lateReturnJob(null);
        collectionRefunds.status = "FAILED";
        for (int i = 0; i < 3; i++) job.run(null);
        String first = refundNoOf(LTR("PYO-LR-PUSH", 0)), second = refundNoOf(LTR("PYO-LR-PUSH", 1));
        assertTrue(settlements.recordCollectionRefund("PYO-LR-PUSH", first, 1000, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        collectionRefunds.calls.clear();
        job.run(null);
        assertEquals(first, abnormalPayments.confirm("E1", "S1", "PYO-LR-PUSH", "U1").refundNo());
        assertEquals(List.of(), collectionRefunds.calls);
        assertEquals(List.of(), abnormal("S1", false, view));

        for (int i = 0; i < 2; i++) {
            assertTrue(settlements.recordCollectionRefund("PYO-LR-PUSH", second, 1000, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        }
        assertEquals(List.of(first + "|RETURN"), refundRows(view));
        assertEquals(1, lateReviews("PYO-LR-PUSH"));
        assertEquals("CANCELLED|0", orderState(view));
    }

    /** 线上关单后到账的同一套：推送、换号前回查都认旧号；退过一次之后再到的只留痕 */
    @Test
    void lateSuccessOfAnOnlineReturnIsTakenOnceFromThePushOrTheRecheck() {
        var pushed = sale("POS-LR-ON1");
        var asked = sale("POS-LR-ON2");
        for (var v : List.of(pushed, asked)) orders.cancel(CLERK, v.storeOrderNo(), "逾期");
        assertTrue(settlements.recordLateOnline(pushed.storeOrderNo(), "PYO-LR-ON1", "PAY_GROUP", 1000, "TWD", "LINEPAY"));
        assertTrue(settlements.recordLateOnline(asked.storeOrderNo(), "PYO-LR-ON2", "PAY_GROUP", 1000, "TWD", "LINEPAY"));
        var calls = new java.util.ArrayList<String>();
        var job = lateReturnJob(onlineReturns("FAILED", calls));
        for (int i = 0; i < 3; i++) job.run(null);
        calls.forEach(c -> collectionRefunds.byOut.put(c.substring(c.lastIndexOf('/') + 1), "FAILED"));

        for (int i = 0; i < 2; i++) {
            assertTrue(settlements.recordOnlineRefund("PYO-LR-ON1", "PRF-1", 1000, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        }
        assertEquals(List.of("PRF-1|RETURN"), refundRows(pushed));
        assertEquals(0, lateReviews("PYO-LR-ON1"), "同一笔重推不算退两次");
        for (int i = 0; i < 2; i++) {
            assertTrue(settlements.recordOnlineRefund("PYO-LR-ON1", "PRF-2", 1000, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        }
        assertEquals(List.of("PRF-1|RETURN"), refundRows(pushed));
        assertEquals(1, lateReviews("PYO-LR-ON1"));

        String first = LTR("PYO-LR-ON2", 0);
        collectionRefunds.byOut.put(first, "SUCCEEDED");
        collectionRefunds.calls.clear();
        assertEquals("SUCCEEDED", abnormalPayments.confirm("E1", "S1", "PYO-LR-ON2", "U1").status());
        assertEquals(List.of("PAY_GROUP/PYO-LR-ON2/1000/" + first), collectionRefunds.calls);
        assertEquals(List.of(refundNoOf(first) + "|RETURN"), refundRows(asked));
    }

    /** 多收的那笔上，订单退款判失败后又退成，金额正好等于多收的部分：记成订单退款，不能当成退回多收 */
    @Test
    void lateSuccessOfAnOrderRefundIsNotTakenAsTheOverpaymentReturn() {
        var view = sale("POS-LR-MIX");
        pay(view, 400);
        assertTrue(settlements.attachCollection(collection("PYO-LR-MIX", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "FAILED";
        var plan = refund(view, 400L, "LR-MIX-0001");
        assertEquals("COLLECT|FAILED", legState(plan.refundNo()));
        String refundNo = refundNoOf(collectionRefunds.calls.getLast().split("/")[2]);
        for (int i = 0; i < 2; i++) {
            assertTrue(settlements.recordCollectionRefund("PYO-LR-MIX", refundNo, 400, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        }
        assertEquals("COLLECT|SUCCEEDED", legState(plan.refundNo()));
        assertEquals("COMPLETED|400", orderState(view));
        assertEquals(List.of(refundNo + "|REFUND"), refundRows(view));
        assertEquals(List.of("PYO-LR-MIX|AMOUNT_MISMATCH|400"), abnormal("S1", false, view), "多收的还没退，仍在待办里");
    }

    /** 线上付的订单退款判失败后又退成：从推送补记，那一笔改回已退，可退额跟着减少 */
    @Test
    void lateSuccessOfAnOnlineOrderRefundIsBookedFromThePush() {
        var view = sale("POS-LR-ONORD");
        pay(view, 1000);
        jdbc.update("UPDATE ord_payment SET source='ONLINE',method='LINE_PAY',pay_channel='LINEPAY',pay_order_no='PYO-LR-ONORD',"
                + "offline_request_hash=NULL WHERE store_order_no=?", view.storeOrderNo());
        collectionRefunds.status = "FAILED";
        var plan = refund(view, 400L, "LR-ONORD-0001");
        assertEquals("COLLECT|FAILED", legState(plan.refundNo()));
        String refundNo = refundNoOf(collectionRefunds.calls.getLast().substring(
                collectionRefunds.calls.getLast().lastIndexOf('/') + 1));
        assertFalse(settlements.recordOnlineRefund("PYO-LR-ONORD", "PRF-OTHER", 400, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null),
                "不是统一退款发起的不碰");
        for (int i = 0; i < 2; i++) {
            assertTrue(settlements.recordOnlineRefund("PYO-LR-ONORD", refundNo, 400, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        }
        assertEquals("COLLECT|SUCCEEDED", legState(plan.refundNo()));
        assertEquals("COMPLETED|400", orderState(view));
        assertEquals(List.of(refundNo + "|REFUND"), refundRows(view));
        assertEquals("LINE_PAY", jdbc.queryForObject("SELECT method FROM ord_payment WHERE purpose='REFUND'"
                + " AND store_order_no=?", String.class, view.storeOrderNo()), "退款跟原收款同一种方式");
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(view, 700L, "LR-ONORD-0002"));
    }

    private static String LTR(String payOrderNo, int failed) {
        return ai.neargo.shop.trade.payment.AbnormalReturns.auto(payOrderNo, failed).outRefundNo();
    }

    private static String ABR(String payOrderNo, int failed) {
        return ai.neargo.shop.trade.payment.AbnormalReturns.manual(payOrderNo, failed, null).outRefundNo();
    }

    /** 替身给这个外部退款号的 near-pay 退款单号 */
    private static String refundNoOf(String outRefundNo) {
        return "RF-" + outRefundNo.substring(3, 13);
    }

    private List<String> refundRows(StoreSaleView view) {
        return jdbc.queryForList("SELECT CONCAT_WS('|',request_key,note) FROM ord_payment WHERE purpose='REFUND'"
                + " AND store_order_no=? ORDER BY id", String.class, view.storeOrderNo());
    }

    /** 留了几条「又退成一次，待人工」 */
    private int lateReviews(String payOrderNo) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ord_payment p, JSON_TABLE(p.offline_history,'$[*]'"
                + " COLUMNS(action VARCHAR(32) PATH '$.action')) j WHERE p.pay_order_no=? AND j.action='RETURN_LATE_SUCCEEDED'",
                Integer.class, payOrderNo);
    }

    /** 一张已取消、之后才收到 1000 的门店订单 */
    private StoreSaleView lateSale(String clientOrderNo, String payOrderNo) {
        var view = sale(clientOrderNo);
        orders.cancel(CLERK, view.storeOrderNo(), "不要了");
        assertTrue(settlements.attachCollection(collection(payOrderNo, "S1", view.storeOrderNo(), "TWD", 1000)));
        return view;
    }

    private ai.neargo.shop.paybridge.LateCollectionReturnJob lateReturnJob(
            ai.neargo.shop.trade.payment.OnlinePaymentService online) {
        var job = new ai.neargo.shop.paybridge.LateCollectionReturnJob(collectionRows, settlements, collectionRefunds,
                java.time.Clock.systemUTC());
        if (online != null) job.setOnline(online);
        return job;
    }

    private int failedReturns(String payOrderNo) {
        return jdbc.queryForObject("SELECT COALESCE(JSON_LENGTH(offline_history),0) FROM ord_payment WHERE pay_order_no=?",
                Integer.class, payOrderNo);
    }

    /** 这笔收款先后用过的退款号，按发出的顺序 */
    private List<String> lateRefundNumbers(String payOrderNo) {
        return collectionRefunds.calls.stream().filter(c -> c.startsWith(payOrderNo + "/"))
                .map(c -> c.substring(c.lastIndexOf('/') + 1)).toList();
    }

    /** @param status 支付服务每次都这么答；空 = 没装支付服务 */
    private static ai.neargo.shop.trade.payment.OnlinePaymentService onlineReturns(String status, List<String> calls) {
        var ports = new java.util.HashMap<String, Object>();
        if (status != null) {
            ports.put("p", new ai.neargo.shop.spi.pay.PaymentPort() {
                public PaymentHandle createPayment(InternalCreatePaymentCmd cmd) { return null; }
                public PaymentHandle queryPayment(String bizType, String payOrderNo, ai.neargo.shop.spi.pay.CallSource source) { return null; }
                public PaymentHandle closePayment(String bizType, String outOrderNo, String reason, ai.neargo.shop.spi.pay.CallSource source) { return null; }
                public RefundHandle requestRefund(InternalRefundCmd cmd) {
                    calls.add(cmd.bizType() + "/" + cmd.payOrderNo() + "/" + cmd.amountMinor() + "/" + cmd.outRefundNo());
                    return new RefundHandle("PRF-" + cmd.outRefundNo(), status, null);
                }
            });
        }
        return new ai.neargo.shop.trade.payment.impl.OnlinePaymentServiceImpl(
                new StaticListableBeanFactory(ports).getBeanProvider(ai.neargo.shop.spi.pay.PaymentPort.class),
                new StaticListableBeanFactory().getBeanProvider(ai.neargo.shop.spi.user.MerchantQueryPort.class), true);
    }

    /** 订单改造 C7 / G4：线上单关了才付成功的记 LATE（只记一次），任务按业务类型原路退全额、记一行退回；重跑不再退 */
    @Test
    void lateOnlinePaymentIsReturnedAutomaticallyOnce() {
        var view = sale("POS-C7-LATE");
        orders.cancel(CLERK, view.storeOrderNo(), "逾期");
        jdbc.update("UPDATE ord_store_order SET pay_group_no='PG-C7-LATE' WHERE store_order_no=?", view.storeOrderNo());
        assertFalse(settlements.recordLateOnline("PG-C7-NONE", "PYO-C7-NONE", "PAY_GROUP", 1000, "TWD", "LINEPAY"));
        assertTrue(settlements.recordLateOnline("PG-C7-LATE", "PYO-C7-LATE", "PAY_GROUP", 1000, "TWD", "LINEPAY"));
        assertFalse(settlements.recordLateOnline("PG-C7-LATE", "PYO-C7-LATE", "PAY_GROUP", 1000, "TWD", "LINEPAY"),
                "同一支付单只记一次");
        var calls = new java.util.ArrayList<String>();
        var status = new String[] {"PROCESSING"};
        var port = new ai.neargo.shop.spi.pay.PaymentPort() {
            public PaymentHandle createPayment(InternalCreatePaymentCmd cmd) { return null; }
            public PaymentHandle queryPayment(String bizType, String payOrderNo, ai.neargo.shop.spi.pay.CallSource source) { return null; }
            public PaymentHandle closePayment(String bizType, String outOrderNo, String reason, ai.neargo.shop.spi.pay.CallSource source) { return null; }
            public RefundHandle requestRefund(InternalRefundCmd cmd) {
                calls.add(cmd.bizType() + "/" + cmd.payOrderNo() + "/" + cmd.amountMinor() + "/" + cmd.outRefundNo());
                return new RefundHandle("PRF-C7-1", status[0], null);
            }
        };
        var online = new ai.neargo.shop.trade.payment.impl.OnlinePaymentServiceImpl(
                new org.springframework.beans.factory.support.StaticListableBeanFactory(java.util.Map.of("p", port))
                        .getBeanProvider(ai.neargo.shop.spi.pay.PaymentPort.class),
                new org.springframework.beans.factory.support.StaticListableBeanFactory()
                        .getBeanProvider(ai.neargo.shop.spi.user.MerchantQueryPort.class), true);
        var job = new ai.neargo.shop.paybridge.LateCollectionReturnJob(collectionRows, settlements, null,
                java.time.Clock.systemUTC());
        job.setOnline(online);
        job.run(null);
        assertEquals(0, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND store_order_no='"
                + view.storeOrderNo() + "'"), "处理中先不记");
        status[0] = "SUCCEEDED";
        job.run(null);
        job.run(null);
        String out = ai.neargo.shop.paybridge.LateCollectionReturnJob.outRefundNo("PYO-C7-LATE", 0);
        assertEquals(List.of("PAY_GROUP/PYO-C7-LATE/1000/" + out), calls.stream().distinct().toList());
        assertEquals(2, calls.size(), "退回记上之后不再找 near-pay");
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND note='RETURN' AND source='ONLINE'"
                + " AND amount_minor=-1000 AND store_order_no='" + view.storeOrderNo() + "'"));
        assertEquals("CANCELLED|0", orderState(view));
    }

    /** 订单改造 C8：现金先退一部分、再退剩余；退完转已退款并归还库存；同键重放不多退，同键不同金额冲突 */
    @Test
    void cashRefundsInPartsThenInFullRestoresStockAndReplaysByKey() {
        var view = create(CLERK, "POS-C8-CASH", "K-C8-CASH", List.of(sku("SKU-A", 2, 2500)), List.of(), null);
        pay(view, 5000);
        var first = refund(view, 400L, "C8-CASH-0001");
        assertEquals(List.of("CASH", 400L, "CASH_TO_RETURN"), List.of(first.legs().getFirst().kind(),
                first.legs().getFirst().amountMinor(), first.legs().getFirst().outcome()));
        assertFalse(first.replayed());
        assertEquals("COMPLETED|400", orderState(view));
        var again = refund(view, 400L, "C8-CASH-0001");
        assertTrue(again.replayed());
        assertEquals(first.refundNo(), again.refundNo());
        assertEquals("COMPLETED|400", orderState(view), "重放不多退");
        assertCode(ErrorCode.CONFLICT, () -> refund(view, 500L, "C8-CASH-0001"));
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(view, 4700L, "C8-CASH-0002"));

        var rest = refund(view, null, "C8-CASH-0003");
        assertEquals(4600, rest.amountMinor());
        assertEquals("REFUNDED|5000", orderState(view));
        assertTrue(stock.calls.contains("restore:SRF" + view.storeOrderNo() + ":SKU-A*2@S1"), stock.calls.toString());
        assertEquals(2, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND source='OFFLINE' AND store_order_no='"
                + view.storeOrderNo() + "'"));
        var latest = refunds.get(new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true),
                view.storeOrderNo(), null);
        assertEquals(rest.refundNo(), latest.refundNo());
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> refund(view, null, "C8-CASH-0004"));
    }

    // ------------------------------------------------------------------ 柜台按商品退（T2.3）

    private long itemId(StoreSaleView view) {
        return jdbc.queryForObject("SELECT id FROM ord_item WHERE store_order_no=? ORDER BY id LIMIT 1", Long.class,
                view.storeOrderNo());
    }

    private ai.neargo.shop.trade.service.StoreOrderRefundService.RefundResult refundLines(StoreSaleView view,
            Long amount, String key, long itemId, int qty) {
        return refunds.refund(REFUND_SCOPE, new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(
                view.storeOrderNo(), amount, "客人退货", key, List.of(lineQty(itemId, qty))));
    }

    private static ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty lineQty(long itemId, int qty) {
        return new ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty(itemId, qty);
    }

    /** 行上的已退件数|已退金额 */
    private String itemRefunded(long itemId) {
        return jdbc.queryForObject("SELECT CONCAT(refunded_qty,'|',refunded_minor) FROM ord_item WHERE id=?",
                String.class, itemId);
    }

    private List<String> restores() {
        synchronized (stock.calls) {
            return stock.calls.stream().filter(c -> c.startsWith("restore:")).toList();
        }
    }

    private List<Integer> refundableQty(StoreSaleView view) {
        return refunds.preview(REFUND_SCOPE, view.storeOrderNo(), null).lines().stream()
                .map(ai.neargo.shop.trade.service.StoreOrderRefundService.RefundableLine::refundableQty).toList();
    }

    /** T2.3 AC1–AC3：金额按行的实付分摊算，退成的那几件归还库存；分三次退与一次退完合计相同，库存合计只还一遍 */
    @Test
    void t23LineRefundTakesTheLinesShareRestoresThoseUnitsAndTheRestCanFollow() {
        var view = create(MANAGER, "POS-T23-LINES", "K-T23-LINES", List.of(sku("SKU-A", 3, 2500)),
                List.of(new AdjustmentCmd("DISCOUNT", "整單折扣", -500)), null);
        pay(view, 7000);
        long item = itemId(view);
        assertEquals(List.of(3), refundableQty(view));
        var asked = refunds.preview(REFUND_SCOPE, view.storeOrderNo(), null, List.of(lineQty(item, 1)));
        assertEquals(List.of("CASH|2300"), asked.legs().stream().map(l -> l.route() + "|" + l.amountMinor()).toList());

        var first = refundLines(view, null, "T23-LINES-0001", item, 1);
        assertEquals(2300, first.amountMinor(), "7000 分 3 件，台币取到元");
        assertEquals("COMPLETED|2300", orderState(view));
        assertEquals("1|2300", itemRefunded(item));
        assertEquals(List.of("restore:SRF" + first.refundNo() + ":SKU-A*1@S1"), restores(), "只还退成的这一件");
        assertTrue(refundLines(view, null, "T23-LINES-0001", item, 1).replayed());
        assertEquals("1|2300", itemRefunded(item), "重放不多退");
        assertEquals(1, restores().size(), "重放不多还");

        // 同时给金额：须与按行算的一致
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refundLines(view, 2500L, "T23-LINES-0002", item, 1));
        var second = refundLines(view, 2300L, "T23-LINES-0002", item, 1);
        assertEquals("COMPLETED|4600", orderState(view));
        assertEquals("2|4600", itemRefunded(item));
        assertEquals(List.of(1), refundableQty(view));

        // 剩下的全退：退剩余可退全额，取整的零头一并退掉
        var last = refundLines(view, null, "T23-LINES-0003", item, 1);
        assertEquals(2400, last.amountMinor());
        assertEquals("REFUNDED|7000", orderState(view));
        assertEquals("3|7000", itemRefunded(item));
        assertEquals(List.of("restore:SRF" + first.refundNo() + ":SKU-A*1@S1",
                "restore:SRF" + second.refundNo() + ":SKU-A*1@S1", "restore:SRF" + last.refundNo() + ":SKU-A*1@S1"),
                restores(), "三件各还一次，整单退完不再重复还");
    }

    /** T2.3 AC3：按行退过一件，剩下的按金额退完，整单归还只还剩下的那一件 */
    @Test
    void t23RefundingTheRestByAmountAfterALineRefundRestoresOnlyWhatIsLeft() {
        var view = create(CLERK, "POS-T23-MIX", "K-T23-MIX", List.of(sku("SKU-A", 2, 2500)), List.of(), null);
        pay(view, 5000);
        var first = refundLines(view, null, "T23-MIX-0001", itemId(view), 1);
        assertEquals(2500, first.amountMinor());
        var rest = refund(view, null, "T23-MIX-0002");
        assertEquals(2500, rest.amountMinor());
        assertEquals("REFUNDED|5000", orderState(view));
        assertEquals(List.of("restore:SRF" + first.refundNo() + ":SKU-A*1@S1",
                "restore:SRF" + view.storeOrderNo() + ":SKU-A*1@S1"), restores());
    }

    /** T2.3 AC4：行不属于这张单、同一行给两次、件数不对、金额对不上、没付清，都拒绝且不留痕 */
    @Test
    void t23LineRefundRefusesBadLinesAndQuantities() {
        var view = create(CLERK, "POS-T23-BAD", "K-T23-BAD", List.of(sku("SKU-A", 2, 2500)), List.of(), null);
        pay(view, 5000);
        var other = sale("POS-T23-OTHER");
        pay(other, 1000);
        long item = itemId(view);
        assertCode(ErrorCode.BAD_REQUEST, () -> refundLines(view, null, "T23-BAD-0001", itemId(other), 1));
        assertCode(ErrorCode.BAD_REQUEST, () -> refundLines(view, null, "T23-BAD-0002", item, 0));
        assertCode(ErrorCode.BAD_REQUEST, () -> refunds.refund(REFUND_SCOPE,
                new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(view.storeOrderNo(), null, "客人退货",
                        "T23-BAD-0003", List.of(lineQty(item, 1), lineQty(item, 1)))));
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refundLines(view, null, "T23-BAD-0004", item, 3));
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refundLines(view, 2000L, "T23-BAD-0005", item, 1));
        var unpaid = create(CLERK, "POS-T23-UNPAID", "K-T23-UNPAID", List.of(sku("SKU-A", 1, 2500)), List.of(), null);
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID,
                () -> refundLines(unpaid, null, "T23-BAD-0006", itemId(unpaid), 1));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_refund_obligation WHERE store_order_no='" + view.storeOrderNo() + "'"));
        assertEquals("COMPLETED|0", orderState(view));
        assertEquals("0|0", itemRefunded(item));
        assertTrue(restores().isEmpty(), restores().toString());

        // 退过一件之后，再要两件超过剩余
        refundLines(view, null, "T23-BAD-0007", item, 1);
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refundLines(view, null, "T23-BAD-0008", item, 2));
        assertEquals("1|2500", itemRefunded(item));
    }

    /** T2.3 AC6：刷卡的那一笔到终端退成之前，件数不记、库存不还；在途的件数占着 */
    @Test
    void t23LineRefundOnACardPaymentCountsAndRestoresOnlyWhenTheTerminalRefundSucceeds() {
        var view = create(CLERK, "POS-T23-CARD", "K-T23-CARD", List.of(sku("SKU-A", 2, 2500)), List.of(), null);
        var a = charge(view, "TP-T23-CARD", null);
        terminalPay.pay(a.attemptNo(), 5000);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-T23-CARD"));
        long item = itemId(view);

        var r = refundLines(view, null, "T23-CARD-0001", item, 1);
        assertEquals("TERMINAL_REQUIRED", r.legs().getFirst().outcome());
        assertEquals("0|0", itemRefunded(item));
        assertTrue(restores().isEmpty(), restores().toString());
        assertEquals(List.of(1), refundableQty(view), "在途的一件占着");
        assertCode(ErrorCode.AFTERSALE_AMOUNT_INVALID, () -> refundLines(view, null, "T23-CARD-0002", item, 2));

        String no = jdbc.queryForObject("SELECT refund_no FROM ord_terminal_refund WHERE refund_attempt_no=?",
                String.class, r.legs().getFirst().refundNo());
        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 2500L);
        assertEquals(Outcome.APPLIED, terminal.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + no + "|1",
                refundFacts(terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false), no, 2500, 2500)));
        assertEquals("CARD|SUCCEEDED", legState(r.refundNo()));
        assertEquals("1|2500", itemRefunded(item));
        assertEquals(List.of("restore:SRF" + r.refundNo() + ":SKU-A*1@S1"), restores());
        assertEquals(r.refundNo(), jdbc.queryForObject("SELECT JSON_UNQUOTE(JSON_EXTRACT(payload,'$.refundOrderNo'))"
                + " FROM sys_outbox WHERE aggregate_id=? AND event_type='STORE_ORDER_REFUNDED'", String.class,
                view.storeOrderNo()), "刷卡退成的事件带着退款单号");
    }

    /** §23.3 遗留、T2.3 AC7 / AC8：按报价建、用了券的单，部分退不退券；整单退完券退回，能再用 */
    @Test
    void t23QuotedOrderGivesTheCouponBackOnlyWhenTheWholeOrderIsRefunded() {
        when(members.userOf("MAIN", "E1", "S1", "M1")).thenReturn("U-M1");
        coupons.amounts.put("CP-RF", 200L);
        var order = quotedOrder(counter.create(CLERK, quoteCmd("POS-CP-RF", "M1", "NONE", "CP-RF", quoteSku("SKU-A", 2))),
                "K-CP-RF");
        assertEquals(4800, order.totalMinor());
        pay(order, 4800);
        assertEquals(order.storeOrderNo(), coupons.usedBy.get("CP-RF"));

        assertEquals(2400, refundLines(order, null, "CP-RF-0001", itemId(order), 1).amountMinor(), "每件退的是摊掉券之后的实付");
        deliverRefunds(order);
        assertEquals(order.storeOrderNo(), coupons.usedBy.get("CP-RF"), "部分退不退券");
        verify(activities, never()).release(order.storeOrderNo());

        refund(order, null, "CP-RF-0002");
        assertEquals("REFUNDED|4800", orderState(order));
        deliverRefunds(order);
        assertFalse(coupons.usedBy.containsKey("CP-RF"), "整单退完券退回");
        verify(activities, atLeastOnce()).release(order.storeOrderNo());
        var again = quotedOrder(counter.create(CLERK, quoteCmd("POS-CP-RF2", "M1", "NONE", "CP-RF", quoteSku("SKU-A", 1))),
                "K-CP-RF2");
        assertEquals(again.storeOrderNo(), coupons.usedBy.get("CP-RF"), "退回的券能再用");
    }

    /** 订单改造 C8：现金 + 扫码混合，倒序先退扫码（原路退，结果走事件 / 回查）再退现金；未付的单不能退 */
    @Test
    void mixedRefundGoesNewestFirstAndCollectionRefundSettlesByEventOrRefresh() {
        var view = sale("POS-C8-MIX");
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> refund(view, null, "C8-MIX-0000"));
        pay(view, 400);
        assertTrue(settlements.attachCollection(collection("PYO-C8-MIX", "S1", view.storeOrderNo(), "TWD", 600)));
        var r = refund(view, 800L, "C8-MIX-0001");
        assertEquals(List.of("COLLECT|600|PROCESSING", "CASH|200|CASH_TO_RETURN"), r.legs().stream()
                .map(l -> l.kind() + "|" + l.amountMinor() + "|" + l.outcome()).toList());
        assertEquals("PYO-C8-MIX", r.legs().getFirst().payOrderNo());
        assertEquals("COMPLETED|200", orderState(view), "原路退还没结果，只有现金那笔算已退");
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(view, 300L, "C8-MIX-0002"));
        // near-pay 退款成功事件到了
        String nearPayNo = r.legs().getFirst().refundNo();
        assertTrue(settlements.recordCollectionRefund("PYO-C8-MIX", nearPayNo, 600, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1"));
        assertEquals("COMPLETED|800", orderState(view));
        // 回查：near-pay 回已退，同一个退款号不再记第二次
        collectionRefunds.status = "SUCCEEDED";
        var got = refunds.get(new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true),
                view.storeOrderNo(), r.refundNo());
        assertEquals("SUCCEEDED", got.legs().getFirst().outcome());
        assertEquals("COMPLETED|800", orderState(view));
        var last = refund(view, null, "C8-MIX-0003");
        assertEquals(List.of("CASH|200|CASH_TO_RETURN"), last.legs().stream()
                .map(l -> l.kind() + "|" + l.amountMinor() + "|" + l.outcome()).toList());
        assertEquals("REFUNDED|1000", orderState(view));
    }

    /** 收款码收的、又退掉的：汇总里收和退在同一种方式那一行；退回重复款也一样 */
    @Test
    void refundsOfACollectionStayOnTheLineOfItsPaymentMethod() {
        var before = money();
        var view = sale("POS-RFM-1");
        for (String no : List.of("PYO-RFM-1", "PYO-RFM-2")) {
            assertTrue(settlements.attachCollection(new PaidCollection(no, "S1", view.storeOrderNo(), "TWD", 1000,
                    "LINEPAY", "LINE_PAY", "SHOW_QR")));
        }
        var at = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC);
        var r = refund(view, 400L, "RFM-0001");
        assertTrue(settlements.recordCollectionRefund("PYO-RFM-1", r.legs().getFirst().refundNo(), 400, at, "U1"));
        assertTrue(settlements.recordCollectionReturn("PYO-RFM-2", "PRF-RFM-2", 1000, at, "U1"));

        assertEquals(List.of("REFUND|LINE_PAY", "RETURN|LINE_PAY"), jdbc.queryForList("SELECT CONCAT_WS('|',note,method)"
                + " FROM ord_payment WHERE purpose='REFUND' AND store_order_no=? ORDER BY id", String.class,
                view.storeOrderNo()));
        var after = money();
        assertEquals(List.of(2000L, 400L, 1000L), delta(before, after, "NORMAL|LINE_PAY"));
        assertEquals(List.of(0L, 0L, 0L), delta(before, after, "NORMAL|OTHER"));
    }

    /** 清单 A4：付清后又到的重复款等人工退回，普通退款不能动它，退完正常那笔就算退完 */
    @Test
    void od6OrderRefundLeavesADuplicatePaymentAlone() {
        var view = sale("POS-OD6-DUP");
        assertTrue(settlements.attachCollection(collection("PYO-OD6-A", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertTrue(settlements.attachCollection(collection("PYO-OD6-B", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "SUCCEEDED";
        var r = refund(view, null, "OD6-DUP-0001");
        assertEquals(List.of("PYO-OD6-A|1000"), r.legs().stream().map(l -> l.payOrderNo() + "|" + l.amountMinor()).toList());
        assertEquals("REFUNDED|1000", orderState(view));
    }

    /** 清单 A4：重复款进待办，确认后整笔原路退；处理中再点、退完再点都是同一笔退款，不动订单的已退金额 */
    @Test
    void od6DuplicatePaymentIsReturnedOnceFromTheTodoList() {
        var view = sale("POS-OD6-TODO");
        assertTrue(settlements.attachCollection(collection("PYO-OD6-C", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertTrue(settlements.attachCollection(collection("PYO-OD6-D", "S1", view.storeOrderNo(), "TWD", 1000)));
        var todo = abnormal("S1", false, view);
        assertEquals(List.of("PYO-OD6-D|DUPLICATE|1000"), todo);
        assertEquals(List.of(), abnormal("S2", false, view), "别的门店看不到");
        assertCode(ErrorCode.NOT_FOUND, () -> abnormalPayments.confirm("E1", "S2", "PYO-OD6-D", "U1"));
        assertCode(ErrorCode.NOT_FOUND, () -> abnormalPayments.confirm(null, null, "PYO-OD6-C", "U1"));

        collectionRefunds.calls.clear();
        assertEquals("PROCESSING", abnormalPayments.confirm("E1", "S1", "PYO-OD6-D", "U1").status());
        assertEquals(List.of("PYO-OD6-D|DUPLICATE|1000"), abnormal("S1", false, view), "没结果前还在待办");
        collectionRefunds.status = "SUCCEEDED";
        var done = abnormalPayments.confirm(null, null, "PYO-OD6-D", "OPS1");
        assertEquals("SUCCEEDED", done.status());
        assertEquals(2, collectionRefunds.calls.size());
        assertEquals(1, java.util.Set.copyOf(collectionRefunds.calls).size(), "同一个退款号、同样的金额：near-pay 只退一次");
        // 事件晚到、再点一次：都不再记、不再退
        assertTrue(settlements.recordCollectionRefund("PYO-OD6-D", done.refundNo(), 1000, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        assertEquals(done.refundNo(), abnormalPayments.confirm("E1", "S1", "PYO-OD6-D", "U1").refundNo());
        assertEquals(2, collectionRefunds.calls.size());
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND note='RETURN' AND store_order_no='"
                + view.storeOrderNo() + "'"));
        assertEquals(List.of(), abnormal("S1", false, view));
        assertEquals(List.of("PYO-OD6-D|DUPLICATE|1000"), abnormal("S1", true, view));
        assertEquals("COMPLETED|0", orderState(view));
    }

    /** 渠道明确失败后再确认：换一个退款号重新退，失败的那笔留痕；处理中仍是同一个号 */
    @Test
    void od6AFailedReturnCanBeTriedAgainWithANewRefundNumber() {
        var view = sale("POS-OD6-RETRY");
        assertTrue(settlements.attachCollection(collection("PYO-OD6-R1", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertTrue(settlements.attachCollection(collection("PYO-OD6-R2", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.calls.clear();
        collectionRefunds.status = "PROCESSING";
        abnormalPayments.confirm("E1", "S1", "PYO-OD6-R2", "U1");
        collectionRefunds.status = "FAILED";
        var failed = abnormalPayments.confirm("E1", "S1", "PYO-OD6-R2", "U1");
        assertEquals("FAILED", failed.status());
        assertEquals(List.of("PYO-OD6-R2|DUPLICATE|1000"), abnormal("S1", false, view), "失败了仍在待办里");
        assertEquals(failed.refundNo() + "|U1", jdbc.queryForObject("SELECT CONCAT(JSON_UNQUOTE(JSON_EXTRACT(offline_history,"
                + "'$[0].refundNo')),'|',JSON_UNQUOTE(JSON_EXTRACT(offline_history,'$[0].operatorNo'))) FROM ord_payment"
                + " WHERE pay_order_no='PYO-OD6-R2'", String.class));
        collectionRefunds.status = "SUCCEEDED";
        var done = abnormalPayments.confirm("E1", "S1", "PYO-OD6-R2", "U1");
        assertEquals("SUCCEEDED", done.status());
        assertNotEquals(failed.refundNo(), done.refundNo());
        assertEquals(collectionRefunds.calls.get(0), collectionRefunds.calls.get(1), "处理中再点是同一个号");
        assertEquals(collectionRefunds.calls.get(1), collectionRefunds.calls.get(2), "换号前先拿失败过的号回查一次");
        assertNotEquals(collectionRefunds.calls.get(2), collectionRefunds.calls.get(3), "仍是失败：换号重退");
        assertEquals(List.of(), abnormal("S1", false, view));
    }

    /** 配套 near-pay 改判（a4b5fc52）：退回判失败后渠道又确认已退。再点确认先拿失败过的号回查，已退就认那一笔，不再发新的 */
    @Test
    void od6AFailedReturnThatLaterSucceededIsTakenOnTheNextConfirmWithoutANewRefund() {
        var view = sale("POS-OD6-LATE");
        assertTrue(settlements.attachCollection(collection("PYO-OD6-L1", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertTrue(settlements.attachCollection(collection("PYO-OD6-L2", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.calls.clear();
        collectionRefunds.status = "FAILED";
        var failed = abnormalPayments.confirm("E1", "S1", "PYO-OD6-L2", "U1");
        assertEquals("FAILED", failed.status());
        String oldOut = collectionRefunds.calls.getFirst().split("/")[2];
        // near-pay 改判：旧号已退；新号要是发出去会是处理中
        collectionRefunds.byOut.put(oldOut, "SUCCEEDED");
        collectionRefunds.status = "PROCESSING";
        collectionRefunds.calls.clear();
        var done = abnormalPayments.confirm("E1", "S1", "PYO-OD6-L2", "U2");
        assertEquals(List.of("SUCCEEDED", failed.refundNo()), List.of(done.status(), done.refundNo()));
        assertEquals(List.of("PYO-OD6-L2/1000/" + oldOut), collectionRefunds.calls, "只回查了旧号，没发新号");
        assertEquals(List.of(failed.refundNo()), jdbc.queryForList("SELECT request_key FROM ord_payment WHERE purpose='REFUND'"
                + " AND note='RETURN' AND store_order_no=?", String.class, view.storeOrderNo()));
        assertEquals(List.of(), abnormal("S1", false, view));
        assertEquals("COMPLETED|0", orderState(view));
    }

    /**
     * 旧号判失败、新号已退回之后，旧号的成功才到（钱实际退了两次）：不记第二行退回、不当成订单退款、不自动冲正；
     * 在原付款行的 offline_history 记一条 RETURN_LATE_SUCCEEDED 待人工，重到不重复记。
     */
    @Test
    void od6LateSuccessOfAnOldReturnAfterTheNewOneIsLeftForReviewNotRecordedTwice() {
        var view = sale("POS-OD6-TWICE");
        assertTrue(settlements.attachCollection(collection("PYO-OD6-T1", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertTrue(settlements.attachCollection(collection("PYO-OD6-T2", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "FAILED";
        var failed = abnormalPayments.confirm("E1", "S1", "PYO-OD6-T2", "U1");
        collectionRefunds.status = "SUCCEEDED";
        var done = abnormalPayments.confirm("E1", "S1", "PYO-OD6-T2", "U1");
        assertNotEquals(failed.refundNo(), done.refundNo());
        for (int i = 0; i < 2; i++) {
            assertTrue(settlements.recordCollectionRefund("PYO-OD6-T2", failed.refundNo(), 1000,
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        }
        assertEquals(List.of(done.refundNo() + "|RETURN"), jdbc.queryForList("SELECT CONCAT_WS('|',request_key,IFNULL(note,''))"
                + " FROM ord_payment WHERE purpose='REFUND' AND store_order_no=?", String.class, view.storeOrderNo()));
        assertEquals("COMPLETED|0", orderState(view));
        assertEquals(List.of("RETURN_FAILED|" + failed.refundNo(), "RETURN_LATE_SUCCEEDED|" + failed.refundNo()),
                jdbc.queryForList("SELECT CONCAT(j.action,'|',j.refund_no) FROM ord_payment p, JSON_TABLE(p.offline_history,"
                        + " '$[*]' COLUMNS(action VARCHAR(32) PATH '$.action', refund_no VARCHAR(64) PATH '$.refundNo')) j"
                        + " WHERE p.pay_order_no='PYO-OD6-T2' AND p.purpose='PAY'", String.class));
    }

    /** 多收那笔同理：旧号的成功晚于新号到，金额对得上超出额也不能当订单退款记 */
    @Test
    void od6LateSuccessOfAnOldOverpaymentReturnIsNotTakenAsAnOrderRefund() {
        var view = sale("POS-OD6-OVLATE");
        pay(view, 400);
        assertTrue(settlements.attachCollection(collection("PYO-OD6-OL", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "FAILED";
        var failed = abnormalPayments.confirm("E1", "S1", "PYO-OD6-OL", "U1");
        collectionRefunds.status = "SUCCEEDED";
        abnormalPayments.confirm("E1", "S1", "PYO-OD6-OL", "U1");
        assertTrue(settlements.recordCollectionRefund("PYO-OD6-OL", failed.refundNo(), 400, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        assertEquals("COMPLETED|0", orderState(view), "订单的已退不动");
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE purpose='REFUND' AND store_order_no=?",
                Long.class, view.storeOrderNo()));
    }

    /** 运营端的重复款待办按登录人的数据域给：只管别家商户的看不到，也退不了 */
    @Test
    void od6OperatorsOnlySeeAndReturnDuplicatesInTheirOwnScope() {
        var view = sale("POS-OD6-SCOPE");
        assertTrue(settlements.attachCollection(collection("PYO-OD6-S1", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertTrue(settlements.attachCollection(collection("PYO-OD6-S2", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "SUCCEEDED";
        try {
            DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, java.util.Set.of("E-OTHER")));
            assertEquals(List.of(), abnormalPayments.list(null, null, false, 200));
            assertCode(ErrorCode.NOT_FOUND, () -> abnormalPayments.confirm(null, null, "PYO-OD6-S2", "OPS1"));
            DataScopeContext.set(DataScopeSpec.of(ScopeDim.MERCHANT, java.util.Set.of("E1")));
            assertTrue(abnormalPayments.list(null, null, false, 200).stream().anyMatch(i -> "PYO-OD6-S2".equals(i.payOrderNo())));
            assertEquals("SUCCEEDED", abnormalPayments.confirm(null, null, "PYO-OD6-S2", "OPS1").status());
        } finally {
            DataScopeContext.clear();
        }
    }

    /** 等锁期间订单已收清、已取消，或应收变了：不再按旧金额出码 */
    @Test
    void aCollectionIsNotIssuedForAnOrderThatWasPaidCancelledOrPartlyPaidMeanwhile() {
        var paid = sale("POS-M3-PAID");
        pay(paid, 1000);
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> collect(paid, "M3-PAID", "QR"));
        var cancelled = sale("POS-M3-CANCEL");
        orders.cancel(CLERK, cancelled.storeOrderNo(), "不要了");
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> collect(cancelled, "M3-CANCEL", "QR"));
        var part = sale("POS-M3-PART");
        pay(part, 400);
        assertCode(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE, () -> collect(part, "M3-PART", "QR"));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_terminal_payment WHERE attempt_no LIKE 'M3-%'"));
    }

    /** 清单 A4：多收只退超出部分；剩下属于订单的照常能退，两种退款的结果不会记混 */
    @Test
    void od6OverpaymentReturnsOnlyTheExcess() {
        var view = sale("POS-OD6-OVER");
        pay(view, 400);
        assertTrue(settlements.attachCollection(collection("PYO-OD6-E", "S1", view.storeOrderNo(), "TWD", 1000)));
        assertEquals(List.of("PYO-OD6-E|AMOUNT_MISMATCH|400"), abnormal("S1", false, view));
        var r = refund(view, 600L, "OD6-OVER-0001");
        assertEquals(List.of("COLLECT|600"), r.legs().stream().map(l -> l.kind() + "|" + l.amountMinor()).toList());
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> abnormalPayments.confirm("E1", "S1", "PYO-OD6-E", "U1"));
        assertTrue(settlements.recordCollectionRefund("PYO-OD6-E", r.legs().getFirst().refundNo(), 600,
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1"));
        assertEquals("COMPLETED|600", orderState(view));
        collectionRefunds.status = "SUCCEEDED";
        refunds.get(new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true),
                view.storeOrderNo(), r.refundNo());
        // near-pay 的退款事件先到：金额正好是超出额，认成退回
        assertTrue(settlements.recordCollectionRefund("PYO-OD6-E", "RF-OPS-1", 400, java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), null));
        assertEquals("COMPLETED|600", orderState(view));
        assertEquals(List.of(), abnormal("S1", false, view));
        refund(view, null, "OD6-OVER-0002");
        assertEquals("REFUNDED|1000", orderState(view));
    }

    private List<String> abnormal(String storeNo, boolean done, StoreSaleView view) {
        return abnormalPayments.list("E1", storeNo, done, 200).stream()
                .filter(i -> view.storeOrderNo().equals(i.storeOrderNo()))
                .map(i -> i.payOrderNo() + "|" + i.reason() + "|" + i.returnMinor()).toList();
    }

    private static final ai.neargo.shop.trade.service.StoreOrderRefundService.Scope REFUND_SCOPE =
            new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true);

    private String legState(String refundNo) {
        return jdbc.queryForObject("SELECT GROUP_CONCAT(CONCAT_WS('|',kind,state) ORDER BY id) FROM ord_refund_obligation "
                + "WHERE execution_no=?", String.class, refundNo);
    }

    /** 清单 D1：原路退超时按处理中，后面的现金照常退；回查用同一个退款号重发，拿到结果 */
    @Test
    void d1TimedOutCollectionRefundIsProcessingAndDoesNotBlockTheCashLeg() {
        var view = sale("POS-D1-TIMEOUT");
        pay(view, 400);
        assertTrue(settlements.attachCollection(collection("PYO-D1-T", "S1", view.storeOrderNo(), "TWD", 600)));
        collectionRefunds.calls.clear();
        collectionRefunds.fails = new IllegalStateException("timeout");
        var r = refund(view, null, "D1-TIMEOUT-01");
        assertEquals(List.of("COLLECT|PROCESSING", "CASH|CASH_TO_RETURN"), r.legs().stream()
                .map(l -> l.kind() + "|" + l.outcome()).toList());
        assertEquals("COMPLETED|400", orderState(view));
        collectionRefunds.fails = null;
        collectionRefunds.status = "SUCCEEDED";
        assertEquals("SUCCEEDED", refunds.get(REFUND_SCOPE, view.storeOrderNo(), r.refundNo()).legs().getFirst().outcome());
        assertEquals("REFUNDED|1000", orderState(view));
        assertEquals(1, java.util.Set.copyOf(collectionRefunds.calls).size(), "同一个退款号");
    }

    /** 清单 D1：退款成功事件到了就收掉这一笔，不用等人来查；额度不重复占，列表不再显示处理中 */
    @Test
    void d1SuccessEventClosesTheLegWithoutAQuery() {
        var view = sale("POS-D1-EVENT");
        assertTrue(settlements.attachCollection(collection("PYO-D1-E", "S1", view.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "PROCESSING";
        var r = refund(view, 400L, "D1-EVENT-0001");
        assertTrue(settlements.recordCollectionRefund("PYO-D1-E", r.legs().getFirst().refundNo(), 400,
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC), "U1"));
        assertEquals("COLLECT|SUCCEEDED", legState(r.refundNo()));
        assertEquals(600, refund(view, null, "D1-EVENT-0002").amountMinor(), "剩下 600 都能退");
    }

    /** 清单 D2：先看再退：可退多少、每笔走哪条路线、下一步做什么 */
    @Test
    void d2PreviewAndResultTellTheRouteAndTheNextStep() {
        var view = sale("POS-D2-ROUTE");
        pay(view, 400);
        assertTrue(settlements.attachCollection(collection("PYO-D2", "S1", view.storeOrderNo(), "TWD", 600)));
        var preview = refunds.preview(REFUND_SCOPE, view.storeOrderNo(), 800L);
        assertEquals(1000, preview.refundableMinor());
        // 只知道支付单号的端：先问它属于哪张订单；不属于任何订单的照旧单独退
        assertEquals(view.storeOrderNo(), settlements.orderOfPayment("PYO-D2"));
        assertEquals(preview, refunds.previewByPayment(REFUND_SCOPE, "PYO-D2", 800L));
        assertNull(refunds.previewByPayment(REFUND_SCOPE, "PYO-D2-ALONE", null).storeOrderNo());
        assertEquals(List.of("ORIGINAL|600", "CASH|200"), preview.legs().stream().map(l -> l.route() + "|" + l.amountMinor()).toList());
        assertEquals(0, count("SELECT COUNT(*) FROM ord_refund_obligation WHERE store_order_no='" + view.storeOrderNo() + "'"));
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refunds.preview(REFUND_SCOPE, view.storeOrderNo(), 1100L));

        var r = refund(view, 800L, "D2-ROUTE-0001");
        assertEquals(List.of("ORIGINAL|WAIT", "CASH|RETURN_CASH"), r.legs().stream().map(l -> l.route() + "|" + l.nextStep()).toList());
        assertEquals("CASH", r.legs().get(1).paymentMethod());
        assertEquals(200, refunds.preview(REFUND_SCOPE, view.storeOrderNo(), null).refundableMinor(), "在途的不算可退");
        assertEquals(0, refunds.preview(REFUND_SCOPE, sale("POS-D2-UNPAID").storeOrderNo(), null).refundableMinor());
    }

    /** 清单 D1 / D3：没人来查时补偿任务自己回查；待人工确认照样带出来，人工确认后收尾，失败给原因 */
    @Test
    void d1ReconcileFollowsTheOriginalRefundToItsEnd() {
        var view = sale("POS-D1-RECON");
        assertTrue(settlements.attachCollection(collection("PYO-D1-R", "S1", view.storeOrderNo(), "TWD", 1000)));
        var r = refund(view, 400L, "D1-RECON-0001");
        collectionRefunds.pending = "MANUAL_CONFIRM";
        refundDue(r.refundNo());
        assertTrue(refunds.reconcile(50).pending() > 0, "待人工确认：查到了，还没退完");
        assertEquals("PROCESSING|MANUAL_CONFIRM", jdbc.queryForObject("SELECT CONCAT_WS('|',state,error_code) "
                + "FROM ord_refund_obligation WHERE execution_no=?", String.class, r.refundNo()));
        assertEquals("MANUAL_CONFIRM", refunds.get(REFUND_SCOPE, view.storeOrderNo(), r.refundNo()).legs().getFirst()
                .nextStep().name());
        collectionRefunds.pending = null;
        collectionRefunds.status = "FAILED";
        collectionRefunds.failCode = "REFUND:1163";
        refundDue(r.refundNo());
        refunds.reconcile(50);
        var failed = refunds.get(REFUND_SCOPE, view.storeOrderNo(), r.refundNo()).legs().getFirst();
        assertEquals(List.of("FAILED", "REFUND:1163"), List.of(failed.outcome(), failed.failCode()));
        assertTrue(failed.failMessage() != null && !failed.failMessage().isBlank());
        assertEquals(1000, refunds.preview(REFUND_SCOPE, view.storeOrderNo(), null).refundableMinor(), "失败的不占额度");
    }

    private void refundDue(String refundNo) {
        jdbc.update("UPDATE ord_refund_obligation SET next_attempt_at=0 WHERE execution_no=?", refundNo);
    }

    /** 清单 D1：终端退款成功事件同样收掉刷卡那一笔 */
    @Test
    void d1TerminalSuccessEventClosesTheCardLeg() {
        var a = paidCharge("POS-D1-CARD");
        var r = refunds.refund(REFUND_SCOPE, new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(
                a.storeOrderNo(), 400L, "退货", "D1-CARD-00001"));
        assertEquals("TERMINAL_REQUIRED", r.legs().getFirst().outcome());
        String no = jdbc.queryForObject("SELECT refund_no FROM ord_terminal_refund WHERE refund_attempt_no=?",
                String.class, r.legs().getFirst().refundNo());
        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 400L);
        assertEquals(Outcome.APPLIED, terminal.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + no + "|1",
                refundFacts(a, no, 400, 400)));
        assertEquals("CARD|SUCCEEDED", legState(r.refundNo()));
    }

    /** 清单 D3：near-pay 还在处理（含待人工确认）的终端退款，过了执行时限也不能当过期放掉额度 */
    @Test
    void d3TerminalRefundStillProcessingAtNearPayIsNotExpired() {
        var a = paidCharge("POS-D3-PARK");
        var r = refund(REFUNDER, a, "D3-PARK-1", 1000, null);
        refundPay.remote.put(r.refundNo(), new StoreTerminalRefundPort.Status(r.refundNo(), "PROCESSING"));
        backdate(r.refundAttemptNo(), 60);
        terminalRefunds.reconcile(10);
        assertTrue(refundStatus(r.refundAttemptNo()).startsWith("PROCESSING|"), refundStatus(r.refundAttemptNo()));
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(REFUNDER, a, "D3-PARK-2", 1000, null));
    }

    /** 清单 A1：收款码、付款链接有收款尝试行（M6a）也是原路退，不能当成刷卡去建终端退款 */
    @Test
    void refundOfACollectionWithAnAttemptRowGoesBackTheOriginalWayNotToATerminal() {
        for (String presentAs : List.of("QR", "LINK")) {
            String no = "A1-" + presentAs;
            var view = sale("POS-" + no);
            collect(view, no, presentAs);
            collected(no);
            assertTrue(settlements.attachCollection(collection("PYO-" + no, "S1", view.storeOrderNo(), "TWD", 1000)));
            collectionRefunds.status = "SUCCEEDED";
            var r = refund(view, null, no + "-0001");
            assertEquals(List.of("COLLECT|1000|SUCCEEDED"), r.legs().stream()
                    .map(l -> l.kind() + "|" + l.amountMinor() + "|" + l.outcome()).toList(), presentAs);
            assertEquals("REFUNDED|1000", orderState(view), presentAs);
        }
    }

    /** 订单改造 C6：取消先作废本单的收款码 / 付款链接；作废不了（付款待确认）就不取消 */
    @Test
    void cancelVoidsOpenCollectionsFirstAndIsBlockedWhileOneIsPending() {
        var view = sale("POS-C6-CNL");
        openCollections.clear = false;
        assertCode(ErrorCode.STORE_ORDER_COLLECTION_PENDING, () -> orders.cancel(CLERK, view.storeOrderNo(), "不要了"));
        assertEquals("WAIT_PAY", jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
        openCollections.clear = true;
        assertEquals("CANCELLED", orders.cancel(CLERK, view.storeOrderNo(), "不要了").status());
        assertEquals(List.of("S1/" + view.storeOrderNo() + "/U1", "S1/" + view.storeOrderNo() + "/U1"),
                openCollections.voided);
        // 已取消的单再取消：不再找支付服务
        orders.cancel(CLERK, view.storeOrderNo(), null);
        assertEquals(2, openCollections.voided.size());
    }

    @Test
    void cancelOnlyUnpaidAndIsRepeatable() {
        var view = create(CLERK, "POS-CANCEL", "K-CANCEL", List.of(custom(1, 100, null, null)), List.of(), null);
        assertEquals("CANCELLED", orders.cancel(CLERK, view.storeOrderNo(), "客人不要了").status());
        assertEquals("CANCELLED", orders.cancel(CLERK, view.storeOrderNo(), null).status());
        assertEquals("CANCELLED|客人不要了", jdbc.queryForObject("SELECT CONCAT_WS('|',status,cancel_reason) FROM ord_store_order "
                + "WHERE store_order_no=?", String.class, view.storeOrderNo()));
        var paid = create(CLERK, "POS-CANCEL-PAID", "K-CANCEL-PAID", List.of(custom(1, 100, null, null)), List.of(), null);
        markPaid(paid);
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> orders.cancel(CLERK, paid.storeOrderNo(), null));
        assertCode(ErrorCode.NOT_FOUND, () -> orders.get(new Scope("E1", "S2", "U1", false, false), view.storeOrderNo()));
    }

    // ------------------------------------------------------------------ AC9 / AC10 发票来源

    @Test
    void ac10PaidMixedTaxOrderSplitsTheDiscountByLargestRemainder() {
        var view = create(MANAGER, "POS-AC10", "K-AC10",
                List.of(sku("SKU-A", 1, 2500), custom(1, 1000, "外銷品", "ZERO_RATED")),
                List.of(new AdjustmentCmd("DISCOUNT", "整單折扣", -333)), null);
        markPaid(view);
        assertEquals("READY", orders.get(CLERK, view.storeOrderNo()).invoiceReadiness().state());
        var source = invoiceSource.load(new InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", view.storeOrderNo());
        assertEquals(List.of("Test Tissue|2500|TAXABLE", "外銷品|1000|ZERO", "折扣|-233|TAXABLE", "折扣|-100|ZERO"),
                source.lines().stream().map(l -> l.name() + "|" + l.amountMinor() + "|" + l.taxType()).toList());
        assertEquals(3167, source.totalMinor());
        assertEquals(source.totalMinor(), source.lines().stream().mapToLong(Line::amountMinor).sum());
        assertNull(source.buyerUserNo());
        // 已开票：准备度 ISSUED 并带发票号，开票资料锁死
        invoices.active.put(view.storeOrderNo(), new InvoicePort.InvoiceReceipt("IV-1", "TW_EGUI", "AB00000001",
                "11512", "1234", "ISSUED", false, "TWD", 3167));
        var issued = orders.get(CLERK, view.storeOrderNo()).invoiceReadiness();
        assertEquals(List.of("ISSUED", "IV-1"), List.of(issued.state(), issued.invoiceNo()));
        assertCode(ErrorCode.INVOICE_DATA_LOCKED, () -> orders.fillInvoiceData(CLERK, view.storeOrderNo(),
                new FillCmd("F-AC10", List.of(), CARRIER, null)));
    }

    @Test
    void ac9NotReadySourceCarriesTheSameMissingListIn26002() {
        var view = create(CLERK, "POS-AC9", "K-AC9", List.of(sku("SKU-A", 1, 2500), custom(1, 1000, "未定稅別", null)),
                List.of(), null);
        markPaid(view);
        assertEquals("NEEDS_INFO", orders.get(CLERK, view.storeOrderNo()).invoiceReadiness().state());
        var e = assertThrows(BizDetailedException.class, () -> invoiceSource.load(
                new InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", view.storeOrderNo()));
        assertEquals(ErrorCode.INVOICE_SOURCE_NOT_READY, e.errorCode());
        var expected = List.of(Map.of("lineNo", 2, "fields", List.of("taxType")));
        assertEquals(expected, e.details().get("missing"));
        var rendered = new GlobalExceptionHandler().onBizDetailed(e);
        assertEquals(26002, rendered.code());
        assertEquals(expected, rendered.data().get("missing"));
    }


    // ------------------------------------------------------------------ P2 · AC7 / AC16 收款挂单与付清

    @Test
    void ac7CashForTheFullTotalMarksPaidPublishesOrderPaidAndTurnsReady() {
        var view = create(CLERK, "POS-P2-CASH", "K-P2-CASH", List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(),
                null);
        assertEquals("NOT_PAID", view.invoiceReadiness().state());
        var record = pay(view, 1000);
        assertEquals(view.storeOrderNo(), record.orderNo());
        var paid = orders.get(CLERK, view.storeOrderNo());
        assertEquals(List.of("PAID", 1000L, "READY"),
                List.of(paid.status(), paid.paidMinor(), paid.invoiceReadiness().state()));
        // 订单改造 K3：付款落在门店订单上（状态、付款时间、完成时间），不再有合并支付单
        var row = jdbc.queryForMap("SELECT status sub_status,paid_at,completed_at,pay_state FROM ord_store_order"
                + " WHERE store_order_no=?", view.storeOrderNo());
        assertEquals(List.of("COMPLETED", "PAID"), List.of(row.get("sub_status"), row.get("pay_state")));
        assertTrue(row.get("paid_at") != null && row.get("completed_at") != null);
        assertEquals(0, count("SELECT COUNT(*) FROM ord_pay_group WHERE pay_group_no='" + view.storeOrderNo() + "'"));
        assertEquals(List.of("ORDER:" + view.storeOrderNo() + ":ORDER_PAID", "SUB_ORDER:" + view.storeOrderNo()
                + ":SUB_ORDER_PAID", "STORE_ORDER:" + view.storeOrderNo() + ":STORE_ORDER_PAID"), events(view));
        String payload = orderPaid(view).getPayload();
        assertTrue(payload.contains("\"payAmount\":1000") && payload.contains("\"payChannel\":\"OFFLINE\""), payload);
    }

    @Test
    void ac16SplitCashAndCollectionSettlesOnlyWhenTheSumReachesTheTotal() {
        var view = create(CLERK, "POS-P2-SPLIT", "K-P2-SPLIT", List.of(custom(1, 1000, "清潔用品", "TAXABLE")),
                List.of(), null);
        pay(view, 400);
        var partial = orders.get(CLERK, view.storeOrderNo());
        assertEquals(List.of("AWAITING_PAYMENT", 400L, "NOT_PAID"),
                List.of(partial.status(), partial.paidMinor(), partial.invoiceReadiness().state()));
        assertEquals(List.of(), events(view), "部分付款不发事件");
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> orders.cancel(CLERK, view.storeOrderNo(), null));
        assertTrue(settlements.attachCollection(collection("PYO-SPLIT-1", "S1", view.storeOrderNo(), "TWD", 600)));
        var paid = orders.get(CLERK, view.storeOrderNo());
        assertEquals(List.of("PAID", 1000L), List.of(paid.status(), paid.paidMinor()));
        assertNotNull(jdbc.queryForObject("SELECT paid_at FROM ord_store_order WHERE store_order_no=?", Long.class,
                view.storeOrderNo()));
        assertEquals(3, events(view).size());
    }

    /** 行业批量读（TDD-美业当日概览与服务历史 AC1、AC3）：每张与单张读相同，别店的读不到，查询次数不随张数增长。 */
    @Test
    void industryReadsManyOrdersInAFixedNumberOfQueries() {
        var port = new IndustryStoreOrderPortImpl(orders, null, collectionRows, null);
        var split = create(CLERK, "POS-LIST-1", "K-LIST-1", List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(), null);
        pay(split, 400);
        assertTrue(settlements.attachCollection(collection("PYO-LIST-1", "S1", split.storeOrderNo(), "TWD", 600)));
        var discounted = create(CLERK, "POS-LIST-2", "K-LIST-2", List.of(sku("SKU-A", 1, 2500), custom(1, 1000, null, null)),
                List.of(new AdjustmentCmd("DISCOUNT", "整單 9 折", -350)), null);
        var cancelled = create(CLERK, "POS-LIST-3", "K-LIST-3", List.of(custom(1, 700, "清潔用品", "TAXABLE")), List.of(), null);
        orders.cancel(CLERK, cancelled.storeOrderNo(), null);
        var over = create(CLERK, "POS-LIST-4", "K-LIST-4", List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(), null);
        assertTrue(settlements.attachCollection(collection("PYO-LIST-4", "S1", over.storeOrderNo(), "TWD", 1200)));
        var refs = java.util.stream.Stream.of(split, discounted, cancelled, over)
                .map(v -> new IndustryStoreOrderPort.Ref("E1", "S1", v.storeOrderNo())).toList();

        var one = new java.util.concurrent.atomic.AtomicInteger();
        var single = counting(one, () -> port.list(refs.subList(0, 1)));
        var many = new java.util.concurrent.atomic.AtomicInteger();
        var all = counting(many, () -> port.list(refs));

        // 收款方式只有单张读才给（TDD-美业核心流程补齐 AC14）
        assertEquals(java.util.Set.copyOf(refs.stream().map(r -> port.get("E1", "S1", r.storeOrderNo()))
                .map(v -> new IndustryStoreOrderPort.View(v.storeOrderNo(), v.clientOrderNo(), v.status(), v.currency(),
                        v.totalMinor(), v.paidMinor(), v.refundedMinor(), v.discountMinor())).toList()),
                java.util.Set.copyOf(all));
        var methods = port.get("E1", "S1", split.storeOrderNo()).paymentMethods();
        assertEquals("CASH", methods.getFirst());
        assertEquals(2, methods.size());
        assertEquals(List.of(), port.get("E1", "S1", discounted.storeOrderNo()).paymentMethods());
        assertEquals(1, single.size());
        assertEquals(3, one.get());
        assertEquals(one.get(), many.get());
        assertEquals(List.of(), port.list(List.of(new IndustryStoreOrderPort.Ref("E1", "S2", split.storeOrderNo()),
                new IndustryStoreOrderPort.Ref("E1", "S1", "OS-NONE"))));
        assertEquals(List.of(), port.list(List.of()));
    }

    /** 谁收清的（零售-门店订单收款与取消记录只读接口 §6）：每一笔各记各的人，付清的人是最后一笔的 */
    @Test
    void closingsNameWhoCollectedEachPayment() {
        var cashed = sale("POS-CL-CASH");
        pay(cashed, 1000);
        var split = sale("POS-CL-SPLIT");
        pay(split, 400);
        var card = terminal.create(new StoreTerminalPaymentService.Scope("E1", "S1", "U2"), split.storeOrderNo(),
                new StoreTerminalPaymentService.CreateCmd("CL-CARD", "P3-01", 600L, "TWD"));
        terminalPay.pay(card.attemptNo(), 600);
        assertEquals(Outcome.APPLIED, terminal.apply(card.attemptNo(), "EV-CL-CARD"));
        var code = collectedSale("POS-CL-QR", "SOCCLQR0000000000000000000000001", "QR");
        var standee = collectedSale("POS-CL-STD", "SOCCLSTD000000000000000000000001", "STANDEE");
        var online = sale("POS-CL-ONLINE");
        pay(online, 1000);
        jdbc.update("UPDATE ord_payment SET source='ONLINE',method='LINEPAY',recorded_by=NULL,offline_request_hash=NULL"
                + " WHERE store_order_no=?", online.storeOrderNo());

        var found = closings(cashed, split, code, standee, online);
        // 立牌的用例按入口数收款，这一笔不留给它
        jdbc.update("DELETE FROM ord_terminal_payment WHERE attempt_no='SOCCLSTD000000000000000000000001'");

        var clerk = new Actor("STAFF", "U1");
        var second = new Actor("STAFF", "U2");
        var customer = new Actor("CUSTOMER", null);
        assertEquals(List.of("PAID", clerk, List.of("CASH:1000:U1")), summary(found, cashed));
        assertEquals(List.of("PAID", second, List.of("CASH:400:U1", "CARD:600:U2")), summary(found, split));
        assertEquals(List.of("PAID", clerk, List.of("WX_NATIVE:1000:U1")), summary(found, code));
        assertEquals(List.of("PAID", customer, List.of("WX_NATIVE:1000:CUSTOMER")), summary(found, standee));
        assertEquals(List.of("PAID", customer, List.of("LINEPAY:1000:CUSTOMER")), summary(found, online));
        var paid = found.get(cashed.storeOrderNo());
        assertNull(paid.reason());
        assertTrue(Math.abs(System.currentTimeMillis() - paid.occurredAt()) < 60_000);
        assertTrue(Math.abs(System.currentTimeMillis() - paid.receipts().getFirst().receivedAt()) < 60_000,
                "实收时间不受时区影响");
    }

    /** 谁取消的；之后才到的钱、付清后重复到的钱都不列；付清后整笔退掉仍是付清 */
    @Test
    void closingsTellCancelledOrdersApartAndLeaveAbnormalMoneyOut() {
        var byClerk = lateSale("POS-CL-LATE", "PYO-CL-LATE");
        var bySystem = sale("POS-CL-SYS");
        orders.cancelForIndustry(new Scope("E1", "S1", "SYSTEM", false, false), bySystem.storeOrderNo(), "NO_SHOW");
        var twice = sale("POS-CL-TWICE");
        pay(twice, 1000);
        assertTrue(settlements.attachCollection(collection("PYO-CL-TWICE", "S1", twice.storeOrderNo(), "TWD", 1000)));
        var refunded = sale("POS-CL-REFUND");
        var received = pay(refunded, 1000);
        cash.refundCash(cashScope(), received.recordNo(),
                new OfflineRecordService.RefundCmd(1000, "退", received.version()));
        assertEquals("REFUNDED", orders.get(CLERK, refunded.storeOrderNo()).status());

        var found = closings(byClerk, bySystem, twice, refunded);

        assertEquals(List.of("CANCELLED", new Actor("STAFF", "U1"), List.of()), summary(found, byClerk));
        assertEquals("不要了", found.get(byClerk.storeOrderNo()).reason());
        assertEquals(List.of("CANCELLED", new Actor("SYSTEM", null), List.of()), summary(found, bySystem));
        assertEquals(List.of("PAID", new Actor("STAFF", "U1"), List.of("CASH:1000:U1")), summary(found, twice));
        assertEquals(List.of("PAID", new Actor("STAFF", "U1"), List.of("CASH:1000:U1")), summary(found, refunded));
    }

    /** 线上单由店员确认当面收款：整笔只记一行，盖住的每张单都列得出，各列自己的应付，加起来就是那一笔 */
    @Test
    void closingsShareOneCounterPaymentAmongTheOrdersItCovers() {
        var first = sale("POS-CL-GROUP-1");
        pay(first, 1000);
        var second = sale("POS-CL-GROUP-2");
        pay(second, 1000);
        for (var view : List.of(first, second)) {
            jdbc.update("DELETE FROM ord_payment WHERE store_order_no=?", view.storeOrderNo());
            jdbc.update("UPDATE ord_store_order SET pay_group_no='PG-CL-GROUP' WHERE store_order_no=?",
                    view.storeOrderNo());
        }
        assertEquals(1, collectionRows.insertGroupOffline("E1", "S1", "R-CL-GROUP", 2000, "TWD", "CASH", "PG-CL-GROUP",
                first.storeOrderNo(), "U2",
                ai.neargo.shop.trade.payment.OrderPaymentTimes.utc(java.time.Instant.now())));

        var found = closings(first, second);

        var expected = List.of("PAID", new Actor("STAFF", "U2"), List.of("CASH:1000:U2"));
        assertEquals(expected, summary(found, first));
        assertEquals(expected, summary(found, second));
    }

    @Test
    void closingsCoverOnlyFinishedOrdersOfThisStoreInThreeQueries() {
        var paid = sale("POS-CL-MINE");
        pay(paid, 1000);
        var other = sale("POS-CL-MINE-2");
        pay(other, 1000);
        var open = sale("POS-CL-OPEN");
        pay(open, 400);
        var one = new java.util.concurrent.atomic.AtomicInteger();
        counting(one, () -> closingReader().closings("E1", "S1", List.of(paid.storeOrderNo())));
        var many = new java.util.concurrent.atomic.AtomicInteger();
        var found = counting(many, () -> closingReader().closings("E1", "S1",
                List.of(paid.storeOrderNo(), other.storeOrderNo(), open.storeOrderNo(), "OS-NONE")));

        assertEquals(java.util.Set.of(paid.storeOrderNo(), other.storeOrderNo()),
                found.stream().map(Closing::storeOrderNo).collect(java.util.stream.Collectors.toSet()));
        assertEquals(List.of(3, 3), List.of(one.get(), many.get()));
        assertEquals(List.of(), closingReader().closings("E1", "S2", List.of(paid.storeOrderNo())));
        assertEquals(List.of(), closingReader().closings("E2", "S1", List.of(paid.storeOrderNo())));
        assertEquals(List.of(), closingReader().closings("E1", "S1", List.of()));
        assertEquals(List.of(), closingReader().closings("E1", "S1", null));
        assertCode(ErrorCode.BAD_REQUEST, () -> closingReader().closings("E1", "S1",
                java.util.Collections.nCopies(101, paid.storeOrderNo())));
    }

    private StoreOrderClosingServiceImpl closingReader() {
        return new StoreOrderClosingServiceImpl(statusLogs, receiptRows);
    }

    private Map<String, Closing> closings(StoreSaleView... views) {
        return closingReader().closings("E1", "S1", java.util.Arrays.stream(views).map(StoreSaleView::storeOrderNo)
                .toList()).stream().collect(java.util.stream.Collectors.toMap(Closing::storeOrderNo, c -> c));
    }

    private static List<Object> summary(Map<String, Closing> found, StoreSaleView view) {
        var closing = found.get(view.storeOrderNo());
        return List.of(closing.action(), closing.actor(), closing.receipts().stream().map(r -> r.method() + ":"
                + r.amountMinor() + ":" + (r.actor().no() == null ? r.actor().kind() : r.actor().no())).toList());
    }

    private StoreSaleView collectedSale(String clientNo, String attemptNo, String presentAs) {
        var view = sale(clientNo);
        collect(view, attemptNo, presentAs);
        collected(attemptNo);
        assertTrue(settlements.attachCollection(collection("PYO-" + attemptNo, "S1", view.storeOrderNo(), "TWD", 1000)));
        return view;
    }

    private <T> T counting(java.util.concurrent.atomic.AtomicInteger queries, java.util.function.Supplier<T> body) {
        SqlCounter.queries = queries;
        try {
            return body.get();
        } finally {
            SqlCounter.queries = null;
        }
    }

    /** 数一段代码发了几条查询。 */
    @org.apache.ibatis.plugin.Intercepts(@org.apache.ibatis.plugin.Signature(
            type = org.apache.ibatis.executor.statement.StatementHandler.class, method = "query",
            args = {java.sql.Statement.class, org.apache.ibatis.session.ResultHandler.class}))
    static class SqlCounter implements org.apache.ibatis.plugin.Interceptor {
        static volatile java.util.concurrent.atomic.AtomicInteger queries;

        @Override
        public Object intercept(org.apache.ibatis.plugin.Invocation call) throws Throwable {
            var counter = queries;
            if (counter != null) counter.incrementAndGet();
            return call.proceed();
        }
    }

    @Test
    void cashOverTheDueIsRefusedButAnOverpaidCollectionIsRecorded() {
        var view = create(CLERK, "POS-P2-OVER", "K-P2-OVER", List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(),
                null);
        assertCode(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE, () -> pay(view, 1200));
        assertEquals(0, orders.get(CLERK, view.storeOrderNo()).paidMinor());
        assertTrue(settlements.attachCollection(collection("PYO-OVER", "S1", view.storeOrderNo(), "TWD", 1200)));
        var paid = orders.get(CLERK, view.storeOrderNo());
        assertEquals(List.of("PAID", 1000L, 1200L), List.of(paid.status(), paid.totalMinor(), paid.paidMinor()));
        // 付清后再来的现金不挂（挂上就作废不掉）；后到的收款码照记（钱已经收了），不再转状态、不再发事件
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> pay(view, 100));
        assertTrue(settlements.attachCollection(collection("PYO-LATE", "S1", view.storeOrderNo(), "TWD", 50)));
        assertEquals(1250, orders.get(CLERK, view.storeOrderNo()).paidMinor());
        assertEquals(3, events(view).size());
    }

    @Test
    void voidingCashOnAnUnpaidOrderRecomputesButOnAPaidOrderIsRejected() {
        var view = create(CLERK, "POS-P2-VOID", "K-P2-VOID", List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(),
                null);
        var partial = pay(view, 300);
        cash.voidRecord(cashScope(), partial.recordNo(), new OfflineRecordService.VoidCmd("輸錯", partial.version()));
        assertEquals(0, orders.get(CLERK, view.storeOrderNo()).paidMinor());
        // 更正成更大的金额：就此付清
        var small = pay(view, 500);
        var corrected = cash.correct(cashScope(), small.recordNo(), new OfflineRecordService.CorrectCmd(1000, "TWD",
                "CASH", null, "少打一個零", small.version()));
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        assertCode(ErrorCode.STORE_ORDER_PAYMENT_LOCKED, () -> cash.voidRecord(cashScope(), small.recordNo(),
                new OfflineRecordService.VoidCmd("想作廢", corrected.version())));
        assertCode(ErrorCode.STORE_ORDER_PAYMENT_LOCKED, () -> cash.correct(cashScope(), small.recordNo(),
                new OfflineRecordService.CorrectCmd(900, "TWD", "CASH", null, "改", corrected.version())));
        assertEquals("CONFIRMED|1000", jdbc.queryForObject("SELECT CONCAT_WS('|',status,amount_minor) "
                + "FROM ord_payment WHERE record_no=?", String.class, small.recordNo()));
    }

    // ------------------------------------------------------------------ 柜台服务端算价（T2.1）

    private static ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd quoteCmd(String clientNo, String memberNo,
            String mode, String couponNo, ai.neargo.shop.trade.service.CounterQuoteService.LineCmd... lines) {
        return new ai.neargo.shop.trade.service.CounterQuoteService.QuoteCmd(clientNo, "TWD", List.of(lines), memberNo,
                mode, null, couponNo, null);
    }

    private static ai.neargo.shop.trade.service.CounterQuoteService.LineCmd quoteSku(String skuNo, int qty) {
        return new ai.neargo.shop.trade.service.CounterQuoteService.LineCmd("SKU", skuNo, qty, null, null, null, null);
    }

    private StoreSaleView quotedOrder(ai.neargo.shop.trade.service.CounterQuoteService.QuoteView quote, String key) {
        return counter.createOrder(CLERK, new ai.neargo.shop.trade.service.CounterQuoteService.OrderCmd(key,
                quote.quoteNo(), quote.confirmationDigest(), quote.clientOrderNo(),
                quote.lines().stream().map(l -> new ai.neargo.shop.trade.service.CounterQuoteService.OrderLine(
                        l.kind(), l.skuNo(), l.quantity(), l.unitPriceMinor())).toList(), null, null, null, null));
    }

    private String quoteState(String quoteNo) {
        return jdbc.queryForObject("SELECT CONCAT_WS('|',status,COALESCE(retained_ref,'-')) FROM ord_price_quote "
                + "WHERE quote_no=?", String.class, quoteNo);
    }

    @Test
    void quotedOrderLandsTheQuotedAmountsCommitsTheActivityAndConsumesTheQuote() {
        when(members.userOf("MAIN", "E1", "S1", "M1")).thenReturn("U-M1");
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("ACT-Q1"));
        when(activities.evaluate(org.mockito.ArgumentMatchers.eq("MAIN"), org.mockito.ArgumentMatchers.eq("E1"),
                org.mockito.ArgumentMatchers.eq("S1"), org.mockito.ArgumentMatchers.eq("U-M1"),
                org.mockito.ArgumentMatchers.eq("TWD"), org.mockito.ArgumentMatchers.eq("ACT-Q1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("ACT-Q1", "滿額折", 300, new long[] {5000, 0}, true));
        // 建单时活动的主人按报价金额重算扣量：期望金额必须是报价上的 300
        when(activities.apply(org.mockito.ArgumentMatchers.eq("MAIN"), org.mockito.ArgumentMatchers.eq("E1"),
                org.mockito.ArgumentMatchers.eq("S1"), any(), any(), org.mockito.ArgumentMatchers.eq("U-M1"),
                org.mockito.ArgumentMatchers.eq("TWD"), org.mockito.ArgumentMatchers.eq("ACT-Q1"),
                org.mockito.ArgumentMatchers.eq(300L), anyList()))
                .thenReturn(new OrderActivityService.Use("USE-Q1", "AV-Q1", new long[] {5000, 0}, true));

        var quote = counter.create(CLERK, quoteCmd("POS-QUOTED", "M1", null, null, quoteSku("SKU-A", 2),
                new ai.neargo.shop.trade.service.CounterQuoteService.LineCmd("CUSTOM", null, 1, 500L, "包裝", "TAXABLE", null)));
        assertEquals(new ai.neargo.shop.trade.service.CounterQuoteService.Totals(5500, 300, 5200), quote.totals());
        assertEquals("ACTIVE|-", quoteState(quote.quoteNo()));

        var order = quotedOrder(quote, "K-QUOTED");

        assertEquals(quote.totals().receivableMinor(), order.totalMinor());
        assertEquals("5500|300|5200", jdbc.queryForObject("SELECT CONCAT_WS('|',goods_amount,discount_amount,pay_amount) "
                + "FROM ord_store_order WHERE store_order_no=?", String.class, order.storeOrderNo()));
        // 订单行上的实付分摊 = 报价上每行的应付
        assertEquals(quote.lines().stream().map(l -> l.payableMinor()).toList(), jdbc.queryForList(
                "SELECT paid_share_minor FROM ord_item WHERE store_order_no=? ORDER BY id", Long.class, order.storeOrderNo()));
        assertEquals(1, count("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE allocation_kind='ACTIVITY' "
                + "AND application_ref='USE-Q1' AND rule_version='AV-Q1' AND amount_minor=300"));
        assertEquals("CONSUMED|" + order.storeOrderNo(), quoteState(quote.quoteNo()));
        // 一张单一套报价：订单指向收银员确认的那张，行写在它下面，会员号也记上了（付清、活动效果要读）
        assertEquals(1, count("SELECT COUNT(*) FROM ord_price_quote WHERE retained_ref='" + order.storeOrderNo() + "'"));
        assertEquals(quote.quoteNo(), jdbc.queryForObject("SELECT quote_no FROM ord_store_order WHERE store_order_no=?",
                String.class, order.storeOrderNo()));
        assertEquals(2, count("SELECT COUNT(*) FROM ord_price_quote_line WHERE quote_no='" + quote.quoteNo() + "'"));
        assertEquals(new PosActivitySaleMapper.Facts(1, "M1"),
                saleFacts.canonicalFacts("MAIN", order.storeOrderNo(), order.storeOrderNo()));
        assertEquals(1, saleFacts.recordCanonicalMembership("MAIN", order.storeOrderNo(), order.storeOrderNo(), true));
        assertEquals("1", jdbc.queryForObject("SELECT JSON_VALUE(facts_snapshot,'$.memberAtPayment') FROM ord_price_quote "
                + "WHERE quote_no=?", String.class, quote.quoteNo()));
        assertEquals(order.storeOrderNo(), counter.get(CLERK, quote.quoteNo()).storeOrderNo());
        // 重送同一张报价：回原单，不再建
        assertEquals(order.storeOrderNo(), quotedOrder(quote, "K-QUOTED").storeOrderNo());
        assertEquals(1, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-QUOTED'"));
    }

    @Test
    void supersededOrExpiredQuoteMakesNoOrder() {
        var first = counter.create(CLERK, quoteCmd("POS-REQUOTE", null, "NONE", null, quoteSku("SKU-A", 1)));
        var second = counter.create(CLERK, quoteCmd("POS-REQUOTE", null, "NONE", null, quoteSku("SKU-A", 2)));
        assertEquals("SUPERSEDED|-", quoteState(first.quoteNo()));
        assertEquals("SUPERSEDED", counter.get(CLERK, first.quoteNo()).status());
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> quotedOrder(first, "K-REQUOTE-1"));

        jdbc.update("UPDATE ord_price_quote SET expires_at=UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE quote_no=?",
                second.quoteNo());
        var expired = counter.get(CLERK, second.quoteNo());
        assertEquals("EXPIRED", expired.status());
        assertCode(ErrorCode.CHECKOUT_QUOTE_STALE, () -> quotedOrder(expired, "K-REQUOTE-2"));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-REQUOTE'"));
        assertTrue(stock.locked.isEmpty());

        // 别的门店拿不到这张报价
        assertCode(ErrorCode.NOT_FOUND, () -> counter.get(new Scope("E1", "S9", "U9", false, false), second.quoteNo()));
    }

    @Test
    void couponHeldByAnOpenOrderRefusesTheSecondOrderUntilTheFirstIsCancelled() {
        when(members.userOf("MAIN", "E1", "S1", "M1")).thenReturn("U-M1");
        coupons.amounts.put("CP-1", 200L);
        // 试算不占券：两张报价都带得上同一张券
        var one = counter.create(CLERK, quoteCmd("POS-CP-1", "M1", "NONE", "CP-1", quoteSku("SKU-A", 1)));
        var two = counter.create(CLERK, quoteCmd("POS-CP-2", "M1", "NONE", "CP-1", quoteSku("SKU-A", 1)));
        assertEquals(2300, one.totals().receivableMinor());
        assertEquals(2300, two.totals().receivableMinor());

        var first = quotedOrder(one, "K-CP-1");
        assertEquals(2300, first.totalMinor());
        assertEquals(first.storeOrderNo(), coupons.usedBy.get("CP-1"));
        assertEquals(one.quoteNo() + "|200", jdbc.queryForObject("SELECT CONCAT_WS('|',q.quote_no,q.coupon_discount_minor) "
                + "FROM ord_price_quote q JOIN ord_store_order s ON s.quote_no=q.quote_no WHERE s.store_order_no=?",
                String.class, first.storeOrderNo()));

        // 第二张单建单时券已被占：整单回滚，报价仍可用（换掉券重新试算即可）
        stock.locked.clear();
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE, () -> quotedOrder(two, "K-CP-2"));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-CP-2'"));
        assertEquals("ACTIVE|-", quoteState(two.quoteNo()));
        assertTrue(stock.locked.isEmpty());
        // 再试算也带不上这张券：整笔报错，由收银员去掉券再试算
        assertCode(ErrorCode.COUPON_NOT_APPLICABLE,
                () -> counter.create(CLERK, quoteCmd("POS-CP-2", "M1", "NONE", "CP-1", quoteSku("SKU-A", 1))));

        // 第一张单取消后券退回，第二张单才用得上
        orders.cancel(CLERK, first.storeOrderNo(), "不買了");
        assertFalse(coupons.usedBy.containsKey("CP-1"));
        var again = counter.create(CLERK, quoteCmd("POS-CP-2", "M1", "NONE", "CP-1", quoteSku("SKU-A", 1)));
        var second = quotedOrder(again, "K-CP-2B");
        assertEquals(2300, second.totalMinor());
        assertEquals(second.storeOrderNo(), coupons.usedBy.get("CP-1"));
    }

    // ------------------------------------------------------------------ 挂单认领后按报价建单（TDD-挂单认领按报价建单）

    static final Counter FLOOR = new Counter("E1", "S1", "U-FLOOR"), DESK = new Counter("E1", "S1", CLERK.operatorNo());

    /** 店员挂一张 SKU-A × 2，收银员认领 */
    private String parkAndClaim(String key) {
        String no = holds.park(FLOOR, key, "TWD", List.of(new PosHoldService.Item("SKU-A", 2, 2500))).holdNo();
        assertEquals(PosHoldStatus.CLAIMED, holds.claim(DESK, no, "TOKEN-" + key).status());
        return no;
    }

    private QuoteView quoteHold(Scope scope, String clientNo, String holdNo, String token, String memberNo, String mode,
            String couponNo) {
        return counter.create(scope, new CounterQuoteService.QuoteCmd(clientNo, "TWD", null, memberNo, mode, null,
                couponNo, null, new HoldCmd(holdNo, token)));
    }

    private QuoteView quoteHold(String clientNo, String holdNo, String token) {
        return quoteHold(CLERK, clientNo, holdNo, token, null, "NONE", null);
    }

    private String holdState(String holdNo) {
        return jdbc.queryForObject("SELECT CONCAT_WS('|',status,COALESCE(store_order_no,'-'),COALESCE(record_no,'-'))"
                + " FROM ord_pos_hold WHERE hold_no=?", String.class, holdNo);
    }

    private long ordersOf(String clientNoPrefix) {
        return count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no LIKE '" + clientNoPrefix + "%'");
    }

    @Test
    void claimedHoldIsQuotedWithMemberActivityAndCouponThenPaidByCard() {
        when(members.userOf("MAIN", "E1", "S1", "M1")).thenReturn("U-M1");
        when(activities.running("MAIN", "E1", "S1")).thenReturn(List.of("ACT-H1"));
        when(activities.evaluate(eq("MAIN"), eq("E1"), eq("S1"), eq("U-M1"), eq("TWD"), eq("ACT-H1"), anyList()))
                .thenReturn(new OrderActivityService.Offer("ACT-H1", "滿額折", 300, new long[] {5000}, true));
        when(activities.apply(eq("MAIN"), eq("E1"), eq("S1"), any(), any(), eq("U-M1"), eq("TWD"), eq("ACT-H1"),
                eq(300L), anyList())).thenReturn(new OrderActivityService.Use("USE-H1", "AV-H1", new long[] {5000}, true));
        coupons.amounts.put("CP-H1", 200L);
        String no = parkAndClaim("HOLD-FLOW-0000001");

        var quote = quoteHold(CLERK, "POS-HOLD-FLOW", no, "TOKEN-HOLD-FLOW-0000001", "M1", null, "CP-H1");
        assertEquals(new CounterQuoteService.Totals(5000, 500, 4500), quote.totals());
        assertEquals(no, quote.holdNo());
        assertEquals(no, counter.get(CLERK, quote.quoteNo()).holdNo(), "读报价也认得出挂单");
        assertEquals("CLAIMED|-|-", holdState(no), "试算不动挂单");

        var order = quotedOrder(quote, "K-HOLD-FLOW");
        assertEquals("AWAITING_PAYMENT", order.status());
        assertEquals(4500, order.totalMinor());
        assertEquals("ORDERED|" + order.storeOrderNo() + "|-", holdState(no));
        assertEquals("CONSUMED|" + order.storeOrderNo(), quoteState(quote.quoteNo()));
        assertEquals(order.storeOrderNo(), coupons.usedBy.get("CP-H1"));
        assertEquals("U-M1", jdbc.queryForObject("SELECT user_no FROM ord_store_order WHERE store_order_no=?",
                String.class, order.storeOrderNo()));
        assertTrue(holds.list(DESK).stream().noneMatch(t -> t.holdNo().equals(no)));

        var card = charge(order, "TP-HOLD-FLOW", null);
        terminalPay.pay(card.attemptNo(), 4500);
        assertEquals(Outcome.APPLIED, terminal.apply(card.attemptNo(), "EV-HOLD-FLOW"));
        assertEquals("PAID", orders.get(CLERK, order.storeOrderNo()).status());
        // 响应丢了重送：回原单
        assertEquals(order.storeOrderNo(), quotedOrder(quote, "K-HOLD-FLOW").storeOrderNo());
        assertEquals(1, ordersOf("POS-HOLD-FLOW"));
    }

    @Test
    void aHoldIsRepricedAndTheQuoteShowsWhatItWasParkedAt() {
        String no = parkAndClaim("HOLD-PRICE-000001");
        // 挂单之后门店改过价：挂的时候是 2400，现在是 2500
        jdbc.update("UPDATE ord_pos_hold SET amount_minor=4800, items=JSON_SET(items,'$[0].unitPriceMinor',2400)"
                + " WHERE hold_no=?", no);

        var line = quoteHold("POS-HOLD-PRICE", no, "TOKEN-HOLD-PRICE-000001").lines().getFirst();
        assertEquals(List.of(2400L, 2500L, 2500L, 5000L), List.of(line.heldUnitPriceMinor(), line.listPriceMinor(),
                line.unitPriceMinor(), line.amountMinor()));
        var plain = counter.create(CLERK, quoteCmd("POS-HOLD-PLAIN", null, "NONE", null, quoteSku("SKU-A", 1)));
        assertNull(plain.holdNo());
        assertNull(plain.lines().getFirst().heldUnitPriceMinor());
    }

    @Test
    void aHoldWhoseOrderFailsStaysClaimedAndCanGoBack() {
        String no = parkAndClaim("HOLD-FAIL-0000001"), token = "TOKEN-HOLD-FAIL-0000001";
        var quote = quoteHold("POS-HOLD-FAIL", no, token);
        stock.shortSkus.add("SKU-A");
        assertCode(ErrorCode.STOCK_SHORT_ITEMS, () -> quotedOrder(quote, "K-HOLD-FAIL"));
        assertEquals("CLAIMED|-|-", holdState(no));
        assertEquals("ACTIVE|-", quoteState(quote.quoteNo()));
        assertEquals(0, ordersOf("POS-HOLD-FAIL"));

        holds.release(DESK, no, token);
        stock.shortSkus.clear();
        assertCode(ErrorCode.CONFLICT, () -> quotedOrder(quote, "K-HOLD-FAIL"));
        assertEquals(0, ordersOf("POS-HOLD-FAIL"));
        // 同一个令牌再领回来，还没过期的报价照样能确认
        holds.claim(DESK, no, token);
        assertEquals("ORDERED|" + quotedOrder(quote, "K-HOLD-FAIL").storeOrderNo() + "|-", holdState(no));
        assertCode(ErrorCode.CONFLICT, () -> holds.release(DESK, no, token));
        assertCode(ErrorCode.CONFLICT, () -> holds.claim(DESK, no, token));
    }

    @Test
    void concurrentConfirmsOfOneHoldMakeOneOrder() throws Exception {
        for (int round = 0; round < 4; round++) {
            String key = "HOLD-RACE-000000" + round, no = parkAndClaim(key), client = "POS-HOLD-RACE-" + round;
            var one = quoteHold(client + "-A", no, "TOKEN-" + key);
            var two = quoteHold(client + "-B", no, "TOKEN-" + key);
            var outcomes = race(() -> quotedOrder(one, "K-" + client + "-A"), () -> quotedOrder(two, "K-" + client + "-B"));
            assertEquals(1, outcomes.stream().filter(StoreSaleView.class::isInstance).count(), outcomes.toString());
            assertEquals(1, outcomes.stream().filter(o -> o instanceof BizException e
                    && e.errorCode() == ErrorCode.CONFLICT).count(), outcomes.toString());
            assertEquals(1, ordersOf(client));

            // 同一张报价同时送两次：两次都拿到同一张单
            String again = "HOLD-TWIN-000000" + round, twin = parkAndClaim(again);
            var quote = quoteHold("POS-HOLD-TWIN-" + round, twin, "TOKEN-" + again);
            var same = race(() -> quotedOrder(quote, "K-TWIN"), () -> quotedOrder(quote, "K-TWIN"));
            assertTrue(same.stream().allMatch(StoreSaleView.class::isInstance), same.toString());
            assertEquals(1, same.stream().map(o -> ((StoreSaleView) o).storeOrderNo()).distinct().count());
            assertEquals(1, ordersOf("POS-HOLD-TWIN-" + round));
        }
    }

    @Test
    void oldCashEntryAndTheQuoteCannotBothSellTheHold() throws Exception {
        String no = parkAndClaim("HOLD-OLD-00000001"), token = "TOKEN-HOLD-OLD-00000001";
        var quote = quoteHold("POS-HOLD-OLD", no, token);
        var outcomes = race(() -> quotedOrder(quote, "K-HOLD-OLD"), () -> holds.pay(DESK, no, token, 5000, "TWD"));
        assertEquals(1, outcomes.stream().filter(o -> o instanceof BizException e
                && e.errorCode() == ErrorCode.CONFLICT).count(), outcomes.toString());
        assertEquals(1, ordersOf("POS-HOLD-OLD") + ordersOf("POS-" + no));

        // 旧入口自己照旧：建单、记现金、付清一次做完，重送回原收据
        String cash = parkAndClaim("HOLD-CASH-0000001");
        var receipt = holds.pay(DESK, cash, "TOKEN-HOLD-CASH-0000001", 5000, "TWD");
        assertEquals("PAID|" + receipt.storeOrderNo() + "|" + receipt.recordNo(), holdState(cash));
        assertEquals("PAID", orders.get(CLERK, receipt.storeOrderNo()).status());
        assertEquals(receipt, holds.pay(DESK, cash, "TOKEN-HOLD-CASH-0000001", 5000, "TWD"));
    }

    @Test
    void onlyTheCurrentClaimCanQuoteOrOrderAHold() {
        String no = parkAndClaim("HOLD-LEASE-000001"), token = "TOKEN-HOLD-LEASE-000001";
        assertCode(ErrorCode.CONFLICT, () -> quoteHold("POS-HOLD-LEASE", no, "TOKEN-SOMEONE-ELSE-1"));
        assertCode(ErrorCode.CONFLICT, () -> quoteHold(MANAGER, "POS-HOLD-LEASE", no, token, null, "NONE", null));
        assertCode(ErrorCode.NOT_FOUND, () -> quoteHold(new Scope("E1", "S9", "U1", false, false), "POS-HOLD-LEASE",
                no, token, null, "NONE", null));
        var quote = quoteHold("POS-HOLD-LEASE", no, token);

        // 单号已经是另一张单：挂单没卖掉，不把那张单当成它的
        create(CLERK, "POS-HOLD-TAKEN", "K-HOLD-TAKEN", List.of(custom(1, 100, "x", "TAXABLE")), List.of(), null);
        var taken = quoteHold("POS-HOLD-TAKEN", no, token);
        assertCode(ErrorCode.CONFLICT, () -> quotedOrder(taken, "K-HOLD-TAKEN-2"));
        assertEquals("CLAIMED|-|-", holdState(no));

        // 租约到了、被别人领走：手上的报价用不了
        jdbc.update("UPDATE ord_pos_hold SET lease_end=NOW(3) - INTERVAL 1 SECOND WHERE hold_no=?", no);
        assertCode(ErrorCode.CONFLICT, () -> quotedOrder(quote, "K-HOLD-LEASE"));
        assertCode(ErrorCode.CONFLICT, () -> quoteHold("POS-HOLD-LEASE", no, token));
        holds.claim(new Counter("E1", "S1", MANAGER.operatorNo()), no, "TOKEN-MANAGER-000001");
        assertCode(ErrorCode.CONFLICT, () -> quotedOrder(quote, "K-HOLD-LEASE"));
        assertEquals(0, ordersOf("POS-HOLD-LEASE"));
        assertEquals("CLAIMED|-|-", holdState(no));
    }

    @Test
    void posQuoteLinesPaymentMembershipAndRepeatedCashRefundUseOriginalOrder() {
        when(members.userOf("MAIN","E1","S1","M1")).thenReturn("U-M1");
        when(members.active("MAIN","E1","S1","M1")).thenReturn(true);
        when(activities.apply(any(),any(),any(),any(),any(),any(),any(),any(),org.mockito.ArgumentMatchers.anyLong(),any()))
                .thenReturn(new OrderActivityService.Use("USE-POS","AV1",new long[]{2500,0},true));
        var cmd=new CreateCmd("K-EFFECT","POS-EFFECT","POS","TWD",
                List.of(sku("SKU-A",1,2500),custom(1,500,"包裝","TAXABLE")),
                List.of(new AdjustmentCmd("ACTIVITY",null,-200,"ACT-POS")),null,null,1,"M1");
        var order=orders.create(CLERK,cmd);
        assertEquals(order.storeOrderNo(),orders.create(CLERK,cmd).storeOrderNo());
        assertEquals(1,count("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE allocation_kind='ACTIVITY' AND application_ref='USE-POS' AND rule_version='AV1' AND amount_minor=200"));
        var receipt=pay(order,2800);
        var facts=saleFacts.canonicalLines("MAIN","E1","S1","ACT-POS",0,Long.MAX_VALUE,java.time.LocalDateTime.now().plusYears(1))
                .stream().filter(l->order.storeOrderNo().equals(l.subNo())).toList();
        assertEquals(2,facts.size());
        assertTrue(facts.getFirst().memberAtPayment());
        assertEquals(2800L,facts.stream().mapToLong(PosActivitySaleMapper.Line::paid).sum());
        assertEquals(200L,facts.stream().mapToLong(PosActivitySaleMapper.Line::discount).sum());
        var refund=new OfflineRecordService.RefundCmd(2800,"整單退",receipt.version());
        cash.refundCash(cashScope(),receipt.recordNo(),refund);
        cash.refundCash(cashScope(),receipt.recordNo(),refund);
        assertTrue(saleFacts.canonicalLines("MAIN","E1","S1","ACT-POS",0,Long.MAX_VALUE,java.time.LocalDateTime.now().plusYears(1))
                .stream().filter(l->order.storeOrderNo().equals(l.subNo())).allMatch(PosActivitySaleMapper.Line::cashReturned));
    }

    @Test
    void cashRefundIsFullAuditedAndIdempotent() {
        var order = create(CLERK, "POS-FULL-REFUND", "K-FULL-REFUND",
                List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(), null);
        var received = pay(order, 1000);
        var partial = new OfflineRecordService.RefundCmd(500, "測試", received.version());
        var full = new OfflineRecordService.RefundCmd(1000, "測試", received.version());
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> cash.refundCash(cashScope(), received.recordNo(), partial));
        invoices.active.put(order.storeOrderNo(), new InvoicePort.InvoiceReceipt("IV-REFUND", "TW_EGUI",
                "AB00000001", "11512", "1234", "ISSUED", false, "TWD", 1000));
        assertCode(ErrorCode.INVOICE_DATA_LOCKED, () -> cash.refundCash(cashScope(), received.recordNo(), full));
        invoices.active.remove(order.storeOrderNo());

        var refunded = cash.refundCash(cashScope(), received.recordNo(), full);
        var replay = cash.refundCash(cashScope(), received.recordNo(), full);
        assertEquals("REFUNDED", refunded.status());
        assertEquals(1000, refunded.amountMinor());
        assertEquals(refunded, replay);
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE corrects_record_no='"
                + received.recordNo() + "' AND amount_minor=-1000"));
        var after = orders.get(CLERK, order.storeOrderNo());
        assertEquals("REFUNDED", after.status());
        assertEquals(0, after.paidMinor());
        assertEquals("REFUNDED|1000|FULL", jdbc.queryForObject(
                "SELECT CONCAT_WS('|',status,refunded_minor,refund_progress) FROM ord_store_order WHERE store_order_no=?",
                String.class, order.storeOrderNo()));
        assertCode(ErrorCode.INVOICE_SOURCE_NOT_READY, () -> invoices.source.load(
                new InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", order.storeOrderNo()));
    }

    /** 订单改造 C5：分次付现金，累计到应付才付清 */
    @Test
    void cashInInstalmentsSettlesOnlyAtTheTotal() {
        var view = sale("POS-C5-SPLIT");
        pay(view, 300);
        pay(view, 300);
        assertEquals(600, orders.get(CLERK, view.storeOrderNo()).paidMinor());
        assertNotEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        pay(view, 400);
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        assertEquals(3, count("SELECT COUNT(*) FROM ord_payment WHERE source='OFFLINE' AND store_order_no='"
                + view.storeOrderNo() + "'"));
    }

    /** C5：现金 + 刷卡混合付清；终端收款进行中不收现金（否则终端按旧应付收款会多收） */
    @Test
    void cashThenCardSettlesAndCashWhileTheTerminalIsChargingIsRejected() {
        var view = sale("POS-C5-MIX");
        pay(view, 400);
        var a = charge(view, "C5-MIX", null);
        assertEquals(600, a.amountMinor());
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> pay(view, 100));
        assertEquals(400, orders.get(CLERK, view.storeOrderNo()).paidMinor(), "被拒的现金不落");
        terminalPay.pay(a.attemptNo(), 600);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-C5"));
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        assertEquals(1000, orders.get(CLERK, view.storeOrderNo()).paidMinor());
    }

    @Test
    void cashInAnotherCurrencyOrOnACancelledOrderIsRejectedAndNothingIsRecorded() {
        var usd = orders.create(CLERK, new CreateCmd("K-P2-USD", "POS-P2-USD", "POS", "USD",
                List.of(custom(1, 1000, "x", "TAXABLE")), List.of(), null, null));
        assertCode(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH, () -> pay(usd, 1000));
        var cancelled = create(CLERK, "POS-P2-CNL", "K-P2-CNL", List.of(custom(1, 1000, "x", "TAXABLE")), List.of(),
                null);
        orders.cancel(CLERK, cancelled.storeOrderNo(), null);
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> pay(cancelled, 1000));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_payment WHERE source='OFFLINE' AND store_order_no IN ('"
                + usd.storeOrderNo() + "','" + cancelled.storeOrderNo() + "')"));
    }

    @Test
    void collectionAttachesByBizNoOfTheSameStoreOnlyOnceAndViaThePaidPayOrder() {
        var view = create(CLERK, "POS-P2-COL", "K-P2-COL", List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(),
                null);
        assertFalse(settlements.attachCollection(collection("PYO-OTHER", "S2", view.storeOrderNo(), "TWD", 1000)),
                "别店的收款不挂");
        assertFalse(settlements.attachCollection(collection("PYO-JPY", "S1", view.storeOrderNo(), "JPY", 1000)),
                "币别不符不挂");
        assertFalse(settlements.attachCollection(collection("PYO-NOTSTORE", "S1", "OS-NOT-A-STORE-ORDER", "TWD", 1)));
        assertEquals(0, orders.get(CLERK, view.storeOrderNo()).paidMinor());
        // 回调 / 对账补单交来的是支付单号：按支付域确认的事实挂（金额取支付单实收），重复到达只挂一次
        payOrders.byNo.put("PYO-PAID-1", collection("PYO-PAID-1", "S1", view.storeOrderNo(), "TWD", 1000));
        settlements.onPayOrderSucceeded("PYO-PAID-1");
        settlements.onPayOrderSucceeded("PYO-PAID-1");
        settlements.onPayOrderSucceeded("PYO-UNKNOWN");
        var paid = orders.get(CLERK, view.storeOrderNo());
        assertEquals(List.of("PAID", 1000L), List.of(paid.status(), paid.paidMinor()));
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE source='STORE_COLLECT' AND store_order_no='"
                + view.storeOrderNo() + "'"));
        assertNotNull(jdbc.queryForObject("SELECT paid_at FROM ord_store_order WHERE store_order_no=?",
                Long.class, view.storeOrderNo()));
        assertEquals(3, events(view).size());
    }

    /** 店员记的两笔同时到，合起来超过应收：只收得进一笔，另一笔回 20044 且不落库；补上差额才付清 */
    @Test
    void twoCashPaymentsAtOnceNeverAddUpToMoreThanTheDue() throws Exception {
        for (int round = 0; round < 4; round++) {
            var view = create(CLERK, "POS-P2-OVER-RACE-" + round, "K-P2-OVER-RACE-" + round,
                    List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(), null);
            var outcomes = race(() -> pay(view, 600), () -> pay(view, 600));
            assertEquals(1, outcomes.stream().filter(StoreOrderMysqlTest::isOverDue).count(), outcomes.toString());
            assertEquals(1, outcomes.stream().filter(o -> !(o instanceof Throwable)).count(), outcomes.toString());
            assertEquals(600, orders.get(CLERK, view.storeOrderNo()).paidMinor(), "被拒的那笔没有算进已收");
            assertEquals(1, cashRows(view), "被拒的那笔没有落库");
            assertEquals(0, events(view).size(), "没付清不发事件");
            pay(view, 400);
            var paid = orders.get(CLERK, view.storeOrderNo());
            assertEquals(List.of("PAID", 1000L), List.of(paid.status(), paid.paidMinor()));
            assertEquals(3, events(view).size(), "一次付清、一组事件");
        }
    }

    /**
     * 现金与收款码同时到，合起来超过应收，谁先谁后都不会多收：收款码先到，现金被拒；现金先到，顾客的钱已经到帐拒不了，
     * 超出的 200 进多收待办等着退，订单留下的仍是应收
     */
    @Test
    void concurrentPaymentsSettleExactlyOnceAndPublishOneEvent() throws Exception {
        for (int round = 0; round < 4; round++) {
            var view = create(CLERK, "POS-P2-RACE-" + round, "K-P2-RACE-" + round,
                    List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(), null);
            String collected = "PYO-RACE-" + round;
            var outcomes = race(() -> pay(view, 600), () -> settlements.attachCollection(
                    collection(collected, "S1", view.storeOrderNo(), "TWD", 600)));
            assertEquals(true, outcomes.get(1), "顾客付的一定挂上");
            if (isOverDue(outcomes.get(0))) {
                assertEquals(600, orders.get(CLERK, view.storeOrderNo()).paidMinor(), "被拒的现金没有算进已收");
                assertEquals(0, cashRows(view), "被拒的现金没有落库");
                assertEquals(0, events(view).size(), "没付清不发事件");
                pay(view, 400);
                assertEquals(1000, orders.get(CLERK, view.storeOrderNo()).paidMinor());
                assertEquals(List.of(), abnormal("S1", false, view));
            } else {
                assertFalse(outcomes.get(0) instanceof Throwable, outcomes.toString());
                assertEquals(1200, orders.get(CLERK, view.storeOrderNo()).paidMinor());
                assertEquals(List.of(collected + "|AMOUNT_MISMATCH|200"), abnormal("S1", false, view), "超出的等着退");
            }
            assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
            assertEquals(3, events(view).size(), "一次付清、一组事件");
        }
        // 两笔各自足额的现金同时到：一笔付清，另一笔回 20024 且不落库
        var view = create(CLERK, "POS-P2-RACE-CASH", "K-P2-RACE-CASH", List.of(custom(1, 1000, "x", "TAXABLE")),
                List.of(), null);
        var outcomes = race(() -> pay(view, 1000), () -> pay(view, 1000));
        assertEquals(1, outcomes.stream().filter(o -> o instanceof BizException e
                && e.errorCode() == ErrorCode.STORE_ORDER_STATE_INVALID).count(), outcomes.toString());
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE source='OFFLINE' AND store_order_no='"
                + view.storeOrderNo() + "'"));
        assertEquals(3, events(view).size());
    }

    // ------------------------------------------------------------------ P2 · AC6 / AC11 门店默认税别与常用品项

    @Test
    void ac6StoreDefaultTaxTypeFillsACustomLineWithoutOne() {
        invoices.settings = new InvoicePort.StoreSettings("ZERO_RATED", "MANUAL");
        var view = create(CLERK, "POS-P2-DEF", "K-P2-DEF", List.of(custom(1, 100, null, null),
                custom(1, 200, "外銷品", null), custom(1, 300, "一般", "TAXABLE")), List.of(), null);
        assertEquals(List.of("ZERO_RATED", "ZERO_RATED", "TAXABLE"),
                view.lines().stream().map(StoreOrderService.LineView::taxType).toList(),
                "门店默认是店长定的边界：收银员沿用零税率不需另授权");
        assertEquals(List.of(new MissingView(1, List.of("name"))), view.invoiceReadiness().missing());
        assertEquals(List.of("STORE_DEFAULT", "ENTERED", "ENTERED"), jdbc.queryForList("SELECT invoice_data_source "
                + "FROM ord_item WHERE store_order_no=? ORDER BY id", String.class, view.storeOrderNo()));
    }

    @Test
    void ac6SkuWithoutGoodsTaxClassTakesTheStoreDefaultOrStaysPending() {
        // 无门店默认：同 P1，待补
        var pending = create(CLERK, "POS-P2-SKU-ND", "K-P2-SKU-ND", List.of(sku("SKU-X", 1, 600)), List.of(), null);
        assertEquals(List.of(new MissingView(1, List.of("taxType"))), pending.invoiceReadiness().missing());
        // 门店默认 TAXABLE：商品没设课税别（OUT_OF_SCOPE）的 SKU 行取它，来源 STORE_DEFAULT；有课税别的商品不变
        invoices.settings = new InvoicePort.StoreSettings("TAXABLE", "MANUAL");
        var view = create(CLERK, "POS-P2-SKU-D", "K-P2-SKU-D", List.of(sku("SKU-X", 1, 600), sku("SKU-A", 1, 2500)),
                List.of(), null);
        assertEquals(List.of("TAXABLE", "TAXABLE"), view.lines().stream().map(StoreOrderService.LineView::taxType).toList());
        assertTrue(view.invoiceReadiness().missing().isEmpty());
        assertEquals(List.of("STORE_DEFAULT|STANDARD", "GOODS|STANDARD"), jdbc.queryForList("SELECT CONCAT_WS('|',"
                + "invoice_data_source,tax_class) FROM ord_item WHERE store_order_no=? ORDER BY id", String.class,
                view.storeOrderNo()));
        // 门店默认零税率：收银员（无 tax-override）照样能建
        invoices.settings = new InvoicePort.StoreSettings("ZERO_RATED", "MANUAL");
        assertEquals("ZERO_RATED", create(CLERK, "POS-P2-SKU-Z", "K-P2-SKU-Z", List.of(sku("SKU-X", 1, 600)), List.of(),
                null).lines().getFirst().taxType());
    }

    @Test
    void ac11StoreItemSuppliesNameAndTaxTypeEvenZeroRatedWithoutOverride() {
        invoices.items.put("IVS-1", new InvoicePort.StoreItem("IVS-1", "外銷清潔劑", "ZERO_RATED", true));
        invoices.items.put("IVS-2", new InvoicePort.StoreItem("IVS-2", "書籍", "EXEMPT", true));
        invoices.items.put("IVS-OFF", new InvoicePort.StoreItem("IVS-OFF", "停用", "TAXABLE", false));
        var view = create(CLERK, "POS-P2-ITEM", "K-P2-ITEM",
                List.of(new LineCmd("CUSTOM", null, 2, 150, null, null, "IVS-1"), custom(1, 80, null, null)),
                List.of(), null);
        var line = view.lines().getFirst();
        assertEquals(List.of("外銷清潔劑", "ZERO_RATED", true), List.of(line.name(), line.taxType(), line.frozen()));
        assertEquals("STORE_ITEM", jdbc.queryForObject("SELECT invoice_data_source FROM ord_item WHERE store_order_no=? "
                + "ORDER BY id LIMIT 1", String.class, view.storeOrderNo()));
        assertCode(ErrorCode.STORE_ORDER_STORE_ITEM_UNAVAILABLE, () -> create(CLERK, "POS-P2-ITEM-OFF", "K-P2-ITEM-OFF",
                List.of(new LineCmd("CUSTOM", null, 1, 1, null, null, "IVS-OFF")), List.of(), null));
        // 补资料也能选品项：免税同样不需另授权
        var filled = orders.fillInvoiceData(CLERK, view.storeOrderNo(), new FillCmd("F-P2-ITEM",
                List.of(new FillLineCmd(2, null, null, "IVS-2")), null, "選品項"));
        assertEquals(List.of("書籍", "EXEMPT"), List.of(filled.lines().get(1).name(), filled.lines().get(1).taxType()));
        assertTrue(filled.invoiceReadiness().missing().isEmpty());
    }

    // ------------------------------------------------------------------ P2 · AC8 付清自动开票

    @Test
    void ac8OnPaidIssuesWithTheRememberedBuyerAndManualDoesNot() {
        // 本单 ON_PAID（门店默认 MANUAL）：付清 → ORDER_PAID → 自动开，买受人用建单时预存的载具
        var onPaid = create(CLERK, "POS-P2-AUTO", "K-P2-AUTO", List.of(custom(1, 1000, "清潔用品", "TAXABLE")),
                List.of(), CARRIER, "ON_PAID");
        assertEquals("ON_PAID", onPaid.invoiceTiming());
        pay(onPaid, 1000);
        autoIssue.consume(orderPaid(onPaid));
        assertEquals(CARRIER.carrierId(), invoices.issuedBuyers.get(onPaid.storeOrderNo()).carrierId());
        assertEquals("ISSUED", orders.get(CLERK, onPaid.storeOrderNo()).invoiceReadiness().state());
        // 门店 MANUAL、本单没指定：不开
        var manual = create(CLERK, "POS-P2-MANUAL", "K-P2-MANUAL", List.of(custom(1, 1000, "清潔用品", "TAXABLE")),
                List.of(), null);
        pay(manual, 1000);
        autoIssue.consume(orderPaid(manual));
        assertEquals("READY", orders.get(CLERK, manual.storeOrderNo()).invoiceReadiness().state());
        // 门店 ON_PAID：本单 MANUAL 覆盖它不开；本单没指定跟门店开（一般消费者）
        invoices.settings = new InvoicePort.StoreSettings(null, "ON_PAID");
        var override = create(CLERK, "POS-P2-OVR", "K-P2-OVR", List.of(custom(1, 1000, "x", "TAXABLE")), List.of(),
                null, "MANUAL");
        pay(override, 1000);
        autoIssue.consume(orderPaid(override));
        assertFalse(invoices.active.containsKey(override.storeOrderNo()));
        var follow = create(CLERK, "POS-P2-FOLLOW", "K-P2-FOLLOW", List.of(custom(1, 1000, "x", "TAXABLE")), List.of(),
                null);
        pay(follow, 1000);
        autoIssue.consume(orderPaid(follow));
        assertEquals(InvoicePort.Buyer.consumer(), invoices.issuedBuyers.get(follow.storeOrderNo()));
        // ON_PAID 但资料不齐：26002 跳过（留给补资料后手动开），不交回 outbox 重试
        var pending = create(CLERK, "POS-P2-PEND", "K-P2-PEND", List.of(custom(1, 1000, null, "TAXABLE")), List.of(),
                null);
        pay(pending, 1000);
        autoIssue.consume(orderPaid(pending));
        assertEquals("NEEDS_INFO", orders.get(CLERK, pending.storeOrderNo()).invoiceReadiness().state());
    }

    // ------------------------------------------------------------------ 订单改造 V2：餐饮后付结帐建门店订单

    @Test
    void v2FoodCheckoutOrderKeepsIndustryAmountsSkipsStockAndCompletesWhenPaid() {
        var cmd = new CreateCmd("K-V2-FOOD", "FSET-V2-1", null, "TWD",
                List.of(new LineCmd("SKU", "SKU-A", 2, 900, null, null, null, "B1", 1800L),
                        new LineCmd("SKU", "SKU-GONE", 1, 500, "牛肉麵", null, null, "B2", 500L),
                        new LineCmd("CUSTOM", null, 1, 200, "其他费用", null, null, "B2", 200L)),
                List.of(new AdjustmentCmd("DISCOUNT", "整单优惠", -300)), null, null, null, null, null,
                new Source("FOOD", "DINE_IN", null), null);
        // 店员没有改价权限也照收：行业单的成交价是行业报价（退菜、优惠后），不按商品现价比
        var view = orders.create(CLERK, cmd);
        assertEquals(List.of("AWAITING_PAYMENT", 2200L), List.of(view.status(), view.totalMinor()));
        var row = jdbc.queryForMap("SELECT caller,fulfillment,admission_kind,order_channel FROM ord_store_order"
                + " WHERE store_order_no=?", view.storeOrderNo());
        assertEquals(List.of("FOOD", "DINE_IN", "STORE_SALE", "STORE"), List.of(row.get("caller"),
                row.get("fulfillment"), row.get("admission_kind"), row.get("order_channel")));
        assertEquals(List.of("B1|SKU-A|Test Tissue|1800", "B2|SKU-GONE|牛肉麵|500", "B2||其他费用|200"),
                jdbc.queryForList("SELECT CONCAT_WS('|',source_batch_no,sku_no,title,amount) FROM ord_item"
                        + " WHERE store_order_no=? ORDER BY id", String.class, view.storeOrderNo()));
        assertTrue(stock.callsOf(view.storeOrderNo()).isEmpty(), "菜的库存归餐饮，核心不锁");
        // 同一结帐单号重放回原单
        assertEquals(view.storeOrderNo(), orders.create(CLERK, cmd).storeOrderNo());

        pay(view, 2200);
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()), "堂食付清即完成");
        String paid = jdbc.queryForObject("SELECT payload FROM sys_outbox WHERE aggregate_id=? AND event_type="
                + "'STORE_ORDER_PAID'", String.class, view.storeOrderNo());
        assertTrue(paid.contains("\"caller\":\"FOOD\""), paid);
    }

    @Test
    void v2IndustryFieldsAreRejectedOutsideAnIndustryCaller() {
        assertCode(ErrorCode.BAD_REQUEST, () -> orders.create(CLERK, new CreateCmd("K-V2-R1", "POS-V2-R1", "POS",
                "TWD", List.of(new LineCmd("CUSTOM", null, 1, 100, "x", "TAXABLE", null, "B1", 100L)), List.of(),
                null, null)));
        assertCode(ErrorCode.BAD_REQUEST, () -> orders.create(CLERK, new CreateCmd("K-V2-R2", "FSET-V2-R2", null,
                "TWD", List.of(custom(1, 100, "x", "TAXABLE")), List.of(), null, null, null, null, null,
                new Source("FOOD", "MERCHANT_DELIVERY", null), null)));
        assertCode(ErrorCode.BAD_REQUEST, () -> orders.create(CLERK, new CreateCmd("K-V2-R3", "FSET-V2-R3", null,
                "TWD", List.of(custom(1, 100, "x", "TAXABLE")), List.of(), null, null, null, null, null,
                new Source("BEAUTY", "DINE_IN", null), null)));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no LIKE '%V2-R%'"));
    }

    // ------------------------------------------------------------------ 订单领域第 6 期 H1：离线单补传

    private static StoreOrderService.OfflineImportCmd offline(String no, Instant at, long total,
            StoreOrderService.OfflineLine... lines) {
        return new StoreOrderService.OfflineImportCmd("K-" + no, no, "L-" + no, "DEV-1", "STAFF-9", at, "TWD", total, null,
                false, null, List.of(lines));
    }

    private static StoreOrderService.OfflineLine offlineLine(String sku, String name, int qty, long price, long off) {
        return new StoreOrderService.OfflineLine(sku, name, qty, price, off, false, null);
    }

    private static void refused(String reason, org.junit.jupiter.api.function.Executable call) {
        assertEquals(reason, assertThrows(BizDetailedException.class, call).details().get("reason"));
    }

    @Test
    void h1OfflineOrderImportsAtItsOwnPriceAndSettlesWithTheOriginalTime() {
        var at = Instant.now().minus(java.time.Duration.ofDays(3)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        // 离线时卖 2000（现价 2500）、一个已不存在的货号、整单折 100；店员没有改价权限也收
        var cmd = offline("OFF-H1", at, 4400, offlineLine("SKU-A", "紙巾", 2, 2000, 100),
                offlineLine("SKU-GONE", "舊商品", 1, 500, 0));
        var first = orders.importOffline(CLERK, cmd);
        assertFalse(first.duplicate());
        var again = orders.importOffline(CLERK, cmd);
        assertEquals(List.of(first.subOrderNo(), true), List.of(again.subOrderNo(), again.duplicate()));

        var row = jdbc.queryForMap("SELECT pay_scene,operator_no,invoice_timing,status,remark,checkout_at,order_kind"
                + " FROM ord_store_order WHERE store_order_no=?", first.subOrderNo());
        assertEquals(List.of("POS_OFFLINE", "STAFF-9", "MANUAL", "WAIT_PAY", "離線單 L-OFF-H1（機台 DEV-1）", "NORMAL"),
                List.of(row.get("pay_scene"), row.get("operator_no"), row.get("invoice_timing"), row.get("status"),
                        row.get("remark"), row.get("order_kind")));
        assertEquals(java.time.LocalDateTime.ofInstant(at, ZoneId.systemDefault()), row.get("checkout_at"));
        assertEquals(List.of("SKU|SKU-A|4000", "CUSTOM||500"), jdbc.queryForList("SELECT CONCAT_WS('|',line_kind,sku_no,amount)"
                + " FROM ord_item WHERE store_order_no=? ORDER BY id", String.class, first.subOrderNo()));
        assertTrue(stock.callsOf(first.subOrderNo()).isEmpty(), "不锁库存");

        cash.record(cashScope(), new OfflineRecordService.RecordCmd("PAY-OFF-H1", 4400, "TWD", "CASH", first.subOrderNo(),
                null, "離線 L-OFF-H1", at));
        assertEquals("PAID", orders.get(CLERK, first.subOrderNo()).status());
        assertEquals(at.toEpochMilli(), jdbc.queryForObject("SELECT paid_at FROM ord_store_order WHERE store_order_no=?",
                Long.class, first.subOrderNo()), "付清时间是当时收钱的时间");
        String paid = jdbc.queryForObject("SELECT payload FROM sys_outbox WHERE aggregate_id=? AND event_type='SUB_ORDER_PAID'",
                String.class, first.subOrderNo());
        assertTrue(paid.contains("\"offline\":true"), "报表照样重算，通知方据此不提醒来新单：" + paid);
    }

    /** 断网收了整桌的钱：补传认得那桌的结帐单，收款记在它上面，付清事件带 FOOD —— 餐饮据此关桌 */
    @Test
    void h1OfflineTablePaymentLandsOnTheTablesOwnBill() {
        var bill = orders.create(CLERK, new CreateCmd("K-H1-TABLE", "FSET-H1-TABLE", null, "TWD",
                List.of(new LineCmd("SKU", "SKU-A", 2, 900, null, null, null, "B1", 1800L)), List.of(), null, null, null,
                null, null, new Source("FOOD", "DINE_IN", null), null));
        tableBills.byTable.put("A1", bill.storeOrderNo());
        var at = Instant.now().minus(java.time.Duration.ofHours(5)).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var first = orders.importOffline(CLERK, offlineTable("OFF-H1-T", "A1", at, 1800));
        assertEquals(List.of(bill.storeOrderNo(), false), List.of(first.subOrderNo(), first.duplicate()));
        var again = orders.importOffline(CLERK, offlineTable("OFF-H1-T", "A1", at, 1800));
        assertEquals(List.of(bill.storeOrderNo(), true), List.of(again.subOrderNo(), again.duplicate()));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='OFF-H1-T'"), "不另建单");
        var asked = tableBills.asked.getFirst();
        assertEquals(List.of("E1", "S1", "A1", "OFF-H1-T", at, "TWD", 1800L), List.of(asked.entityNo(), asked.storeNo(),
                asked.tableCode(), asked.clientOrderNo(), asked.orderedAt(), asked.currency(), asked.totalMinor()));

        cash.record(cashScope(), new OfflineRecordService.RecordCmd("PAY-OFF-H1-T", 1800, "TWD", "CASH", first.subOrderNo(),
                null, "離線 L-OFF-H1-T", at));
        var row = jdbc.queryForMap("SELECT status,paid_at,operator_no,invoice_timing,remark,checkout_at FROM ord_store_order"
                + " WHERE store_order_no=?", bill.storeOrderNo());
        assertEquals(List.of("COMPLETED", at.toEpochMilli(), "STAFF-9", "MANUAL", "離線單 L-OFF-H1-T（機台 DEV-1）",
                java.time.LocalDateTime.ofInstant(at, ZoneId.systemDefault())), List.of(row.get("status"), row.get("paid_at"),
                row.get("operator_no"), row.get("invoice_timing"), row.get("remark"), row.get("checkout_at")));
        String paid = jdbc.queryForObject("SELECT payload FROM sys_outbox WHERE aggregate_id=? AND event_type="
                + "'STORE_ORDER_PAID'", String.class, bill.storeOrderNo());
        assertTrue(paid.contains("\"caller\":\"FOOD\""), paid);
        // 付清、关桌后才重送（收银机没收到回应）：餐饮已经认不出那桌，还是回这张单
        tableBills.byTable.clear();
        assertEquals(List.of(bill.storeOrderNo(), true), java.util.Optional.of(orders.importOffline(CLERK,
                offlineTable("OFF-H1-T", "A1", at, 1800))).map(r -> List.<Object>of(r.subOrderNo(), r.duplicate())).get());
    }

    /** 会员没有顾客账号（这里的替身没给他账号）：订单上没有买家，会员号随报价事实带进付清、退款事件 */
    @Test
    void memberWithoutAccountTravelsWithTheEvents() {
        var sold = createKind("POS-LEAD-T", null, null, "M-LEAD", List.of(sku("SKU-A", 1, 2500)));
        var receipt = cash.record(cashScope(), new OfflineRecordService.RecordCmd("PAY-LEAD-T", 2500, "TWD", "CASH",
                sold.storeOrderNo(), null, null, null));
        cash.refundCash(cashScope(), receipt.recordNo(), new OfflineRecordService.RefundCmd(2500, "整單退",
                receipt.version()));
        for (String type : List.of("STORE_ORDER_PAID", "STORE_ORDER_REFUNDED")) {
            var event = storeEvent(sold, type);
            assertTrue(event.path("userNo").isNull(), type);
            assertEquals("M-LEAD", event.path("memberNo").asString(), type);
        }

        var plain = createKind("POS-LEAD-P", null, null, "M-LEAD", List.of(sku("SKU-A", 1, 2500)));
        pay(plain, 2500);
        assertEquals("M-LEAD", storeEvent(plain, "STORE_ORDER_PAID").path("memberNo").asString(), "没走报价的单也记");
        var walkIn = createKind("POS-LEAD-W", null, null, null, List.of(sku("SKU-A", 1, 2500)));
        pay(walkIn, 2500);
        assertTrue(storeEvent(walkIn, "STORE_ORDER_PAID").path("memberNo").isNull(), "散客");
    }

    /** 对不上那桌的帐（换了客人、金额不同）：钱已经收了，照旧单独记一张 */
    @Test
    void h1OfflineTableWithoutAMatchingBillIsStillRecorded() {
        var result = orders.importOffline(CLERK, offlineTable("OFF-H1-T2", "A2", Instant.now(), 1800));
        assertFalse(result.duplicate());
        assertEquals("RETAIL", jdbc.queryForObject("SELECT caller FROM ord_store_order WHERE client_order_no='OFF-H1-T2'", String.class));
        // 另记过一张的，之后那桌结了帐再重送也回原来那张，不换到结帐单上
        tableBills.byTable.put("A2", "OS-LATER");
        assertEquals(List.of(result.subOrderNo(), true), java.util.Optional.of(orders.importOffline(CLERK,
                offlineTable("OFF-H1-T2", "A2", Instant.now(), 1800))).map(r -> List.<Object>of(r.subOrderNo(), r.duplicate())).get());
    }

    /** 会员查不到、或没有顾客账号：单照收、不挂会员，会员号接在原来的备注后面；重送不会再接一遍 */
    @Test
    void offlineTableForAMemberWithoutAnAccountKeepsTheRemarkItHad() {
        when(members.userOf("MAIN", "E1", "S1", "M-GONE")).thenThrow(BizException.of(ErrorCode.NOT_FOUND))
                .thenThrow(BizException.of(ErrorCode.NOT_FOUND)).thenReturn(null);   // 前一张查不到，后面的没有账号
        var note = "離線單 L-%s（機台 DEV-1）；會員 M-GONE 未掛上";
        var had = Map.of("OFF-MB-1", "不要蔥", "OFF-MB-2", "長".repeat(255), "OFF-MB-3", "");
        for (var one : had.entrySet()) {
            String no = one.getKey(), table = "T-" + no, mine = note.formatted(no);
            var bill = tableBill(no, one.getValue());
            tableBills.byTable.put(table, bill);
            var cmd = offlineTable(no, table, Instant.now(), 1800, "M-GONE");
            for (boolean again : List.of(false, true)) {
                var got = orders.importOffline(CLERK, cmd);
                assertEquals(new StoreOrderService.OfflineImportResult(bill, bill, null, again), got);
            }
            var row = jdbc.queryForMap("SELECT user_no,pay_scene,remark FROM ord_store_order WHERE store_order_no=?", bill);
            assertNull(row.get("user_no"));
            assertEquals("POS_OFFLINE", row.get("pay_scene"));
            assertEquals(switch (no) {
                case "OFF-MB-1" -> "不要蔥；" + mine;
                case "OFF-MB-2" -> "長".repeat(255 - 1 - mine.length()) + "；" + mine;
                default -> mine;
            }, row.get("remark"));
            assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='" + no + "'"), "不另建单");
        }
    }

    /** 查会员暂时失败，不能当成「挂不上」：单不建、桌不动，稍后重送照样挂上 */
    @Test
    void offlineOrderWaitsWhenTheMemberCannotBeAskedRightNow() {
        when(members.userOf("MAIN", "E1", "S1", "M-BUSY"))
                .thenThrow(BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE)).thenReturn("U-BUSY")
                .thenThrow(BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE)).thenReturn("U-BUSY");
        var bill = tableBill("OFF-MB-5", null);
        tableBills.byTable.put("T-MB-5", bill);
        int asked = tableBills.asked.size();
        var table = offlineTable("OFF-MB-5", "T-MB-5", Instant.now(), 1800, "M-BUSY");
        var busy = assertThrows(BizException.class, () -> orders.importOffline(CLERK, table));
        assertEquals(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE, busy.errorCode());
        assertEquals(asked, tableBills.asked.size(), "桌没动");
        assertEquals("M-BUSY", orders.importOffline(CLERK, table).memberNo());
        assertEquals("U-BUSY", jdbc.queryForObject("SELECT user_no FROM ord_store_order WHERE store_order_no=?",
                String.class, bill));

        var sale = offlineTable("OFF-MB-6", null, Instant.now(), 1800, "M-BUSY");
        assertThrows(BizException.class, () -> orders.importOffline(CLERK, sale));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='OFF-MB-6'"), "单没建");
        assertEquals("M-BUSY", orders.importOffline(CLERK, sale).memberNo());
        assertEquals("U-BUSY", jdbc.queryForObject("SELECT user_no FROM ord_store_order"
                + " WHERE client_order_no='OFF-MB-6'", String.class));
    }

    /** 查会员时系统出错：餐饮那边还没动，那桌不会停在结帐中；重送再来一次 */
    @Test
    void offlineTableAsksForTheMemberBeforeTheTableIsCheckedOut() {
        var bill = tableBill("OFF-MB-4", null);
        tableBills.byTable.put("T-MB-4", bill);
        int asked = tableBills.asked.size();
        var cmd = offlineTable("OFF-MB-4", "T-MB-4", Instant.now(), 1800, "M-DOWN");
        when(members.userOf("MAIN", "E1", "S1", "M-DOWN")).thenThrow(new IllegalStateException("member down"))
                .thenReturn("U-DOWN");
        assertThrows(IllegalStateException.class, () -> orders.importOffline(CLERK, cmd));
        assertEquals(asked, tableBills.asked.size());

        assertEquals("M-DOWN", orders.importOffline(CLERK, cmd).memberNo());
        assertEquals("U-DOWN", jdbc.queryForObject("SELECT user_no FROM ord_store_order WHERE store_order_no=?",
                String.class, bill));
    }

    /** 餐饮结帐建的门店订单 */
    private String tableBill(String no, String remark) {
        return orders.create(CLERK, new CreateCmd("K-BILL-" + no, "FSET-" + no, null, "TWD",
                List.of(new LineCmd("SKU", "SKU-A", 2, 900, null, null, null, "B1", 1800L)), List.of(), null, null, null,
                null, null, new Source("FOOD", "DINE_IN", null), remark)).storeOrderNo();
    }

    private static StoreOrderService.OfflineImportCmd offlineTable(String no, String table, Instant at, long total) {
        return offlineTable(no, table, at, total, null);
    }

    private static StoreOrderService.OfflineImportCmd offlineTable(String no, String table, Instant at, long total,
            String member) {
        return new StoreOrderService.OfflineImportCmd("K-" + no, no, "L-" + no, "DEV-1", "STAFF-9", at, "TWD", total, member,
                false, table, List.of(offlineLine(null, "牛肉麵", 2, total / 2, 0)));
    }

    @Test
    void h1OfflineOrderIsRefusedWhenTimeTotalOrLinesAreWrong() {
        var now = Instant.now();
        var line = offlineLine(null, "手輸", 1, 100, 0);
        refused("OFFLINE_ORDER_TIME_INVALID", () -> orders.importOffline(CLERK,
                offline("OFF-H1-OLD", now.minus(java.time.Duration.ofDays(31)), 100, line)));
        refused("OFFLINE_ORDER_TIME_INVALID", () -> orders.importOffline(CLERK,
                offline("OFF-H1-FAST", now.plus(java.time.Duration.ofMinutes(6)), 100, line)));
        refused("OFFLINE_ORDER_TOTAL_MISMATCH", () -> orders.importOffline(CLERK, offline("OFF-H1-SUM", now, 99, line)));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no LIKE 'OFF-H1-%'"));
    }

    @Test
    void h1OfflineOrderRefundsThroughTheUnifiedRefund() {
        var order = orders.importOffline(CLERK, offline("OFF-H1R", Instant.now(), 1000, offlineLine(null, "手輸", 2, 500, 0)));
        cash.record(cashScope(), new OfflineRecordService.RecordCmd("PAY-OFF-H1R", 1000, "TWD", "CASH",
                order.subOrderNo(), null, null, null));
        var scope = new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true);
        refunds.refund(scope, new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(order.subOrderNo(), 500L,
                "退一件", "OFFREF-0001"));
        refunds.refund(scope, new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(order.subOrderNo(), 500L,
                "退一件", "OFFREF-0001"));
        assertEquals(500L, jdbc.queryForObject("SELECT refunded_minor FROM ord_store_order WHERE store_order_no=?",
                Long.class, order.subOrderNo()), "部分退，重送不多退");
        // 外部刷卡等非现金的线下收款，要单独的权限码 mch:pay:external:refund 才退得了
        var external = orders.importOffline(CLERK, offline("OFF-H1X", Instant.now(), 1000, offlineLine(null, "手輸", 2, 500, 0)));
        cash.record(cashScope(), new OfflineRecordService.RecordCmd("PAY-OFF-H1X", 1000, "TWD", "EXTERNAL_POS",
                external.subOrderNo(), null, null, null));
        var cmd = new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(external.subOrderNo(), 500L, "退一件",
                "OFFREF-0002");
        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> refunds.refund(scope, cmd));
        var allowed = new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true, false, true);
        assertEquals("EXTERNAL", refunds.refund(allowed, cmd).legs().getFirst().kind());
        assertEquals(500L, jdbc.queryForObject("SELECT refunded_minor FROM ord_store_order WHERE store_order_no=?",
                Long.class, external.subOrderNo()));
    }

    /** G31 第 3 步：列表条件落在 ord_payment 原列与原值上；表里与对外两套取值都要对得上 */
    @Test
    void offlineReceiptFiltersMatchShownValuesOnRealColumns() {
        String tag = "G31-" + UUID.randomUUID().toString().substring(0, 8);
        var transfer = g31Record(tag, 200, "BANK_TRANSFER");
        var external = g31Record(tag, 300, "EXTERNAL_POS");
        var other = g31Record(tag, 400, "OTHER");
        var sale = orders.importOffline(CLERK, offline(tag, Instant.now(), 100, offlineLine(null, "手輸", 1, 100, 0)));
        var cashed = cash.record(cashScope(), new OfflineRecordService.RecordCmd(tag + "-CASH", 100, "TWD", "CASH",
                sale.subOrderNo(), null, tag, null));
        cash.refundCash(cashScope(), cashed.recordNo(), new OfflineRecordService.RefundCmd(100, "不要了", 1));
        cash.voidRecord(cashScope(), external.recordNo(), new OfflineRecordService.VoidCmd("记错了", 1));
        cash.correct(cashScope(), other.recordNo(), new OfflineRecordService.CorrectCmd(400, "TWD", "BANK_TRANSFER",
                null, "改方式", 1));

        assertEquals(List.of("CARD/CANCELLED", "CASH/REVERSED", "TRANSFER/CONFIRMED", "TRANSFER/CONFIRMED"),
                jdbc.queryForList("SELECT CONCAT(method,'/',status) FROM ord_payment WHERE note=? ORDER BY 1",
                        String.class, tag), "表里存自己的取值");
        assertEquals(java.util.Set.of(transfer.recordNo(), other.recordNo()), g31Found(tag, List.of("BANK_TRANSFER"), null));
        assertEquals(java.util.Set.of(external.recordNo(), cashed.recordNo()),
                g31Found(tag, List.of("CASH", "EXTERNAL_POS"), null));
        assertEquals(java.util.Set.of(external.recordNo()), g31Found(tag, null, List.of("VOIDED")));
        assertEquals(java.util.Set.of(cashed.recordNo()), g31Found(tag, List.of("CASH"), List.of("REFUNDED")));
        assertEquals(java.util.Set.of(), g31Found(tag, List.of("OTHER"), null));
        var byOrder = cash.list(cashScope(), new OfflineRecordService.ListQuery(null, null, null, null, null,
                sale.subOrderNo(), null, 50)).items();
        assertEquals(List.of("CASH/REFUNDED"), byOrder.stream().map(r -> r.method() + "/" + r.status()).toList());
        var corrected = cash.list(cashScope(), new OfflineRecordService.ListQuery(null, null, List.of("BANK_TRANSFER"),
                List.of("RECORDED"), tag, null, null, 50)).items().stream()
                .filter(r -> other.recordNo().equals(r.recordNo())).findFirst().orElseThrow();
        assertEquals(List.of("OTHER", "BANK_TRANSFER"), List.of(corrected.history().getLast().fromMethod(),
                corrected.history().getLast().toMethod()), "留痕记对外的取值，旧记录照样读得出");
    }

    private OfflineRecordService.OfflineRecordView g31Record(String tag, long amount, String method) {
        return cash.record(cashScope(), new OfflineRecordService.RecordCmd(tag + "-" + method, amount, "TWD", method, null,
                null, tag, null));
    }

    private java.util.Set<String> g31Found(String tag, List<String> methods, List<String> statuses) {
        return cash.list(cashScope(), new OfflineRecordService.ListQuery(null, null, methods, statuses, tag, null, null, 50))
                .items().stream().map(OfflineRecordService.OfflineRecordView::recordNo)
                .collect(java.util.stream.Collectors.toSet());
    }

    // ------------------------------------------------------------------ 订单领域第 2 期：订单类型（TDD-统一订单-订单类型与快捷支付）

    private StoreSaleView createKind(String no, String kind, String remark, String memberNo, List<LineCmd> lines) {
        return orders.create(CLERK, new CreateCmd("K-" + no, no, "POS", "TWD", lines, List.of(), null, null, null,
                memberNo, null, new Source(null, null, kind), remark));
    }

    @Test
    void od1CreateWritesKindRemarkOperatorAndMember() {
        when(members.userOf("MAIN", "E1", "S1", "M-OD1")).thenReturn("USER-OD1");
        var quick = createKind("POS-OD1-Q", "QUICK_PAY", "二號桌", "M-OD1", List.of(custom(1, 500, null, null)));
        var normal = createKind("POS-OD1-N", null, null, null, List.of(sku("SKU-A", 1, 2500)));
        assertEquals(List.of("QUICK_PAY", "二號桌", "NORMAL"),
                List.of(quick.orderKind(), quick.remark(), normal.orderKind()));
        var row = jdbc.queryForMap("SELECT order_kind,remark,operator_no,user_no FROM ord_store_order WHERE store_order_no=?",
                quick.storeOrderNo());
        assertEquals(Map.of("order_kind", "QUICK_PAY", "remark", "二號桌", "operator_no", "U1", "user_no", "USER-OD1"), row,
                "没选活动也记会员");

        // 会员模块按这条事件记单数和消费：顾客号、币种、付款时间都要带
        pay(quick, 500);
        var paid = storeEvent(quick, "STORE_ORDER_PAID");
        assertEquals(List.of("USER-OD1", "TWD"), List.of(paid.path("userNo").asString(), paid.path("currency").asString()));
        assertEquals(jdbc.queryForObject("SELECT paid_at FROM ord_store_order WHERE store_order_no=?", Long.class,
                quick.storeOrderNo()), paid.path("paidAt").asLong());
        assertTrue(json(orderPaid(quick)).path("userNo").isNull(), "柜台单不给买家发「凭取货码自提」");
        pay(normal, 2500);
        assertTrue(storeEvent(normal, "STORE_ORDER_PAID").path("userNo").isNull(), "散客");
    }

    /** 把这张单的门店退款事件逐条交给退券、退名额的消费者：线上由发件箱投递，这里没起发件箱 */
    private void deliverRefunds(StoreSaleView view) {
        var consumer = new StoreOrderBenefitReturnConsumer(subOrders, benefits, (key, def) -> def, objectMapper);
        jdbc.queryForList("SELECT event_no, payload FROM sys_outbox WHERE event_type='STORE_ORDER_REFUNDED' AND aggregate_id=?"
                + " ORDER BY id", view.storeOrderNo()).forEach(row -> consumer.consumePayload(String.valueOf(row.get("event_no")),
                view.storeOrderNo(), String.valueOf(row.get("payload"))));
    }

    private static tools.jackson.databind.JsonNode json(SysOutbox event) {
        return new tools.jackson.databind.ObjectMapper().readTree(event.getPayload());
    }

    private tools.jackson.databind.JsonNode storeEvent(StoreSaleView view, String type) {
        return json(outbox.selectList(null).stream().filter(e -> type.equals(e.getEventType())
                && view.storeOrderNo().equals(e.getAggregateId())).findFirst().orElseThrow());
    }

    @Test
    void od1QuickPayTakesOnlyTypedAmounts() {
        assertCode(ErrorCode.BAD_REQUEST, () -> createKind("POS-OD1-R1", "QUICK_PAY", null, null,
                List.of(sku("SKU-A", 1, 2500))));
        assertCode(ErrorCode.BAD_REQUEST, () -> createKind("POS-OD1-R2", "DINE_BATCH", null, null,
                List.of(custom(1, 100, null, null))));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no LIKE 'POS-OD1-R%'"));
    }

    private List<String> listed(List<String> kinds, List<String> entries, String q) {
        return queries.page("E1", List.of("S1"), new ai.neargo.shop.trade.service.OrderPageQueryService.Query(
                        List.of("STORE"), null, null, null, null, null, null, 50, kinds, entries, q)).items().stream()
                .map(ai.neargo.shop.trade.service.OrderPageQueryService.Row::storeOrderNo).toList();
    }

    /** 运营端门店订单（G4、G7、G8）：跨商家查、按类型和支付单号查、按 id 翻页；详情带收款尝试、流水、退款和状态流水 */
    @Test
    void g4OpsSeesEveryStoreOrderWithItsWholeHistory() {
        var quick = createKind("POS-G4-Q", "QUICK_PAY", null, null, List.of(custom(1, 1000, null, null)));
        var normal = sale("POS-G4-N");
        assertEquals(List.of(normal.storeOrderNo()), opsListed(null, null, null, null, 1));
        assertEquals(List.of(quick.storeOrderNo()), opsListed(null, List.of("QUICK_PAY"), null, null, 1));
        var first = queries.opsPage(null, null, opsQuery(null, null, null, 1));
        assertEquals(quick.storeOrderNo(), queries.opsPage(null, null, opsQuery(null, null, first.nextCursor(), 1)).items()
                .getFirst().order().storeOrderNo());
        assertEquals(List.of(), opsListed("E-NONE", null, null, null, 5));

        collectionAttempts.begin("E1", "S1", quick.storeOrderNo(), "LINK", "SOC-G4", 1000, "TWD",
                Instant.now().plusSeconds(600), "U1");
        collectionAttempts.created("SOC-G4", "PYO-G4", Instant.now().plusSeconds(600));
        assertEquals(List.of(quick.storeOrderNo()), opsListed(null, null, null, "PYO-G4", 5), "还没付成也查得到");
        assertTrue(settlements.attachCollection(collection("PYO-G4", "S1", quick.storeOrderNo(), "TWD", 1000)));
        collectionRefunds.status = "SUCCEEDED";
        refund(quick, 400L, "G4-REFUND-001");

        assertEquals(List.of(quick.storeOrderNo()), opsListed(null, null, null, "PYO-G4", 5));
        assertEquals(List.of(), opsListed(null, null, null, "POS-G4-Q", 5), "本地单号要先选门店");
        assertEquals(List.of(quick.storeOrderNo()), opsListed(null, null, "S1", "POS-G4-Q", 5));

        var d = queries.opsDetail(quick.storeOrderNo());
        assertEquals("E1", d.order().merchantNo());
        assertEquals(1, d.items().size());
        assertEquals(List.of("SOC-G4|COLLECT_LINK|PYO-G4"), d.attempts().stream()
                .map(a -> a.attemptNo() + "|" + a.entry() + "|" + a.payOrderNo()).toList());
        assertNotNull(d.attempts().getFirst().createdAt());
        assertEquals(List.of("PAY|1000", "REFUND|-400"), d.payments().stream()
                .map(p -> p.purpose() + "|" + p.amountMinor()).toList());
        assertEquals(List.of("COLLECT|SUCCEEDED|400|PYO-G4"), d.refunds().stream()
                .map(r -> r.kind() + "|" + r.status() + "|" + r.amountMinor() + "|" + r.payOrderNo()).toList());
        assertNotNull(d.refunds().getFirst().settledAt());
        assertTrue(d.timeline().stream().anyMatch(e -> "PAID".equals(e.event())), () -> d.timeline().toString());
        assertCode(ErrorCode.NOT_FOUND, () -> queries.opsDetail("OS-NONE"));
    }

    private static ai.neargo.shop.trade.service.OrderPageQueryService.Query opsQuery(List<String> kinds, String q,
            String cursor, int size) {
        return new ai.neargo.shop.trade.service.OrderPageQueryService.Query(null, null, null, null, null, null, cursor, size,
                kinds, null, q);
    }

    private List<String> opsListed(String merchantNo, List<String> kinds, String storeNo, String q, int size) {
        return queries.opsPage(merchantNo, storeNo, opsQuery(kinds, q, null, size)).items().stream()
                .map(r -> r.order().storeOrderNo()).toList();
    }

    @Test
    void od2QuickPayHasItsOwnListAndOrdersAreFoundByEntryAndNumber() {
        var quick = createKind("POS-OD2-Q", "QUICK_PAY", null, null, List.of(custom(1, 77700, null, null)));
        var normal = createKind("POS-OD2-N", null, null, null, List.of(custom(1, 88800, null, null)));
        assertFalse(listed(null, null, null).contains(quick.storeOrderNo()), "旧端不传类型，看不到快捷支付");
        assertEquals(List.of(quick.storeOrderNo()), listed(List.of("QUICK_PAY"), null, "777"));
        assertEquals(List.of(normal.storeOrderNo()), listed(List.of("NORMAL"), null, "POS-OD2-N"));
        assertEquals(List.of(), listed(List.of("NORMAL"), null, quick.storeOrderNo()));

        collectionAttempts.begin("E1", "S1", quick.storeOrderNo(), "LINK", "SOC-OD2", 77700, "TWD",
                Instant.now().plusSeconds(600), "U1");
        collectionAttempts.created("SOC-OD2", "PYO-OD2", Instant.now().plusSeconds(600));
        pay(normal, 88800);
        assertEquals(List.of(quick.storeOrderNo()), listed(List.of("QUICK_PAY"), List.of("COLLECT_LINK"), "PYO-OD2"));
        assertEquals(List.of(), listed(List.of("QUICK_PAY"), List.of("COLLECT_QR"), "777"));
        assertEquals(List.of(normal.storeOrderNo()), listed(null, List.of("CASH"), normal.storeOrderNo()));
        var row = queries.page("E1", List.of("S1"), new ai.neargo.shop.trade.service.OrderPageQueryService.Query(
                List.of("STORE"), null, null, null, null, null, null, 5, List.of("QUICK_PAY"), null, "PYO-OD2")).items().getFirst();
        assertEquals(List.of("QUICK_PAY", "COLLECT_LINK", "PYO-OD2", "COLLECTING"),
                List.of(row.orderKind(), row.entry(), row.payOrderNo(), row.collectState()));
        assertNull(row.refundState());
        assertCode(ErrorCode.BAD_REQUEST, () -> listed(List.of("X"), null, null));
        assertCode(ErrorCode.BAD_REQUEST, () -> listed(null, List.of("X' OR 1=1"), null));
        assertCode(ErrorCode.BAD_REQUEST, () -> listed(null, null, "%"));
    }

    @Test
    void od2RefundInProgressShowsOnTheRow() {
        var view = createKind("POS-OD2-RF", null, null, null, List.of(custom(1, 1000, null, null)));
        settlements.attachCollection(collection("PYO-OD2-RF", "S1", view.storeOrderNo(), "TWD", 1000));
        refund(view, 1000L, "K-OD2-RF-0001");
        var row = queries.page("E1", List.of("S1"), new ai.neargo.shop.trade.service.OrderPageQueryService.Query(
                List.of("STORE"), null, null, null, null, null, null, 5, null, null, view.storeOrderNo())).items().getFirst();
        assertEquals("PROCESSING", row.refundState());
    }

    /**
     * 前后各放宽一天，不取默认的「今天」：现金的 {@code received_at} 按 UTC 存，汇总的日界按进程时区算，两者只在进程时区是 UTC
     * （生产如此）时一致。测试进程用开发机的时区，按「今天」取每天有几个小时取不到刚记的现金（2026-12-22 晚就这样红过）。
     */
    private Map<String, long[]> money() {
        var out = new java.util.HashMap<String, long[]>();
        for (var m : moneySummary.summary("E1", List.of("S1"), null, null).money()) {
            out.put(m.orderKind() + "|" + m.method(), new long[] {m.collectedMinor(), m.refundedMinor(), m.returnedMinor()});
        }
        return out;
    }

    private static List<Long> delta(Map<String, long[]> before, Map<String, long[]> after, String key) {
        long[] b = before.getOrDefault(key, new long[3]), a = after.getOrDefault(key, new long[3]);
        return List.of(a[0] - b[0], a[1] - b[1], a[2] - b[2]);
    }

    /** N1：卖、收、退三个数各自对得上；快捷支付分开算；餐饮点菜单不算；合计 = 收款记录逐笔相加 */
    @Test
    void od3MoneySummaryMatchesThePaymentRecords() {
        var before = money();
        var soldBefore = moneySummary.summary("E1", List.of("S1"), null, null).totals();
        // 快捷支付现金收 500，整笔退
        var quick = createKind("POS-OD3-Q", "QUICK_PAY", null, null, List.of(custom(1, 500, "x", "TAXABLE")));
        var received = pay(quick, 500);
        cash.refundCash(cashScope(), received.recordNo(), new OfflineRecordService.RefundCmd(500, "退", received.version()));
        // 业务订单刷 1000，又重复到一笔 1000（收到的钱都算收）
        var normal = createKind("POS-OD3-N", null, null, null, List.of(custom(1, 1000, null, null)));
        settlements.attachCollection(collection("PYO-OD3-1", "S1", normal.storeOrderNo(), "TWD", 1000));
        settlements.attachCollection(collection("PYO-OD3-2", "S1", normal.storeOrderNo(), "TWD", 1000));
        // 未付款、已取消、餐饮点菜单都不算卖
        orders.cancel(CLERK, createKind("POS-OD3-C", null, null, null, List.of(custom(1, 900, null, null))).storeOrderNo(), null);
        createKind("POS-OD3-U", null, null, null, List.of(custom(1, 900, null, null)));
        jdbc.update("INSERT INTO ord_store_order(store_order_no,customer_kind,admission_kind,caller,entity_no,store_no,currency,"
                + "status,tenant_no,order_kind,pay_amount,checkout_at,created_at,updated_at) VALUES('OS-OD3-BATCH','WALK_IN','LEGACY_FUNDED',"
                + "'FOOD','E1','S1','TWD','COMPLETED','MAIN','DINE_BATCH',5000,NOW(3),NOW(3),NOW(3))");
        var after = money();
        assertEquals(List.of(500L, 500L, 0L), delta(before, after, "QUICK_PAY|CASH"));
        assertEquals(List.of(2000L, 0L, 0L), delta(before, after, "NORMAL|OTHER"));
        var total = moneySummary.summary("E1", List.of("S1"), null, null).totals().stream()
                .filter(t -> "TWD".equals(t.currency())).findFirst().orElseThrow();
        long soldWas = soldBefore.stream().filter(t -> "TWD".equals(t.currency())).mapToLong(t -> t.soldMinor()).sum();
        assertEquals(1500, total.soldMinor() - soldWas, "快捷支付 500（之后退了也算卖过）+ 业务订单 1000");
        assertEquals(jdbc.queryForObject("SELECT SUM(amount_minor) FROM ord_payment WHERE entity_no='E1' AND store_no='S1'"
                + " AND currency='TWD' AND deleted=0 AND status IN ('CONFIRMED','REVERSED') AND purpose IN ('PAY','REFUND')", Long.class),
                moneySummary.summary("E1", List.of("S1"), LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1)).totals().stream()
                        .filter(t -> "TWD".equals(t.currency())).mapToLong(t -> t.netMinor()).sum());
        assertEquals(List.of(), moneySummary.summary("E1", List.of(), null, null).totals());
    }

    // ------------------------------------------------------------------ 门店收款合计（TDD-门店收款合计只读查询）

    /** 这几条自己的一天，别的用例的收款不在里面 */
    private static final Instant MONEY_DAY = Instant.parse("2001-02-03T20:00:00Z");
    private static final Instant MONEY_NEXT_DAY = MONEY_DAY.plus(Duration.ofDays(1));

    private StoreMoneyPort.Money storeMoney(Instant from, String currency, String... excluded) {
        MerchantScopeFactsPort stores = mock(MerchantScopeFactsPort.class);
        when(stores.storesOwned("MAIN", "E1", Set.of("S1"))).thenReturn(true);
        return new StoreMoneyPortImpl(moneyMapper, stores).summary(new StoreMoneyPort.Query("E1", "S1", currency, from,
                from.plus(Duration.ofDays(1)), Set.of(excluded)));
    }

    private static StoreMoneyPort.Money storeMoneyOf(long orders, long collected, long refunded) {
        return new StoreMoneyPort.Money(orders, collected, refunded);
    }

    /** 把这张单的收款（或退款）挪到指定时刻 */
    private void movePayments(StoreSaleView view, boolean refunds, Instant at) {
        jdbc.update("UPDATE ord_payment SET received_at=? WHERE store_order_no=? AND amount_minor " + (refunds ? "<" : ">")
                + " 0", OrderPaymentTimes.utc(at), view.storeOrderNo());
    }

    private StoreSaleView moneyOrder(String key, long amount) {
        return createKind("POS-SM-" + key, null, null, null, List.of(custom(1, amount, null, null)));
    }

    @Test
    void storeMoneyCountsOrdersAndLeavesOutTheExcludedIndustry() {
        assertEquals(storeMoneyOf(0, 0, 0), storeMoney(MONEY_DAY, "TWD", "FOOD"), "没有就是三个 0");
        var split = moneyOrder("SPLIT", 1000);
        pay(split, 600);
        settlements.attachCollection(collection("PYO-SM-SPLIT", "S1", split.storeOrderNo(), "TWD", 400));
        var old = moneyOrder("OLD", 300);
        pay(old, 300);
        jdbc.update("UPDATE ord_store_order SET caller=NULL WHERE store_order_no=?", old.storeOrderNo());
        var dine = orders.create(CLERK, new CreateCmd("K-SM-DINE", "POS-SM-DINE", "POS", "TWD",
                List.of(custom(1, 700, null, null)), List.of(), null, null, null, null, null,
                new Source("FOOD", "DINE_IN", null), null));
        pay(dine, 700);
        for (var v : List.of(split, old, dine)) movePayments(v, false, MONEY_DAY);

        assertEquals(storeMoneyOf(2, 1300, 0), storeMoney(MONEY_DAY, "TWD", "FOOD"), "分两次付算一张；没写行业的旧单算零售");
        assertEquals(storeMoneyOf(3, 2000, 0), storeMoney(MONEY_DAY, "TWD"), "不排除就全算");
        assertEquals(storeMoneyOf(1, 700, 0), storeMoney(MONEY_DAY, "TWD", "RETAIL"));
        assertEquals(storeMoneyOf(0, 0, 0), storeMoney(MONEY_DAY, "USD", "FOOD"));
        // 起点算在内，终点不算
        movePayments(old, false, MONEY_NEXT_DAY);
        assertEquals(storeMoneyOf(1, 1000, 0), storeMoney(MONEY_DAY, "TWD", "FOOD"));
        assertEquals(storeMoneyOf(1, 300, 0), storeMoney(MONEY_NEXT_DAY, "TWD", "FOOD"));
        for (var v : List.of(split, old, dine)) movePayments(v, false, Instant.EPOCH.plusSeconds(1));
    }

    @Test
    void storeMoneyPutsARefundOnTheDayItHappened() {
        Instant day = MONEY_DAY.plus(Duration.ofDays(10)), next = day.plus(Duration.ofDays(1));
        var view = moneyOrder("REFUND", 500);
        var received = pay(view, 500);
        cash.refundCash(cashScope(), received.recordNo(), new OfflineRecordService.RefundCmd(500, "退", received.version()));
        movePayments(view, false, day.plusSeconds(60));
        movePayments(view, true, next.plusSeconds(60));
        // 线上单走旧售后退的只记在售后单上；餐饮的同样要排除
        for (String caller : List.of("RETAIL", "FOOD")) {
            jdbc.update("INSERT INTO ord_store_order(store_order_no,customer_kind,admission_kind,caller,entity_no,store_no,"
                    + "currency,status,tenant_no,order_kind,order_channel,pay_amount) VALUES(?,'MEMBER','LEGACY_FUNDED',?,"
                    + "'E1','S1','TWD','REFUNDED','MAIN','NORMAL','ONLINE',80)", "OS-SM-" + caller, caller);
            jdbc.update("INSERT INTO ord_after_sale(after_sale_no,store_order_no,refund_minor,refunded_at)"
                    + " VALUES(?,?,80,?)", "AS-SM-" + caller, "OS-SM-" + caller, next.toEpochMilli());
        }

        assertEquals(storeMoneyOf(1, 500, 0), storeMoney(day, "TWD", "FOOD"), "整笔退掉的现金，收的那天照算");
        assertEquals(storeMoneyOf(0, 0, 580), storeMoney(next, "TWD", "FOOD"), "只有退款的单不算收过钱");
    }

    @Test
    void storeMoneyLeavesOutMoneyThatDoesNotBelongToAnOrder() {
        Instant day = MONEY_DAY.plus(Duration.ofDays(20));
        // 重复付：整笔不算，退回去的也不算
        var twice = moneyOrder("TWICE", 1000);
        settlements.attachCollection(collection("PYO-SM-1", "S1", twice.storeOrderNo(), "TWD", 1000));
        settlements.attachCollection(collection("PYO-SM-2", "S1", twice.storeOrderNo(), "TWD", 1000));
        // 多付：只算到应付为止
        var over = moneyOrder("OVER", 1000);
        pay(over, 600);
        settlements.attachCollection(collection("PYO-SM-3", "S1", over.storeOrderNo(), "TWD", 600));
        // 取消后才到账
        var late = moneyOrder("LATE", 900);
        orders.cancel(CLERK, late.storeOrderNo(), null);
        settlements.attachCollection(collection("PYO-SM-4", "S1", late.storeOrderNo(), "TWD", 900));
        // 记错作废
        var wrong = moneyOrder("WRONG", 200);
        pay(wrong, 200);
        jdbc.update("UPDATE ord_payment SET status='CANCELLED' WHERE store_order_no=?", wrong.storeOrderNo());
        assertEquals(List.of("AMOUNT_MISMATCH", "DUPLICATE", "LATE"), jdbc.queryForList("SELECT exception_reason"
                + " FROM ord_payment WHERE pay_order_no LIKE 'PYO-SM-_' AND exception_reason IS NOT NULL ORDER BY 1",
                String.class));
        jdbc.update("INSERT INTO ord_payment(record_no,entity_no,store_no,store_order_no,amount_minor,currency,source,purpose,"
                + "status,note) VALUES('OR-SM-BACK','E1','S1',?,-1000,'TWD','STORE_COLLECT','REFUND','CONFIRMED','RETURN')",
                twice.storeOrderNo());
        // 充值、没挂订单的、单号对不上的
        jdbc.update("INSERT INTO ord_payment(record_no,entity_no,store_no,store_order_no,amount_minor,currency,source,purpose,"
                + "status,biz_type) VALUES('OR-SM-SV','E1','S1',NULL,5000,'TWD','OFFLINE','PAY','CONFIRMED','SV_RECHARGE'),"
                + "('OR-SM-NONE','E1','S1',NULL,60,'TWD','OFFLINE','PAY','CONFIRMED',NULL),"
                + "('OR-SM-LOST','E1','S1','OS-SM-LOST',70,'TWD','OFFLINE','PAY','CONFIRMED',NULL)");
        for (var v : List.of(twice, over, late, wrong)) {
            movePayments(v, false, day);
            movePayments(v, true, day);
        }
        jdbc.update("UPDATE ord_payment SET received_at=? WHERE record_no IN ('OR-SM-SV','OR-SM-NONE','OR-SM-LOST')",
                OrderPaymentTimes.utc(day));

        assertEquals(storeMoneyOf(2, 2000, 0), storeMoney(day, "TWD", "FOOD"));
        assertEquals(1, moneyMapper.orderMoney(new StoreMoneyPort.Query("E1", "S1", "TWD", day, day.plusSeconds(1),
                Set.of()), BusinessCalendar.current().between(day, day.plusSeconds(1))).orphanCount());
    }

    private void idle(String storeOrderNo) {
        jdbc.update("UPDATE ord_store_order SET created_at=DATE_SUB(NOW(3), INTERVAL 2 HOUR) WHERE store_order_no=?", storeOrderNo);
        jdbc.update("UPDATE ord_terminal_payment SET settled_at=IF(settled_at IS NULL,NULL,DATE_SUB(NOW(3), INTERVAL 2 HOUR)),"
                + "updated_at=DATE_SUB(NOW(3), INTERVAL 2 HOUR) WHERE store_order_no=?", storeOrderNo);
    }

    /** N3：只取消闲置的快捷支付单；收款码还开着的、收过一部分的、业务订单、刚建的都不动 */
    @Test
    void od4AbandonedQuickPayIsCancelledOnceItsCollectionIsClosed() {
        var expired = createKind("POS-OD4-E", "QUICK_PAY", null, null, List.of(custom(1, 300, null, null)));
        var open = createKind("POS-OD4-O", "QUICK_PAY", null, null, List.of(custom(1, 300, null, null)));
        var partial = createKind("POS-OD4-P", "QUICK_PAY", null, null, List.of(custom(1, 300, null, null)));
        var normal = createKind("POS-OD4-N", null, null, null, List.of(custom(1, 300, null, null)));
        var fresh = createKind("POS-OD4-F", "QUICK_PAY", null, null, List.of(custom(1, 300, null, null)));
        for (var v : List.of(expired, open)) {
            String no = "SOC-" + v.storeOrderNo();
            collectionAttempts.begin("E1", "S1", v.storeOrderNo(), "LINK", no, 300, "TWD", Instant.now().plusSeconds(600), "U1");
            collectionAttempts.created(no, "PYO-" + v.storeOrderNo(), Instant.now().plusSeconds(600));
        }
        jdbc.update("UPDATE ord_terminal_payment SET status='EXPIRED' WHERE store_order_no=?", expired.storeOrderNo());
        pay(partial, 100);
        for (var v : List.of(expired, open, partial, normal)) idle(v.storeOrderNo());
        // 对账刚复查过这张过期的码（X77），不算顾客还在付
        jdbc.update("UPDATE ord_terminal_payment SET settled_at=updated_at,updated_at=? WHERE store_order_no=?",
                java.time.LocalDateTime.now(), expired.storeOrderNo());

        orders.cancelAbandonedQuickPay(java.time.Duration.ofMinutes(30), 500);

        assertEquals("CANCELLED", orders.get(CLERK, expired.storeOrderNo()).status());
        for (var v : List.of(open, partial, normal, fresh))
            assertNotEquals("CANCELLED", orders.get(CLERK, v.storeOrderNo()).status(), v.clientOrderNo());
    }

    /** C4：「＋收款」在真库里落一张快捷支付单和一条收款尝试；同一请求重送不多建；付款后订单付清 */
    @Test
    void od5QuickCollectLandsAsAnOrderWithAnAttempt() {
        var pay = org.mockito.Mockito.mock(ai.neargo.shop.payclient.BizPaymentAppService.class);
        org.mockito.Mockito.when(pay.collectStoreOrder(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any(), any()))
                .thenReturn(new ai.neargo.shop.pay.biz.PayBizFacade.CollectView("PYO-OD5", "t", System.currentTimeMillis() + 60_000,
                        "https://x/t", 45600L, "TWD", "午餐", "S"));
        var stores = org.mockito.Mockito.mock(ai.neargo.shop.spi.user.PaymentCollectionFactsPort.class);
        org.mockito.Mockito.when(stores.storeByNo("S1")).thenReturn(java.util.Optional.of(
                new ai.neargo.shop.spi.user.PaymentCollectionFactsPort.StoreFact(1, "MAIN", "S1", "E1", "TW")));
        var market = org.mockito.Mockito.mock(ai.neargo.shop.spi.pay.MarketPort.MarketBrief.class);
        org.mockito.Mockito.when(market.currency()).thenReturn("TWD");
        var markets = org.mockito.Mockito.mock(ai.neargo.shop.spi.pay.MarketPort.class);
        org.mockito.Mockito.when(markets.find("TW")).thenReturn(java.util.Optional.of(market));
        var beans = new StaticListableBeanFactory(Map.of("o", orders, "s", stores, "m", markets, "a", collectionAttempts));
        var service = new ai.neargo.shop.paybridge.StoreOrderCollectionService(subOrders, settlements,
                beans.getBeanProvider(ai.neargo.shop.trade.service.CollectionAttempts.class), pay, cashSteps);
        service.setQuickPay(beans.getBeanProvider(StoreOrderService.class),
                beans.getBeanProvider(ai.neargo.shop.spi.user.PaymentCollectionFactsPort.class),
                beans.getBeanProvider(ai.neargo.shop.spi.pay.MarketPort.class));
        var req = new ai.neargo.shop.paybridge.StoreOrderCollectionService.QuickCollect(45600L, "午餐", 30, null, null, "REQ-OD5-00001");
        invoices.items.put("DEFAULT", new InvoicePort.StoreItem("DEFAULT", "鮮乳", "EXEMPT", true));
        var r = service.collect("E1", "S1", "U1", req);
        invoices.items.put("DEFAULT", new InvoicePort.StoreItem("DEFAULT", "飲料", "TAXABLE", true));
        assertEquals(r.storeOrderNo(), service.collect("E1", "S1", "U1", req).storeOrderNo());
        var row = jdbc.queryForMap("SELECT order_kind,remark,operator_no,invoice_timing,pay_amount FROM ord_store_order WHERE store_order_no=?",
                r.storeOrderNo());
        assertEquals(List.of("QUICK_PAY", "午餐", "U1", 45600L), List.of(row.get("order_kind"), row.get("remark"),
                row.get("operator_no"), row.get("pay_amount")));
        assertNull(row.get("invoice_timing"), "沿用门店开票时机");
        assertEquals("鮮乳|EXEMPT|STORE_ITEM", jdbc.queryForObject(
                "SELECT CONCAT_WS('|',invoice_name,tax_class,invoice_data_source) FROM ord_item WHERE store_order_no=?",
                String.class, r.storeOrderNo()), "备注独立，重放不随默认品项改变");
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ord_terminal_payment WHERE store_order_no=? AND entry='COLLECT_LINK'"
                + " AND status='PENDING' AND pay_order_no='PYO-OD5'", Integer.class, r.storeOrderNo()));
        settlements.attachCollection(collection("PYO-OD5", "S1", r.storeOrderNo(), "TWD", 45600));
        var detail = salePayments(r.storeOrderNo()).getFirst();
        assertEquals("COLLECT_LINK", detail.payEntry());
        assertEquals("ORIGINAL", detail.refundRoute());
        assertEquals("READY", orders.get(CLERK, r.storeOrderNo()).invoiceReadiness().state());
        assertEquals("PAID", jdbc.queryForObject("SELECT pay_state FROM ord_store_order WHERE store_order_no=?", String.class, r.storeOrderNo()));
    }

    /** 第 4 期：扫立牌先落一张快捷支付单；连点只有一张；付过再点回原单；没付的会被自动取消 */
    @Test
    void od6StandeePaymentLandsAsOneOrder() {
        var pay = org.mockito.Mockito.mock(ai.neargo.shop.payclient.BizPaymentAppService.class);
        var ref = new ai.neargo.shop.pay.client.PayBizInternalApi.StandeeRef("CODE1", "pay.example.com");
        org.mockito.Mockito.when(pay.standeeStore(ref)).thenReturn(
                new ai.neargo.shop.pay.client.PayBizInternalApi.StandeeStore("S1", "TWD", 5_000_000));
        org.mockito.Mockito.when(pay.collectStandee(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any()))
                .thenReturn(new ai.neargo.shop.pay.biz.PayBizFacade.CollectView("PYO-OD6", "tok", System.currentTimeMillis() + 60_000,
                        "https://x/t", 45600L, "TWD", "S", "S"));
        var stores = org.mockito.Mockito.mock(ai.neargo.shop.spi.user.PaymentCollectionFactsPort.class);
        org.mockito.Mockito.when(stores.storeByNo("S1")).thenReturn(java.util.Optional.of(
                new ai.neargo.shop.spi.user.PaymentCollectionFactsPort.StoreFact(1, "MAIN", "S1", "E1", "TW")));
        var market = org.mockito.Mockito.mock(ai.neargo.shop.spi.pay.MarketPort.MarketBrief.class);
        org.mockito.Mockito.when(market.currency()).thenReturn("TWD");
        var markets = org.mockito.Mockito.mock(ai.neargo.shop.spi.pay.MarketPort.class);
        org.mockito.Mockito.when(markets.find("TW")).thenReturn(java.util.Optional.of(market));
        var beans = new StaticListableBeanFactory(Map.of("o", orders, "s", stores, "m", markets, "a", collectionAttempts));
        var collections = new ai.neargo.shop.paybridge.StoreOrderCollectionService(subOrders, settlements,
                beans.getBeanProvider(ai.neargo.shop.trade.service.CollectionAttempts.class), pay, cashSteps);
        collections.setQuickPay(beans.getBeanProvider(StoreOrderService.class),
                beans.getBeanProvider(ai.neargo.shop.spi.user.PaymentCollectionFactsPort.class),
                beans.getBeanProvider(ai.neargo.shop.spi.pay.MarketPort.class));
        var standees = new ai.neargo.shop.paybridge.StandeeOrderService(collections, stores, pay);

        var first = standees.order("CODE1", "pay.example.com", 45600, "qr-od6-0001", "三號桌");
        assertEquals("PYO-OD6", first.payOrderNo());
        standees.order("CODE1", "pay.example.com", 45600, "qr-od6-0001", null);
        var rows = jdbc.queryForList("SELECT o.store_order_no,o.order_kind,o.remark,o.operator_no,t.attempt_no,t.status FROM ord_store_order o"
                + " JOIN ord_terminal_payment t ON t.store_order_no=o.store_order_no WHERE t.entry='COLLECT_STANDEE'");
        assertEquals(1, rows.size(), "连点、刷新重试都只有一张单、一笔收款");
        var row = rows.get(0);
        assertEquals(List.of("QUICK_PAY", "三號桌", "STANDEE", "PENDING"),
                List.of(row.get("order_kind"), row.get("remark"), row.get("operator_no"), row.get("status")));
        String orderNo = (String) row.get("store_order_no");

        settlements.attachCollection(collection("PYO-OD6", "S1", orderNo, "TWD", 45600));
        assertEquals("PYO-OD6", standees.order("CODE1", "pay.example.com", 45600, "qr-od6-0001", null).payOrderNo());
        org.mockito.Mockito.verify(pay, org.mockito.Mockito.times(2)).collectStandee("S1", 45600L, orderNo, ref,
                (String) row.get("attempt_no"), null);

        for (long bad : new long[] {0, 5_000_100, 45650}) {
            assertEquals(ErrorCode.BAD_REQUEST, assertThrows(BizException.class,
                    () -> standees.order("CODE1", "pay.example.com", bad, "qr-od6-bad" + bad, null)).errorCode());
        }
        org.mockito.Mockito.when(pay.collectStandee(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any(), any(), any()))
                .thenThrow(BizException.of(ErrorCode.PAY_CHECKOUT_LIMIT));
        assertThrows(BizException.class, () -> standees.order("CODE1", "pay.example.com", 45600, "qr-od6-0002", null));
        String refused = jdbc.queryForObject("SELECT store_order_no FROM ord_terminal_payment WHERE entry='COLLECT_STANDEE' AND status='FAILED'",
                String.class);
        jdbc.update("UPDATE ord_store_order SET created_at=created_at - INTERVAL 1 HOUR WHERE store_order_no=?", refused);
        jdbc.update("UPDATE ord_terminal_payment SET settled_at=settled_at - INTERVAL 1 HOUR,"
                + "updated_at=updated_at - INTERVAL 1 HOUR WHERE store_order_no=?", refused);
        orders.cancelAbandonedQuickPay(java.time.Duration.ofMinutes(30), 500);
        assertEquals("CANCELLED", orders.get(CLERK, refused).status(), "没收成的单自动取消");
        assertEquals(ErrorCode.PAY_CHECKOUT_EXPIRED, assertThrows(BizException.class,
                () -> standees.order("CODE1", "pay.example.com", 45600, "qr-od6-0002", null)).errorCode());
    }

    // ------------------------------------------------------------------ AC13 库存（P3 增量 2026-12-04）

    @Test
    void ac13SkuLinesAreLockedAtCreateAndDeductedOnceWhenACollectionSettles() {
        var view = create(CLERK, "POS-STK-COL", "K-STK-COL",
                List.of(sku("SKU-A", 2, 2500), custom(1, 1000, "袋子", "TAXABLE")), List.of(), null);
        String sub = view.storeOrderNo();
        assertEquals(List.of("lock:" + sub + ":SKU-A*2@S1"), stock.callsOf(sub), "只锁 SKU 行，自订行不碰库存");
        assertTrue(settlements.attachCollection(collection("PYO-STK-1", "S1", sub, "TWD", 6000)));
        assertTrue(settlements.attachCollection(collection("PYO-STK-2", "S1", sub, "TWD", 10)), "付清后到的钱照记");
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        assertEquals(List.of("lock:" + sub + ":SKU-A*2@S1", "confirm:" + sub), stock.callsOf(sub),
                "付清时实扣一次，后到的收款不再扣");
    }

    @Test
    void ac13CashSettlementDeductsTheSameWayAndDuplicateSkuLinesLockAsOne() {
        var view = create(CLERK, "POS-STK-CASH", "K-STK-CASH",
                List.of(sku("SKU-X", 2, 600), sku("SKU-X", 1, 600)), List.of(), null);
        String sub = view.storeOrderNo();
        pay(view, 1800);
        assertEquals(List.of("lock:" + sub + ":SKU-X*3@S1", "confirm:" + sub), stock.callsOf(sub));
    }

    @Test
    void ac13CancelReleasesAndCustomOnlyOrdersNeverTouchStock() {
        var view = create(CLERK, "POS-STK-CNL", "K-STK-CNL", List.of(sku("SKU-A", 1, 2500)), List.of(), null);
        orders.cancel(CLERK, view.storeOrderNo(), null);
        assertEquals(List.of("lock:" + view.storeOrderNo() + ":SKU-A*1@S1", "release:" + view.storeOrderNo()),
                stock.callsOf(view.storeOrderNo()));
        var custom = create(CLERK, "POS-STK-NONE", "K-STK-NONE", List.of(custom(1, 100, "x", "TAXABLE")), List.of(),
                null);
        pay(custom, 100);
        assertEquals(List.of(), stock.callsOf(custom.storeOrderNo()));
    }

    @Test
    void ac13ShortageRejectsTheWholeOrderWith20005ListingTheSkus() {
        stock.shortSkus.add("SKU-X");
        var e = assertThrows(BizException.class, () -> create(CLERK, "POS-STK-SHORT", "K-STK-SHORT",
                List.of(sku("SKU-A", 1, 2500), sku("SKU-X", 5, 600)), List.of(), null));
        assertEquals(ErrorCode.STOCK_SHORT_ITEMS, e.errorCode());
        assertEquals(List.of("SKU-X"), List.of(e.args()));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_store_order WHERE client_order_no='POS-STK-SHORT'"));
    }

    // ------------------------------------------------------------------ 旧柜台结帐建的人工收款单（ADR-072）

    /** 把一张单改成旧柜台结帐留下的样子：挂合并支付单、人工收款、美业来源，另有一条冻结了原单占用的收款记录 */
    private String historicalManual(StoreSaleView view, boolean paid) {
        String no = view.storeOrderNo();
        String group = "PG" + no;
        jdbc.update("INSERT INTO ord_pay_group(pay_group_no,user_no,pay_amount,goods_amount,currency,status,"
                + "admission_kind,receipt_provenance,caller,entity_no,store_no,tenant_no,created_at,updated_at)"
                + " VALUES (?,'U-OLD',1000,1000,'TWD',?,'MANUAL_OFFLINE',?,'BEAUTY','E1','S1','MAIN',NOW(),NOW())",
                group, paid ? "PAID" : "WAIT_PAY", paid ? "MANUAL_DECLARATION" : null);
        jdbc.update("UPDATE ord_store_order SET pay_group_no=?,user_no='U-OLD',customer_kind='USER',"
                + "admission_kind='MANUAL_OFFLINE',caller='BEAUTY',pay_stage='NONE' WHERE store_order_no=?", group, no);
        if (!paid) stock.locked.add(group); // 旧单建单时按合并支付单号锁过库存，还没结
        if (paid) {
            jdbc.update("UPDATE ord_store_order SET status='FULFILLING' WHERE store_order_no=?", no);
            var needs = List.of(new StockDispositionPort.Need("SKU-OLD", "S1", no, 2));
            var original = new StockDispositionPort.Original("MAIN", "E1", group, "PLATFORM", 1,
                    StockDispositionContract.manifestHash(needs), needs);
            String hash = "a".repeat(64);
            jdbc.update("INSERT INTO ord_manual_service_admission(declaration_no,operation_no,caller,order_no,"
                    + "sub_order_no,entity_no,store_no,buyer_no,actor_no,actor_realm,actor_kind,account_no,"
                    + "request_key_hash,payload_hash,method,declared_minor,currency,received_at,recorded_at,phase,"
                    + "order_revision,quote_hash,stock_authority,stock_lifecycle_version,stock_manifest_json,"
                    + "stock_manifest_hash,stock_operation_no,stock_outcome,stock_state,stock_observation_hash,"
                    + "created_at,updated_at) VALUES (?,?,'BEAUTY',?,?,'E1','S1','U-OLD','U1','MERCHANT','MCH','U1',"
                    + "?,?,'STORE_ORDER',1000,'TWD',NOW(3),NOW(3),'ADMITTED',1,?,'PLATFORM',1,?,?,?,'APPLIED',"
                    + "'CONSUMED',?,NOW(3),NOW(3))",
                    "MD" + no, "OP" + no, group, no, StockDispositionContract.manifestHash(List.of(
                            new StockDispositionPort.Need("K", "S1", no, 1))), hash, hash,
                    tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(original),
                    original.manifestHash(), "SO" + no, hash);
        }
        return no;
    }

    @Test
    void historicalManualOrderStaysReadableAndRefundsWithItsOriginalStock() {
        var view = sale("POS-OLD-REFUND");
        pay(view, 1000);
        String no = historicalManual(view, true);
        assertTrue(queries.page("E1", List.of("S1"), new ai.neargo.shop.trade.service.OrderPageQueryService.Query(
                List.of("STORE"), null, null, null, null, "BEAUTY", null, 50, null, null, null)).items().stream()
                .anyMatch(row -> no.equals(row.storeOrderNo())), "旧单仍在订单列表里");
        stock.calls.clear();

        refund(view, 400L, "R-OLD-1");
        assertEquals("FULFILLING|400", orderState(view));
        assertEquals(List.of(), stock.callsOf(no), "没退完不动库存");

        refund(view, null, "R-OLD-2");
        assertEquals("REFUNDED|1000", orderState(view));
        assertEquals(List.of("restore:SRF" + no + ":PG" + no + ":SKU-OLD*2@S1"), stock.callsOf(no), "按收款时冻结的原单占用归还，只还一次");
        assertFalse(events(view).stream().anyMatch(e -> e.endsWith(":SUB_ORDER_REFUNDED")),
                "旧单付清时没发 SUB_ORDER_PAID，退款也不发对应的");
    }

    @Test
    void historicalUnpaidManualOrderIsCollectedAndRefundedToTheEnd() {
        var view = sale("POS-OLD-UNPAID");
        String no = historicalManual(view, false);
        jdbc.update("UPDATE ord_store_order SET fulfillment='STORE_VERIFY',fulfillment_authority='SERVICE_EXECUTION'"
                + " WHERE store_order_no=?", no);
        stock.calls.clear();

        assertTrue(settlements.attachCollection(collection("PYO-OLD-1", "S1", no, "TWD", 1000)));
        assertEquals("FULFILLING|0", orderState(view), "付清与其他已付旧单同一状态");
        assertEquals("PAID", jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?", String.class, "PG" + no));
        assertTrue(stock.calls.contains("confirm:PG" + no), "库存按合并支付单号扣");
        assertEquals(0, count("SELECT COUNT(*) FROM ord_manual_service_admission WHERE sub_order_no='" + no + "'"));
        assertFalse(events(view).stream().anyMatch(e -> e.endsWith(":SUB_ORDER_PAID")));

        assertTrue(settlements.attachCollection(collection("PYO-OLD-2", "S1", no, "TWD", 1000)));
        assertEquals(List.of("PYO-OLD-2|DUPLICATE|1000"), abnormal("S1", false, view), "付清后又到的由店员退回");
    }

    /** 两代旧单店员都能取消；更早的那一代不能再收款 */
    @Test
    void historicalUnpaidManualOrderCanBeCancelledByTheClerk() {
        for (String stage : List.of("NONE", "OFFLINE")) {
            var view = sale("POS-OLD-CANCEL-" + stage);
            String no = historicalManual(view, false);
            if ("OFFLINE".equals(stage)) {
                jdbc.update("UPDATE ord_pay_group SET status='WAIT_OFFLINE_PAY' WHERE pay_group_no=?", "PG" + no);
                jdbc.update("UPDATE ord_store_order SET pay_stage='OFFLINE' WHERE store_order_no=?", no);
                assertThrows(BizException.class, () -> charge(view, "TP-OLD", null));
            }
            stock.calls.clear();
            assertEquals("CANCELLED", orders.cancel(CLERK, no, "改走新单").status());
            assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM ord_pay_group WHERE pay_group_no=?",
                    String.class, "PG" + no));
            assertTrue(stock.calls.contains("release:PG" + no));
        }
    }

    // ------------------------------------------------------------------ 付清后按商品种类交接 步骤 2：待交付登记

    /** 柜台单付清时逐行登记：货一行一条、当场拿走；服务一份一条、等人做；卡归营销不登记。订单状态与原来一样 */
    @Test
    void deliveryIsRegisteredLineByLineWhenACounterSaleIsPaid() {
        var view = create(CLERK, "POS-DLV-1", "K-DLV-1", List.of(sku("SKU-A", 2, 2500), custom(1, 1000, "袋子", "TAXABLE"),
                sku("SKU-S", 3, 300), sku("SKU-C", 2, 5000)), List.of(), null);
        String no = view.storeOrderNo();
        assertEquals(List.of(), units(no), "没付清不登记");
        pay(view, 16900);

        var expected = List.of("SKU-A|1|1|2|DONE|2|done", "|1|1|1|DONE|1|done", "SKU-S|1|3|1|PENDING|0|open",
                "SKU-S|2|3|1|PENDING|0|open", "SKU-S|3|3|1|PENDING|0|open");
        assertEquals(expected, units(no));
        assertEquals("COMPLETED", state(no), "这一步只登记，卖了服务的单照旧付清即完成");
        assertNull(jdbc.queryForObject("SELECT verify_code FROM ord_store_order WHERE store_order_no=?", String.class, no));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_fulfillment_unit u JOIN ord_item i ON i.id=u.order_item_id"
                + " WHERE u.store_order_no='" + no + "' AND NOT (u.source_line_no=i.line_no AND u.tenant_no='MAIN'"
                + " AND u.entity_no='E1' AND u.store_no='S1' AND u.caller='RETAIL')"));
        assertEquals(List.of("SKU-C"), jdbc.queryForList("SELECT sku_no FROM ord_item WHERE store_order_no=? AND line_no IS NULL",
                String.class, no), "只给登记了的行补行号");

        assertTrue(delivery.sync(paidOrder(no)).servicePending());
        assertEquals(expected, units(no), "重复调用不多出来");
    }

    /** AC9：只卖实物的单，除了多登记几条，状态、完成时间、事件、库存和改动前逐项相同 */
    @Test
    void goodsOnlyCounterSaleBehavesExactlyAsBefore() {
        var view = create(CLERK, "POS-DLV-2", "K-DLV-2", List.of(sku("SKU-A", 2, 2500), custom(1, 1000, "袋子", "TAXABLE")),
                List.of(), null);
        String no = view.storeOrderNo();
        pay(view, 6000);
        assertEquals("COMPLETED|1|1|1", jdbc.queryForObject("SELECT CONCAT_WS('|',status,completed_at IS NOT NULL,"
                + "completed_at=paid_at,verify_code IS NULL) FROM ord_store_order WHERE store_order_no=?", String.class, no));
        assertEquals(List.of("ORDER_PAID", "SUB_ORDER_PAID", "STORE_ORDER_PAID"), jdbc.queryForList(
                "SELECT event_type FROM sys_outbox WHERE aggregate_id=? ORDER BY id", String.class, no));
        assertEquals(List.of("lock:" + no + ":SKU-A*2@S1", "confirm:" + no), stock.callsOf(no));
        assertEquals(List.of("SKU-A|1|1|2|DONE|2|done", "|1|1|1|DONE|1|done"), units(no));
        assertFalse(delivery.sync(paidOrder(no)).servicePending());
    }

    /**
     * 登记失败 = 付清失败：整笔回滚，订单还是待付款、没有收款行、没有事件、没有行号；补好以后同一笔照样收得进来。
     * 用「库里没有这张表」来造失败，这正是漏建表就上线会遇到的样子。
     */
    @Test
    void failingToRegisterDeliveryRollsTheWholePaymentBack() {
        var view = create(CLERK, "POS-DLV-3", "K-DLV-3", List.of(sku("SKU-S", 2, 300)), List.of(), null);
        String no = view.storeOrderNo();
        jdbc.execute("RENAME TABLE ord_fulfillment_unit TO ord_fulfillment_unit_away");
        try {
            assertThrows(org.springframework.dao.DataAccessException.class, () -> pay(view, 600));
        } finally {
            jdbc.execute("RENAME TABLE ord_fulfillment_unit_away TO ord_fulfillment_unit");
        }
        assertEquals("WAIT_PAY", state(no));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_payment WHERE store_order_no='" + no + "'"));
        assertEquals(0, count("SELECT COUNT(*) FROM sys_outbox WHERE aggregate_id='" + no + "'"));
        assertEquals(1, count("SELECT COUNT(*) FROM ord_item WHERE store_order_no='" + no + "' AND line_no IS NULL"));

        pay(view, 600);
        assertEquals("COMPLETED", state(no));
        assertEquals(List.of("SKU-S|1|2|1|PENDING|0|open", "SKU-S|2|2|1|PENDING|0|open"), units(no));
    }

    /** 按订单现状多退少补：退了几份作废几份没做的，做过的不动；订单退完全部作废；先退后付也对 */
    @Test
    void deliveryFollowsWhatTheOrderSaysNow() {
        var view = create(CLERK, "POS-DLV-4", "K-DLV-4", List.of(sku("SKU-S", 3, 300)), List.of(), null);
        String no = view.storeOrderNo();
        jdbc.update("UPDATE ord_item SET refunded_qty=1 WHERE store_order_no=?", no);
        pay(view, 900);
        assertEquals(List.of("SKU-S|1|3|1|PENDING|0|open", "SKU-S|2|3|1|PENDING|0|open"), units(no), "已退的不登记");

        jdbc.update("UPDATE ord_item SET refunded_qty=0 WHERE store_order_no=?", no);
        delivery.sync(paidOrder(no));
        assertEquals(3, units(no).size(), "少了补建，编号接着排");

        jdbc.update("UPDATE ord_fulfillment_unit SET state='DONE',done_qty=1 WHERE store_order_no=? AND unit_ordinal=1", no);
        jdbc.update("UPDATE ord_item SET refunded_qty=1 WHERE store_order_no=?", no);
        assertTrue(delivery.sync(paidOrder(no)).servicePending());
        assertEquals(List.of("1|DONE|0", "2|PENDING|0", "3|VOIDED|1"), unitStates(no));

        jdbc.update("UPDATE ord_store_order SET status='REFUNDED' WHERE store_order_no=?", no);
        assertFalse(delivery.sync(paidOrder(no)).servicePending());
        assertEquals(List.of("1|DONE|0", "2|VOIDED|1", "3|VOIDED|1"), unitStates(no), "做过的不改");
    }

    /** 行业的单由行业库记交付，退役前的服务执行单另有执行记录：都不登记 */
    @Test
    void industryAndRetiredServiceOrdersAreNotRegistered() {
        var bill = orders.create(CLERK, new CreateCmd("K-DLV-5", "FSET-DLV-5", null, "TWD",
                List.of(new LineCmd("SKU", "SKU-A", 2, 900, null, null, null, "B1", 1800L)), List.of(), null, null, null,
                null, null, new Source("FOOD", "DINE_IN", null), null));
        pay(bill, 1800);
        assertEquals("COMPLETED", state(bill.storeOrderNo()));
        assertEquals(List.of(), units(bill.storeOrderNo()));

        var view = create(CLERK, "POS-DLV-6", "K-DLV-6", List.of(sku("SKU-S", 1, 300)), List.of(), null);
        var retired = paidOrder(view.storeOrderNo());
        retired.setFulfillmentAuthority(OrdSubOrder.SERVICE_EXECUTION);
        assertFalse(delivery.sync(retired).servicePending());
        assertEquals(List.of(), units(view.storeOrderNo()));
    }

    /** 每个单元：货号|第几份|共几份|数量|状态|已完成数量|有没有完成时间 */
    private List<String> units(String orderNo) {
        return jdbc.queryForList("SELECT CONCAT_WS('|',sku_no,unit_ordinal,ordered_units,quantity,state,"
                + "CAST(done_qty AS SIGNED),IF(finished_at IS NULL,'open','done')) FROM ord_fulfillment_unit"
                + " WHERE store_order_no=? ORDER BY order_item_id,unit_ordinal", String.class, orderNo);
    }

    private List<String> unitStates(String orderNo) {
        return jdbc.queryForList("SELECT CONCAT_WS('|',unit_ordinal,state,CAST(voided_qty AS SIGNED))"
                + " FROM ord_fulfillment_unit WHERE store_order_no=? ORDER BY unit_ordinal", String.class, orderNo);
    }

    private String state(String orderNo) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, orderNo);
    }

    private OrdSubOrder paidOrder(String orderNo) {
        return DataScopeContext.executeWithoutScope(() -> subOrders.selectOne(
                Wrappers.<OrdSubOrder>lambdaQuery()
                        .eq(OrdSubOrder::getStoreOrderNo, orderNo)));
    }

    // ------------------------------------------------------------------ helpers

    private StoreSaleView create(Scope scope, String clientNo, String key, List<LineCmd> lines,
            List<AdjustmentCmd> adjustments, BuyerCmd buyer) {
        return create(scope, clientNo, key, lines, adjustments, buyer, null);
    }

    private StoreSaleView create(Scope scope, String clientNo, String key, List<LineCmd> lines,
            List<AdjustmentCmd> adjustments, BuyerCmd buyer, String invoiceTiming) {
        return orders.create(scope, new CreateCmd(key, clientNo, "POS", "TWD", lines, adjustments, buyer, invoiceTiming));
    }

    private static LineCmd sku(String skuNo, int qty, long price) {
        return new LineCmd("SKU", skuNo, qty, price, null, null, null);
    }

    private static LineCmd custom(int qty, long price, String name, String taxType) {
        return new LineCmd("CUSTOM", null, qty, price, name, taxType, null);
    }

    // ------------------------------------------------------------------ 指定终端收款（TDD-门店销售单指定终端收款）

    static final StoreTerminalPaymentService.Scope TILL = new StoreTerminalPaymentService.Scope("E1", "S1", "U1");

    private StoreTerminalPaymentService.AttemptView charge(StoreSaleView view, String key, Long amount) {
        return terminal.create(TILL, view.storeOrderNo(),
                new StoreTerminalPaymentService.CreateCmd(key, "P3-01", amount, "TWD"));
    }

    private StoreSaleView sale(String clientNo) {
        return create(CLERK, clientNo, "K-" + clientNo, List.of(custom(1, 1000, null, null)), List.of(), null);
    }

    private String attemptStatus(String attemptNo) {
        return jdbc.queryForObject("SELECT CONCAT_WS('|',status,IFNULL(fail_code,'')) FROM ord_terminal_payment "
                + "WHERE attempt_no=?", String.class, attemptNo);
    }

    @Test
    void terminalChargeCreatesOnePendingAttemptForTheRemainderAndReplaysByKey() {
        var view = sale("POS-TP-1");
        var a = charge(view, "TP-K1", null);
        assertEquals("PENDING", a.status());
        assertEquals(1000, a.amountMinor());
        assertEquals("PYO-" + a.attemptNo(), a.payOrderNo());
        assertTrue(a.attemptNo().startsWith("TPA"));
        var sent = terminalPay.creates.getFirst();
        assertEquals(view.storeOrderNo(), sent.subOrderNo());
        assertEquals("P3-01", sent.terminalNo());
        // AS-A3：视图回发起人员工号；建单带给 near-pay 的操作人与属主（主体、门店）同一套
        assertEquals("U1", a.operatorNo());
        assertEquals(List.of("U1", "E1", "S1"), List.of(sent.operatorNo(), sent.entityNo(), sent.storeNo()));

        var again = charge(view, "TP-K1", null);
        assertEquals(a.attemptNo(), again.attemptNo());
        assertTrue(again.replayed());
        assertEquals(1, terminalPay.creates.size(), "重放不再建单");
        assertCode(ErrorCode.CONFLICT, () -> charge(view, "TP-K1", 1000L));
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> charge(view, "TP-K2", null));
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> orders.cancel(CLERK, view.storeOrderNo(), null));
        assertEquals(1, terminal.list(TILL, view.storeOrderNo()).size());
        assertEquals("U1", terminal.list(TILL, view.storeOrderNo()).getFirst().operatorNo());
        assertEquals("U1", terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false).operatorNo());
    }

    @Test
    void terminalChargeWithoutAnActiveStaffNoIsRefusedBeforeAnythingIsReserved() {
        var view = sale("POS-TP-NOOP");
        int sent = terminalPay.creates.size();
        for (String none : new String[] {null, " "}) {
            assertCode(ErrorCode.PAY_OPERATOR_REQUIRED, () -> terminal.create(
                    new StoreTerminalPaymentService.Scope("E1", "S1", none), view.storeOrderNo(),
                    new StoreTerminalPaymentService.CreateCmd("TP-NOOP", "P3-01", null, "TWD")));
        }
        assertEquals(sent, terminalPay.creates.size(), "没有操作人不送 near-pay");
        assertEquals(0, terminal.list(TILL, view.storeOrderNo()).size(), "也不留占位行");
        assertEquals("PENDING", charge(view, "TP-NOOP", null).status(), "同一张单换有员工号的人照常能收");
    }

    /** AS-A3 对钱包单同样生效：建单回 operatorNo、送 near-pay 的 operator 是员工号；没有员工号回 70136、什么都不留 */
    @Test
    void walletChargeCarriesTheOperatorAndIsRefusedWithoutAnActiveStaffNo() {
        var view = sale("POS-WQ-OP");
        int sent = terminalPay.creates.size();
        assertCode(ErrorCode.PAY_OPERATOR_REQUIRED, () -> terminal.create(
                new StoreTerminalPaymentService.Scope("E1", "S1", " "), view.storeOrderNo(),
                new StoreTerminalPaymentService.CreateCmd("WQ-NOOP", "P3-01", null, "TWD", "WALLET_QR")));
        assertEquals(sent, terminalPay.creates.size(), "没有操作人不送 near-pay");
        assertEquals(0, terminal.list(TILL, view.storeOrderNo()).size(), "也不留占位行");
        var w = wallet(view, "WQ-OP");
        assertEquals(List.of("WALLET_QR", "U1"), List.of(w.method(), w.operatorNo()));
        assertEquals("U1", terminalPay.creates.getLast().operatorNo());
        assertEquals("U1", terminal.get(TILL, view.storeOrderNo(), w.attemptNo(), false).operatorNo());
    }

    @Test
    void terminalChargeAmountMustEqualTheRemainderAndPartialCashCounts() {
        var view = sale("POS-TP-AMT");
        assertCode(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE, () -> charge(view, "TP-AMT-1", 900L));
        pay(view, 400);
        assertCode(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE, () -> charge(view, "TP-AMT-2", 1000L));
        assertEquals(600, charge(view, "TP-AMT-3", 600L).amountMinor());
        assertCode(ErrorCode.STORE_ORDER_CURRENCY_MISMATCH, () -> terminal.create(TILL, view.storeOrderNo(),
                new StoreTerminalPaymentService.CreateCmd("TP-AMT-4", "P3-01", null, "JPY")));
        assertCode(ErrorCode.NOT_FOUND, () -> terminal.create(new StoreTerminalPaymentService.Scope("E1", "S2", "U1"),
                view.storeOrderNo(), new StoreTerminalPaymentService.CreateCmd("TP-AMT-5", "P3-01", null, "TWD")));
    }

    @Test
    void terminalPaidResultSettlesTheOrderOnceThroughTheCollectionPath() {
        var view = sale("POS-TP-PAID");
        var a = charge(view, "TP-PAID", null);
        assertEquals(Outcome.PENDING, terminal.apply(a.attemptNo(), "EV-0"));
        terminalPay.pay(a.attemptNo(), 1000);

        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-1"));
        assertEquals(Outcome.DUPLICATE, terminal.apply(a.attemptNo(), "EV-1"));
        assertEquals("SUCCEEDED|", attemptStatus(a.attemptNo()));
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE pay_order_no='PYO-" + a.attemptNo() + "'"));
        assertEquals(1, events(view).stream().filter(e -> e.endsWith(":ORDER_PAID")).count());
        assertFalse(terminal.hasActive(view.storeOrderNo()));
        assertEquals(Outcome.IGNORED, terminal.apply("TPA-NO-SUCH", null));
    }

    /** S-7：卡单付清 → outbox 里真实的 ORDER_PAID → 自动开票（门店 ON_PAID），开票口径带卡别末四码 */
    @Test
    void terminalCardPaidOrderIsInvoicedOnPaidThroughTheRealOrderPaidEvent() {
        invoices.settings = new InvoicePort.StoreSettings(null, "ON_PAID");
        try {
            var view = create(CLERK, "POS-TP-INV", "K-POS-TP-INV", List.of(custom(1, 1000, "清潔用品", "TAXABLE")),
                    List.of(), null);
            var a = charge(view, "TP-INV", null);
            terminalPay.payWithCard(a.attemptNo(), 1000, "VISA", "3294", "930412", 1_765_400_000_000L);
            assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-INV"));
            autoIssue.consume(orderPaid(view));
            assertEquals(InvoicePort.Buyer.consumer(), invoices.issuedBuyers.get(view.storeOrderNo()));
            assertEquals("ISSUED", orders.get(CLERK, view.storeOrderNo()).invoiceReadiness().state());
            assertEquals("VISA **** 3294", StoreOrderSettlementServiceImpl.tenderLabel(
                    collectionRows.collections(view.storeOrderNo()).getFirst()));
        } finally {
            invoices.settings = new InvoicePort.StoreSettings(null, "MANUAL");
        }
    }

    /** 契约 §3.2：以回查到的终端核对；在别的终端上付的 → EXCEPTION 待人工，子单不置已付 */
    @Test
    void terminalPaidOnAnotherTerminalPerQueryIsAnException() {
        var view = sale("POS-TP-OTHER-TERM");
        var a = charge(view, "TP-OTHER-TERM", null);
        terminalPay.payOn(a.attemptNo(), 1000, "P3-99");
        assertEquals(Outcome.EXCEPTION, terminal.apply(a.attemptNo(), "EV-OT"));
        assertEquals("EXCEPTION|TERMINAL_MISMATCH", attemptStatus(a.attemptNo()));
        assertNotEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());

        var same = sale("POS-TP-SAME-TERM");
        var b = charge(same, "TP-SAME-TERM", null);
        terminalPay.payOn(b.attemptNo(), 1000, "P3-01");
        assertEquals(Outcome.APPLIED, terminal.apply(b.attemptNo(), "EV-ST"));
        assertEquals("PAID", orders.get(CLERK, same.storeOrderNo()).status());
    }

    /** S-7：两张同金额单各派一台终端，结果按尝试号入账，不按金额认单，不串 */
    @Test
    void twoTerminalsChargingTheSameAmountNeverCrossPost() {
        var first = sale("POS-TP-TWIN-1");
        var second = sale("POS-TP-TWIN-2");
        var a = terminal.create(TILL, first.storeOrderNo(), new StoreTerminalPaymentService.CreateCmd("TP-TWIN-1", "P3-01", null, "TWD"));
        var b = terminal.create(TILL, second.storeOrderNo(), new StoreTerminalPaymentService.CreateCmd("TP-TWIN-2", "P3-02", null, "TWD"));
        assertNotEquals(a.payOrderNo(), b.payOrderNo());
        assertEquals(a.amountMinor(), b.amountMinor());

        terminalPay.pay(b.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(b.attemptNo(), "EV-TWIN-2"));
        assertEquals(Outcome.PENDING, terminal.apply(a.attemptNo(), "EV-TWIN-1"), "第一台还没刷：不因同金额被认作已付");
        assertEquals("PAID", orders.get(CLERK, second.storeOrderNo()).status());
        assertNotEquals("PAID", orders.get(CLERK, first.storeOrderNo()).status());
        assertEquals(List.of(b.payOrderNo()), jdbc.queryForList(
                "SELECT pay_order_no FROM ord_payment WHERE store_order_no IN (?,?) AND pay_order_no IS NOT NULL",
                String.class, first.storeOrderNo(), second.storeOrderNo()));
        assertEquals(List.of(second.storeOrderNo()), jdbc.queryForList(
                "SELECT store_order_no FROM ord_payment WHERE pay_order_no=?", String.class, b.payOrderNo()));
    }

    @Test
    void terminalPaidButMismatchedOrLateIsAnExceptionThatKeepsTheSubOrderBlocked() {
        var view = sale("POS-TP-MISMATCH");
        var a = charge(view, "TP-MISMATCH", null);
        terminalPay.pay(a.attemptNo(), 900);
        assertEquals(Outcome.EXCEPTION, terminal.apply(a.attemptNo(), "EV-M"));
        assertEquals("EXCEPTION|AMOUNT_MISMATCH", attemptStatus(a.attemptNo()));
        assertEquals("AWAITING_PAYMENT", orders.get(CLERK, view.storeOrderNo()).status());
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> charge(view, "TP-MISMATCH-2", null));

        var late = sale("POS-TP-LATE");
        var b = charge(late, "TP-LATE", null);
        jdbc.update("UPDATE ord_store_order SET status='CANCELLED' WHERE store_order_no=?", late.storeOrderNo());
        terminalPay.pay(b.attemptNo(), 1000);
        assertEquals(Outcome.EXCEPTION, terminal.apply(b.attemptNo(), null));
        assertEquals("EXCEPTION|LATE_PAYMENT", attemptStatus(b.attemptNo()));
    }

    /**
     * TDD-扫码付款与退款统一 AS-1 / AC5：终端单取消后才到账（LATE_PAYMENT）也会在 ord_payment 记成 LATE，
     * 但它只能由终端异常单「退回」到原终端执行；自动退回任务不得拿它去走 near-pay 的普通退款（必被 TERMINAL_ORDER 拒绝）。
     */
    @Test
    void lateTerminalPaymentIsLeftToTheTerminalReturnNotTheAutoReturnJob() {
        var late = sale("POS-AS1-LATE");
        var b = charge(late, "TP-AS1-LATE", null);
        jdbc.update("UPDATE ord_store_order SET status='CANCELLED' WHERE store_order_no=?", late.storeOrderNo());
        terminalPay.pay(b.attemptNo(), 1000);
        assertEquals(Outcome.EXCEPTION, terminal.apply(b.attemptNo(), null));
        assertEquals("LATE", jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no=?",
                String.class, b.payOrderNo()), "终端迟到款在流水里也是 LATE");

        var job = new ai.neargo.shop.paybridge.LateCollectionReturnJob(collectionRows, settlements, collectionRefunds,
                java.time.Clock.systemUTC());
        collectionRefunds.status = "SUCCEEDED";
        job.run(null);
        assertTrue(collectionRefunds.calls.stream().noneMatch(c -> c.startsWith(b.payOrderNo() + "/")),
                "终端单不走原路退");
        assertEquals("EXCEPTION|LATE_PAYMENT", attemptStatus(b.attemptNo()), "仍等终端退回");
    }

    @Test
    void terminalRejectFailsAndReleasesWhileTimeoutStaysUnknownUntilQueried() {
        var view = sale("POS-TP-REJECT");
        terminalPay.rejectCode = "TERMINAL_OTHER_STORE";
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_UNAVAILABLE, () -> charge(view, "TP-REJ", null));
        assertFalse(terminal.hasActive(view.storeOrderNo()));
        terminalPay.rejectCode = null;

        terminalPay.createFails = new IllegalStateException("read timeout");
        var unknown = charge(view, "TP-TIMEOUT", null);
        assertEquals("UNKNOWN", unknown.status());
        assertNull(unknown.payOrderNo());
        assertTrue(terminal.hasActive(view.storeOrderNo()));
        terminalPay.createFails = null;

        // 同 key 重放：用同一尝试号再建（支付服务按 outOrderNo 幂等）
        var resumed = charge(view, "TP-TIMEOUT", null);
        assertEquals(unknown.attemptNo(), resumed.attemptNo());
        assertEquals("PENDING", resumed.status());
        terminalPay.pay(resumed.attemptNo(), 1000);
        assertEquals("SUCCEEDED", terminal.get(TILL, view.storeOrderNo(), resumed.attemptNo(), true).status());
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
    }

    /** 06 号契约 §7.1–7.2：撤回刷卡（CANCELLED）后，同一子单换新 key 以钱包扫码建尝试；方式落 product_code、带给支付服务 */
    @Test
    void walletQrAttemptFollowsACancelledCardAttemptAndKeepsItsMethod() {
        var view = sale("POS-WQ-1");
        var card = charge(view, "WQ-CARD", null);
        assertEquals("CARD", card.method());
        assertEquals("CARD", terminalPay.creates.getFirst().method());

        terminalPay.closeUnknown = true;
        assertEquals("CLOSING", terminal.cancel(TILL, view.storeOrderNo(), card.attemptNo()).status());
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> wallet(view, "WQ-WALLET"));
        terminalPay.closeUnknown = false;
        assertEquals("CANCELLED", terminal.cancel(TILL, view.storeOrderNo(), card.attemptNo()).status());

        var w = wallet(view, "WQ-WALLET");
        assertEquals("PENDING", w.status());
        assertEquals("WALLET_QR", w.method());
        assertEquals("WALLET_QR", terminalPay.creates.getLast().method());
        assertEquals("TERMINAL_WALLET_QR", jdbc.queryForObject("SELECT entry FROM ord_terminal_payment WHERE attempt_no=?",
                String.class, w.attemptNo()));
        assertEquals("TERMINAL_READER", jdbc.queryForObject("SELECT entry FROM ord_terminal_payment WHERE attempt_no=?",
                String.class, card.attemptNo()), "刷卡尝试记终端读取入口（ADR-071）");

        assertTrue(wallet(view, "WQ-WALLET").replayed(), "同 key 同方式是重放");
        assertCode(ErrorCode.CONFLICT, () -> charge(view, "WQ-WALLET", null));
        assertEquals("WALLET_QR", terminal.get(TILL, view.storeOrderNo(), w.attemptNo(), false).method());
    }

    /** 门店没开通钱包：支付服务拒绝建单，透传 70045，子单释放 */
    @Test
    void walletQrRejectedByThePaymentServiceIsChannelUnavailable() {
        var view = sale("POS-WQ-REJECT");
        terminalPay.rejectCode = "PAY_CHANNEL_WALLET_DISABLED";
        assertCode(ErrorCode.PAY_CHANNEL_UNAVAILABLE, () -> wallet(view, "WQ-REJECT"));
        terminalPay.rejectCode = null;
        assertEquals("PENDING", charge(view, "WQ-REJECT-CARD", null).status());
    }

    private StoreTerminalPaymentService.AttemptView wallet(StoreSaleView view, String key) {
        return terminal.create(TILL, view.storeOrderNo(),
                new StoreTerminalPaymentService.CreateCmd(key, "P3-01", null, "TWD", "WALLET_QR"));
    }

    @Test
    void terminalCancelClosesFirstAndOnlyThenFreesTheSubOrder() {
        var view = sale("POS-TP-CANCEL");
        var a = charge(view, "TP-CANCEL", null);
        terminalPay.closeUnknown = true;
        assertEquals("CLOSING", terminal.cancel(TILL, view.storeOrderNo(), a.attemptNo()).status());
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> charge(view, "TP-CANCEL-2", null));
        terminalPay.closeUnknown = false;
        assertEquals("CANCELLED", terminal.cancel(TILL, view.storeOrderNo(), a.attemptNo()).status());
        assertEquals("PENDING", charge(view, "TP-CANCEL-3", null).status());

        var paid = sale("POS-TP-CANCEL-PAID");
        var b = charge(paid, "TP-CANCEL-PAID", null);
        terminalPay.pay(b.attemptNo(), 1000);
        assertCode(ErrorCode.STORE_ORDER_STATE_INVALID, () -> terminal.cancel(TILL, paid.storeOrderNo(), b.attemptNo()));
        assertEquals("SUCCEEDED|", attemptStatus(b.attemptNo()));
        assertEquals("PAID", orders.get(CLERK, paid.storeOrderNo()).status());
    }

    @Test
    void terminalReconcileExpiresClosedAttemptsAndLeavesFreshOnes() {
        var view = sale("POS-TP-RECON");
        var a = charge(view, "TP-RECON", null);
        assertEquals(0, terminal.reconcile(50).done(), "60 秒宽限期内不扫");
        age(a.attemptNo());
        terminalPay.expire(a.attemptNo());
        assertFalse(terminalPay.refreshed.contains(a.attemptNo()), "过期推送不带 refresh");
        assertTrue(terminal.reconcile(50).done() >= 1);
        assertTrue(terminalPay.refreshed.contains(a.attemptNo()), "补偿对账让支付服务先补查渠道（AS-5）");
        assertEquals("EXPIRED|", attemptStatus(a.attemptNo()));
        assertFalse(terminal.hasActive(view.storeOrderNo()));
    }

    /** 补查任务的结果：真的没查成要报失败，还在等顾客刷卡、等渠道退完的不算 */
    private ai.neargo.job.api.JobResult reconJob() {
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<net.javacrumbs.shedlock.core.LockingTaskExecutor> noLock =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        return new ai.neargo.shop.paybridge.StoreTerminalPaymentReconcileJob(
                new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds), noLock, 200, 30, false).run(null);
    }

    private void assertRecon(ai.neargo.job.api.JobStatus status, String detail) {
        var result = reconJob();
        assertEquals(detail, result.detail());
        assertEquals(status, result.status());
    }

    @Test
    void reconJobReportsPaymentsItCouldNotQueryAndStillSettlesTheOthers() {
        var broken = charge(sale("POS-TP-JOB-1"), "TP-JOB-1", null);
        var paid = charge(sale("POS-TP-JOB-2"), "TP-JOB-2", null);
        var waiting = charge(sale("POS-TP-JOB-3"), "TP-JOB-3", null);
        for (var a : List.of(broken, paid, waiting)) age(a.attemptNo());
        terminalPay.pay(paid.attemptNo(), 1000);
        terminalPay.queryFails = broken.attemptNo();

        assertRecon(ai.neargo.job.api.JobStatus.FAILED, "本次收尾 1 笔，1 笔没处理成，下一轮再试");
        assertEquals("SUCCEEDED|", attemptStatus(paid.attemptNo()));

        terminalPay.queryFails = null;
        assertRecon(ai.neargo.job.api.JobStatus.SUCCESS, "本次收尾 0 笔");

        // 两笔收尾掉，不占后面用例的批次名额
        for (var a : List.of(broken, waiting)) {
            age(a.attemptNo());
            terminalPay.expire(a.attemptNo());
        }
        assertRecon(ai.neargo.job.api.JobStatus.SUCCESS, "本次收尾 2 笔");
    }

    @Test
    void reconJobReportsTerminalRefundsItCouldNotQuery() {
        var a = paidCharge("POS-TR-JOB");
        var r = refund(REFUNDER, a, "TR-JOB-1", 400, null);
        backdate(r.refundAttemptNo(), 60);
        refundPay.queryFails = BizException.of(ErrorCode.PAY_CHANNEL_UNAVAILABLE);
        assertRecon(ai.neargo.job.api.JobStatus.FAILED, "本次收尾 0 笔，1 笔没处理成，下一轮再试");
        assertEquals("PREPARED|", refundStatus(r.refundAttemptNo()));

        refundPay.queryFails = null;
        refundPay.remote.put(r.refundNo(), new StoreTerminalRefundPort.Status(r.refundNo(), "PROCESSING"));
        assertRecon(ai.neargo.job.api.JobStatus.SUCCESS, "本次收尾 0 笔");
    }

    @Test
    void reconJobReportsStoreRefundsItCouldNotQuery() {
        var view = sale("POS-RF-JOB");
        assertTrue(settlements.attachCollection(collection("PYO-RF-JOB", "S1", view.storeOrderNo(), "TWD", 1000)));
        var r = refund(view, 400L, "RF-JOB-00001");
        collectionRefunds.fails = new IllegalStateException("near-pay 不可达");
        refundDue(r.refundNo());
        assertRecon(ai.neargo.job.api.JobStatus.FAILED, "本次收尾 0 笔，1 笔没处理成，下一轮再试");

        collectionRefunds.fails = null;
        refundDue(r.refundNo());
        assertRecon(ai.neargo.job.api.JobStatus.SUCCESS, "本次收尾 0 笔");

        collectionRefunds.status = "SUCCEEDED";
        refundDue(r.refundNo());
        assertRecon(ai.neargo.job.api.JobStatus.SUCCESS, "本次收尾 1 笔");
    }

    private String expired(StoreSaleView view, String key) {
        var a = charge(view, key, null);
        age(a.attemptNo());
        terminalPay.expire(a.attemptNo());
        terminal.reconcile(50);
        assertEquals("EXPIRED|", attemptStatus(a.attemptNo()));
        return a.attemptNo();
    }

    /** M6：过期的那笔晚到账且金额不符，同单正有新的一笔在收 —— 记成异常，两笔互不影响；异常没处理完不许再发起 */
    @Test
    void latePaymentOnAnExpiredAttemptIsRecordedWhileAnotherIsWaiting() {
        var view = sale("POS-M6-A");
        String late = expired(view, "M6-A1");
        var waiting = charge(view, "M6-A2", null);
        terminalPay.pay(late, 900);
        assertEquals(Outcome.EXCEPTION, terminal.apply(late, "EV-M6-A"));
        assertEquals("EXCEPTION|AMOUNT_MISMATCH", attemptStatus(late));
        assertEquals(900L, jdbc.queryForObject("SELECT paid_minor FROM ord_terminal_payment WHERE attempt_no=?", Long.class, late));
        assertEquals("PENDING|", attemptStatus(waiting.attemptNo()), "正在收的那笔不受影响");
        assertTrue(terminalRefunds.exceptions(null, 200).stream().anyMatch(e -> e.attemptNo().equals(late)), "运营端看得到");

        terminalPay.pay(waiting.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(waiting.attemptNo(), "EV-M6-B"));
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
    }

    /** M6：两笔过期的都晚到账（第三笔已付清）—— 各记一笔异常，都能退 */
    @Test
    void twoLatePaymentsOnTheSameOrderAreBothRecorded() {
        var view = sale("POS-M6-B");
        String first = expired(view, "M6-B1"), second = expired(view, "M6-B2");
        var third = charge(view, "M6-B3", null);
        terminalPay.pay(third.attemptNo(), 1000);
        terminal.apply(third.attemptNo(), "EV-M6-3");
        for (String late : List.of(first, second)) {
            terminalPay.pay(late, 1000);
            assertEquals(Outcome.EXCEPTION, terminal.apply(late, "EV-" + late));
            assertEquals("EXCEPTION|OVERPAID", attemptStatus(late));
        }
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE store_order_no=? AND amount_minor>0",
                Integer.class, view.storeOrderNo()));
    }

    /** M6：有异常收款没处理完，刷卡、出码都不许再发起；在收的还能作废 */
    @Test
    void anOpenExceptionStillBlocksNewCollections() {
        var view = sale("POS-M6-C");
        String late = expired(view, "M6-C1");
        assertFalse(collect(view, "SOCM6C00000000000000000000000001", "QR").replayed());
        collected("SOCM6C00000000000000000000000001");
        terminalPay.pay(late, 900);
        assertEquals(Outcome.EXCEPTION, terminal.apply(late, "EV-M6-C"));
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> collect(view, "SOCM6C00000000000000000000000002", "QR"));
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> charge(view, "M6-C2", null));
        assertEquals("PENDING|", attemptStatus("SOCM6C00000000000000000000000001"));
    }

    // ------------------------------------------------------------------ ADR-071 收款码 / 付款链接进收款尝试表（M6a）

    private ai.neargo.shop.trade.service.CollectionAttempts.Begun collect(StoreSaleView view, String no, String presentAs) {
        return collectionAttempts.begin("E1", "S1", view.storeOrderNo(), presentAs, no, 1000, "TWD",
                Instant.now().plusSeconds(600), "U1");
    }

    private void collected(String no) {
        collectionAttempts.created(no, "PYO-" + no, Instant.now().plusSeconds(300));
        collectionStatuses.byPayOrder.put("PYO-" + no,
                new ai.neargo.shop.spi.pay.CollectionStatusPort.Status("PENDING", null));
    }

    @Test
    void h5CardUsesOriginalRefundRoute() {
        var web = sale("POS-WEB-CARD");
        String id = "SOCWEBCARD0000000000000000000001";
        collect(web, id, "QR");
        collected(id);
        assertTrue(settlements.attachCollection(new PaidCollection("PYO-" + id, "S1", web.storeOrderNo(),
                "TWD", 1000, "NEWEBPAY", "CARD", "SHOW_QR")));
        var online = salePayments(web.storeOrderNo()).getFirst();
        assertEquals(List.of("CARD", "COLLECT_QR", "ORIGINAL"),
                List.of(online.paymentMethod(), online.payEntry(), online.refundRoute()));
    }

    /** AC14、AC16：收款码记进同一张表、与终端收款双向互斥；终端发起时自动作废待付的收款码（Q2） */
    @Test
    void collectionCodesShareTheAttemptTableAndExcludeTerminalPayments() {
        var view = sale("POS-COL-MUTEX");
        assertFalse(collect(view, "SOCMUTEX000000000000000000000001", "QR").replayed());
        assertTrue(collect(view, "SOCMUTEX000000000000000000000001", "QR").replayed(), "同一请求键重放回同一行");
        collected("SOCMUTEX000000000000000000000001");
        assertEquals(List.of("COLLECT_QR", "QR", "PENDING"), jdbc.queryForList("SELECT entry, present_as, status FROM "
                + "ord_terminal_payment WHERE attempt_no='SOCMUTEX000000000000000000000001' AND terminal_no IS NULL")
                .stream().flatMap(r -> r.values().stream()).toList());
        assertTrue(terminal.hasActive(view.storeOrderNo()), "收款码也占着子单");

        // 作废不了（顾客可能正在付）：终端不发起，收款码照旧待付
        collectionStatuses.voidable = false;
        assertCode(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS, () -> charge(view, "TP-COL-MUTEX-1", null));
        assertEquals("PENDING|", attemptStatus("SOCMUTEX000000000000000000000001"));

        // 作废成功：收款码 CANCELLED，终端收款照常建
        collectionStatuses.voidable = true;
        var card = charge(view, "TP-COL-MUTEX-2", null);
        assertEquals("PENDING", card.status());
        assertEquals("TERMINAL_READER", card.entry());
        assertEquals("CANCELLED|", attemptStatus("SOCMUTEX000000000000000000000001"));

        // 反过来：终端收款进行中不能出码
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS,
                () -> collect(view, "SOCMUTEX000000000000000000000002", "LINK"));
        assertEquals(List.of("COLLECT_QR", "TERMINAL_READER"), terminal.list(TILL, view.storeOrderNo()).stream()
                .map(StoreTerminalPaymentService.AttemptView::entry).sorted().toList());
    }

    /** AC15：换码时旧码 REPLACED；near-pay 拒绝（旧码已发往渠道）就改回待付 */
    @Test
    void replacingACodeRetiresTheOldOneAndARefusalPutsItBack() {
        var view = sale("POS-COL-REPLACE");
        collect(view, "SOCREPL0000000000000000000000001", "QR");
        collected("SOCREPL0000000000000000000000001");
        var second = collect(view, "SOCREPL0000000000000000000000002", "QR");
        assertEquals("SOCREPL0000000000000000000000001", second.replaced());
        assertEquals("REPLACED|", attemptStatus("SOCREPL0000000000000000000000001"));

        collectionAttempts.rejected(second, "PAY_ORDER_STATE");
        assertEquals("FAILED|PAY_ORDER_STATE", attemptStatus("SOCREPL0000000000000000000000002"));
        assertEquals("PENDING|", attemptStatus("SOCREPL0000000000000000000000001"));

        var third = collect(view, "SOCREPL0000000000000000000000003", "LINK");
        collected("SOCREPL0000000000000000000000003");
        assertEquals("PENDING|", attemptStatus(third.attemptNo()));
        assertEquals("REPLACED|", attemptStatus("SOCREPL0000000000000000000000001"));
    }

    /** 清单 A5：收现金前先撤回待付的收款码 / 链接；撤不掉、或支付服务不可达就不收，现金一行也不记 */
    @Test
    void cashRevokesAnOpenCollectionFirstAndIsRefusedWhileTheCustomerMayBePaying() {
        for (String presentAs : List.of("QR", "LINK")) {
            String no = "A5-" + presentAs;
            var view = sale("POS-" + no);
            collect(view, no, presentAs);
            collected(no);
            collectionStatuses.voidable = false;
            assertCode(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS, () -> pay(view, 1000));
            assertEquals("PENDING|", attemptStatus(no));
            assertEquals(0, count("SELECT COUNT(*) FROM ord_payment WHERE store_order_no='" + view.storeOrderNo() + "'"));

            collectionStatuses.voidable = true;
            pay(view, 1000);
            assertEquals("CANCELLED|", attemptStatus(no), "旧码已作废");
            assertEquals("COMPLETED|0", orderState(view));
        }
    }

    /** 清单 A5：支付服务不可达，作废结果不明：不收现金 */
    @Test
    void cashIsRefusedWhenThePayServiceCannotRevokeTheCode() {
        var view = sale("POS-A5-DOWN");
        collect(view, "A5-DOWN", "QR");
        collected("A5-DOWN");
        collectionStatuses.unreachable = true;
        assertCode(ErrorCode.STORE_ORDER_COLLECTION_IN_PROGRESS, () -> pay(view, 1000));
        assertEquals(0, count("SELECT COUNT(*) FROM ord_payment WHERE store_order_no='" + view.storeOrderNo() + "'"));
    }

    /** 清单 A5：先收一部分现金，尾款照样能出码；再收现金时尾款的码先作废 */
    @Test
    void theRestOfAPartlyCashPaidOrderCanStillBeCollected() {
        var view = sale("POS-A5-SPLIT");
        pay(view, 400);
        collectionAttempts.begin("E1", "S1", view.storeOrderNo(), "QR", "A5-SPLIT", 600, "TWD",
                Instant.now().plusSeconds(600), "U1");
        collected("A5-SPLIT");
        pay(view, 600);
        assertEquals("CANCELLED|", attemptStatus("A5-SPLIT"));
        assertEquals("COMPLETED|0", orderState(view));
    }

    /** 清单 A5：终端刷卡进行中不收现金，也不去撤终端那一笔 */
    @Test
    void cashIsStillRefusedWhileATerminalPaymentIsActive() {
        var view = sale("POS-A5-CARD");
        var card = charge(view, "TP-A5-CARD", null);
        assertCode(ErrorCode.STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS, () -> pay(view, 1000));
        assertEquals("PENDING|", attemptStatus(card.attemptNo()));
    }

    /** AC17：收款码已付但推送丢了，合并后的对账任务按尝试表入账；作废、过期的收尾放开子单 */
    @Test
    void theMergedReconcileSettlesCollectionCodes() {
        var paidView = sale("POS-COL-RECON-PAID");
        collect(paidView, "SOCRECON000000000000000000000001", "QR");
        collected("SOCRECON000000000000000000000001");
        collectionStatuses.byPayOrder.put("PYO-SOCRECON000000000000000000000001",
                new ai.neargo.shop.spi.pay.CollectionStatusPort.Status("PAID",
                        new ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection(
                                "PYO-SOCRECON000000000000000000000001", "S1", paidView.storeOrderNo(), "TWD", 1000,
                                "LINEPAY", "LINE_PAY", "SHOW_QR")));
        var expiredView = sale("POS-COL-RECON-EXP");
        collect(expiredView, "SOCRECON000000000000000000000002", "LINK");
        collected("SOCRECON000000000000000000000002");
        collectionStatuses.byPayOrder.put("PYO-SOCRECON000000000000000000000002",
                new ai.neargo.shop.spi.pay.CollectionStatusPort.Status("EXPIRED", null));

        assertEquals(0, collectionAttempts.reconcile(50).done(), "60 秒宽限期内不扫");
        age("SOCRECON000000000000000000000001");
        age("SOCRECON000000000000000000000002");
        assertTrue(terminal.reconcile(200).done() >= 2, "终端收款的对账任务一并收尾收款码");
        assertEquals("SUCCEEDED|", attemptStatus("SOCRECON000000000000000000000001"));
        assertEquals(1, count("SELECT COUNT(*) FROM ord_payment WHERE pay_order_no='PYO-SOCRECON000000000000000000000001'"));
        assertEquals("LINE_PAY", jdbc.queryForObject("SELECT payment_method FROM ord_terminal_payment WHERE "
                + "attempt_no='SOCRECON000000000000000000000001'", String.class));
        assertEquals("EXPIRED|", attemptStatus("SOCRECON000000000000000000000002"));
        assertFalse(terminal.hasActive(expiredView.storeOrderNo()));
        // 终端收款的推送、回查不碰收款码行
        assertEquals(Outcome.IGNORED, terminal.apply("SOCRECON000000000000000000000002", null));
    }

    /** 出一张整单收款码，支付服务那边说它是 {@code state} */
    private String code(StoreSaleView view, String no, String state) {
        collect(view, no, "QR");
        collected(no);
        collectionStatuses.byPayOrder.put("PYO-" + no, new CollectionStatusPort.Status(state, null));
        return no;
    }

    /** 顾客其实付成了，而推送没有送到 */
    private void paidWithoutPush(StoreSaleView view, String no) {
        collectionStatuses.byPayOrder.put("PYO-" + no, new CollectionStatusPort.Status("PAID", new PaidCollection(
                "PYO-" + no, "S1", view.storeOrderNo(), "TWD", 1000, "LINEPAY", "LINE_PAY", "SHOW_QR")));
    }

    /** 码在这么久以前了结，上次查它是 {@code checked} 分钟以前 */
    private void ended(String no, int endedMinutes, int checkedMinutes) {
        var now = java.time.LocalDateTime.now();
        jdbc.update("UPDATE ord_terminal_payment SET created_at=?,settled_at=?,updated_at=? WHERE attempt_no=?",
                now.minusMinutes(endedMinutes + 10), now.minusMinutes(endedMinutes), now.minusMinutes(checkedMinutes), no);
    }

    private List<String> abnormal(StoreSaleView view) {
        return jdbc.queryForList("SELECT CONCAT(pay_order_no,'|',amount_minor,'|',IFNULL(exception_reason,''))"
                + " FROM ord_payment WHERE store_order_no=? AND source='STORE_COLLECT' ORDER BY id", String.class,
                view.storeOrderNo());
    }

    /** X77：码过期后店员收了现金，之后这张码又付成、推送丢了 —— 对账再查到，记成重复收款，只记一次 */
    @Test
    void anExpiredCodePaidAfterCashWasTakenIsFoundWithoutAPush() {
        var view = sale("POS-X77-EXP");
        String no = code(view, "SOCX77EXP", "EXPIRED");
        age(no);
        terminal.reconcile(200);
        assertEquals("EXPIRED|", attemptStatus(no));
        pay(view, 1000);
        assertEquals("COMPLETED|0", orderState(view));

        paidWithoutPush(view, no);
        ended(no, 5, 5);
        terminal.reconcile(200);

        assertEquals(List.of("PYO-" + no + "|1000|DUPLICATE"), abnormal(view));
        assertEquals("SUCCEEDED|", attemptStatus(no));
        ended(no, 90, 90);
        terminal.reconcile(200);
        assertEquals(1, abnormal(view).size(), "只记一次");
        assertEquals("COMPLETED|0", orderState(view));
    }

    /** X77：渠道还没结果时作废，支付服务回 EXPIRED，这里记成已作废；之后付成的同样要查到。订单还没收钱的就直接付清 */
    @Test
    void aRevokedCodeThatWasPaidAnywayIsFoundWithoutAPush() {
        var cash = sale("POS-X77-CXL");
        String revoked = code(cash, "SOCX77CXL", "PENDING");
        pay(cash, 1000);
        assertEquals("CANCELLED|", attemptStatus(revoked), "收现金时撤回了码");
        var unpaid = sale("POS-X77-OPEN");
        String only = code(unpaid, "SOCX77OPEN", "EXPIRED");
        age(only);
        terminal.reconcile(200);

        paidWithoutPush(cash, revoked);
        paidWithoutPush(unpaid, only);
        ended(revoked, 5, 5);
        ended(only, 5, 5);
        terminal.reconcile(200);

        assertEquals(List.of("PYO-" + revoked + "|1000|DUPLICATE"), abnormal(cash));
        assertEquals(List.of("PYO-" + only + "|1000|"), abnormal(unpaid), "正常收款，不算异常");
        assertEquals("COMPLETED|0", orderState(unpaid));
    }

    /** X77：越查越稀，最多隔一小时；了结超过一天的、推送已经入账的不再问支付服务 */
    @Test
    void endedCodesAreAskedAboutLessAndLessOften() {
        var none = List.<String>of();
        var view = sale("POS-X77-PACE");
        String no = code(view, "SOCX77PACE", "EXPIRED");
        age(no);
        terminal.reconcile(200);

        assertEquals(none, askedAbout(no), "刚了结的先不查");
        ended(no, 10, 4);
        assertEquals(none, askedAbout(no), "了结 6 分钟时查过，才过 4 分钟");
        ended(no, 10, 6);
        assertEquals(List.of("PYO-" + no), askedAbout(no), "了结 4 分钟时查过，已过 6 分钟");
        assertEquals(none, askedAbout(no), "查过就记下，下一轮不重复问");
        ended(no, 600, 59);
        assertEquals(none, askedAbout(no));
        ended(no, 600, 61);
        assertEquals(List.of("PYO-" + no), askedAbout(no), "最多隔一小时");
        ended(no, 25 * 60, 120);
        assertEquals(none, askedAbout(no), "了结超过一天");

        ended(no, 10, 6);
        collectionStatuses.unreachable = true;
        assertEquals(List.of("PYO-" + no), askedAbout(no));
        collectionStatuses.unreachable = false;
        assertEquals(none, askedAbout(no), "没问成的也等下一次，不会每轮都撞");
        assertEquals("EXPIRED|", attemptStatus(no));

        assertTrue(settlements.attachCollection(new PaidCollection("PYO-" + no, "S1", view.storeOrderNo(), "TWD", 1000,
                "LINEPAY", "LINE_PAY", "SHOW_QR")));
        ended(no, 10, 6);
        assertEquals(none, askedAbout(no), "推送已经入账");
    }

    private List<String> askedAbout(String no) {
        collectionStatuses.asked.clear();
        terminal.reconcile(200);
        return collectionStatuses.asked.stream().filter(("PYO-" + no)::equals).toList();
    }

    @Test
    void terminalCancelOfAnAttemptNearPayNeverGotIsReleasedAfterTheCreateGrace() {
        // 建单超时（UNKNOWN，没有支付单号），near-pay 那边其实没有这张单
        var view = sale("POS-TP-CX-UNKNOWN");
        terminalPay.createFails = new IllegalStateException("read timeout");
        var a = charge(view, "TP-CX-UNKNOWN", null);
        terminalPay.createFails = null;
        terminalPay.byAttempt.remove(a.attemptNo());
        assertEquals("UNKNOWN", a.status());
        // 宽限期内撤回：查无此单也先不放（建单可能还在路上），停在 CLOSING
        assertEquals("CLOSING", terminal.cancel(TILL, view.storeOrderNo(), a.attemptNo()).status());
        assertTrue(terminal.hasActive(view.storeOrderNo()));
        assertEquals(Outcome.PENDING, terminal.apply(a.attemptNo(), null));
        // 过了建单宽限期（2 分钟）：补偿任务回查仍查无此单 → CANCELLED，释放子单
        age(a.attemptNo());
        assertEquals(1, terminal.reconcile(200).done());
        assertEquals("CANCELLED|NOT_CREATED", attemptStatus(a.attemptNo()));
        assertFalse(terminal.hasActive(view.storeOrderNo()));
        assertEquals("PENDING", charge(view, "TP-CX-UNKNOWN-2", null).status());

        // CREATING 行（进程在建单前崩了）过了宽限期再撤回：直接 CANCELLED
        var crashed = sale("POS-TP-CX-CREATING");
        var b = charge(crashed, "TP-CX-CREATING", null);
        jdbc.update("UPDATE ord_terminal_payment SET status='CREATING',pay_order_no=NULL WHERE attempt_no=?", b.attemptNo());
        terminalPay.byAttempt.remove(b.attemptNo());
        age(b.attemptNo());
        assertEquals("CANCELLED", terminal.cancel(TILL, crashed.storeOrderNo(), b.attemptNo()).status());
        assertFalse(terminal.hasActive(crashed.storeOrderNo()));
    }

    @Test
    void terminalCancelRejectedByNearPayGoesBackInsteadOfStickingInClosing() {
        var view = sale("POS-TP-CX-REJECT");
        var a = charge(view, "TP-CX-REJECT", null);
        terminalPay.closeFails = BizException.of(ErrorCode.PAY_FORBIDDEN);
        assertCode(ErrorCode.PAY_FORBIDDEN, () -> terminal.cancel(TILL, view.storeOrderNo(), a.attemptNo()));
        assertEquals("PENDING|", attemptStatus(a.attemptNo()), "退回原状态，不停在 CLOSING");
        // 不可达（非业务拒绝）才停在 CLOSING，交补偿任务
        terminalPay.closeFails = new IllegalStateException("connect timeout");
        assertEquals("CLOSING", terminal.cancel(TILL, view.storeOrderNo(), a.attemptNo()).status());
        terminalPay.closeFails = null;
        age(a.attemptNo());
        assertEquals(1, terminal.reconcile(200).done(), "补偿任务回查到单还开着：补一次关单");
        assertEquals("CANCELLED|", attemptStatus(a.attemptNo()));
    }

    @Test
    void terminalCancelThatTurnsOutPaidSettlesEvenFromClosing() {
        var view = sale("POS-TP-CX-PAID");
        var a = charge(view, "TP-CX-PAID", null);
        terminalPay.closeUnknown = true;
        assertEquals("CLOSING", terminal.cancel(TILL, view.storeOrderNo(), a.attemptNo()).status());
        terminalPay.closeUnknown = false;
        terminalPay.pay(a.attemptNo(), 1000);
        age(a.attemptNo());
        assertEquals(1, terminal.reconcile(200).done());
        assertEquals("SUCCEEDED|", attemptStatus(a.attemptNo()));
        assertEquals("PAID", orders.get(CLERK, view.storeOrderNo()).status());
    }

    @Autowired OfflinePaymentMapper collectionRows;
    @Autowired ai.neargo.shop.trade.mapper.StoreOrderReceiptMapper receiptRows;
    @Autowired OrderStatusLogMapper statusLogs;

    @Test
    void terminalCardFactsComeFromTheQueryAndOnlyFallBackToThePushMarkedAsEvent() {
        long pushedAt = 1_765_400_000_000L;
        var pushed = new StoreTerminalPaymentResultPort.PaidFacts("P3-01", "930412", "visa", "3294", "CONTACTLESS",
                "NW-1", pushedAt);
        // 查单还没返回卡资料：取推送值，来源 EVENT
        var a = sale("POS-TP-CARD-EVENT");
        var ea = charge(a, "TP-CARD-EVENT", null);
        terminalPay.pay(ea.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(ea.attemptNo(), "EV-C1", pushed));
        var view = terminal.get(TILL, a.storeOrderNo(), ea.attemptNo(), false);
        assertEquals(new StoreTerminalPaymentService.CardView("VISA", "3294", "CONTACTLESS"), view.card());
        assertEquals("930412", view.authCode());
        assertEquals(java.time.Instant.ofEpochMilli(pushedAt), view.paidAt());
        assertEquals(0, view.refundedMinor());
        assertEquals("EVENT|**** 3294", jdbc.queryForObject("SELECT CONCAT_WS('|',card_source,card_masked) FROM "
                + "ord_terminal_payment WHERE attempt_no=?", String.class, ea.attemptNo()));
        // 收银小票事实：卡组织 + 末四位
        var rows = collectionRows.collections(a.storeOrderNo());
        assertEquals(1, rows.size());
        assertEquals("VISA **** 3294",
                ai.neargo.shop.trade.service.impl.StoreOrderSettlementServiceImpl.tenderLabel(rows.getFirst()));
        // 小票刷卡行的 tradeNo 取支付单号（P3 review：原先没选 pay_order_no，恒为空）
        assertEquals(ea.payOrderNo(), rows.getFirst().getPayOrderNo());

        // 查单已返回：以回查为准，推送里不同的值不用
        var b = sale("POS-TP-CARD-QUERY");
        var qa = charge(b, "TP-CARD-QUERY", null);
        terminalPay.payWithCard(qa.attemptNo(), 1000, "JCB", "0042", "A1B2C3", pushedAt + 5);
        assertEquals(Outcome.APPLIED, terminal.apply(qa.attemptNo(), "EV-C2", pushed));
        var q = terminal.get(TILL, b.storeOrderNo(), qa.attemptNo(), false);
        assertEquals(new StoreTerminalPaymentService.CardView("JCB", "0042", "CHIP"), q.card());
        assertEquals("A1B2C3", q.authCode());
        assertEquals(java.time.Instant.ofEpochMilli(pushedAt + 5), q.paidAt());
        assertEquals("QUERY", jdbc.queryForObject("SELECT card_source FROM ord_terminal_payment WHERE attempt_no=?",
                String.class, qa.attemptNo()));

        // 推送的末四位不是 4 位数字：不存遮罩（防把卡号写进来）
        var c = sale("POS-TP-CARD-BAD");
        var ba = charge(c, "TP-CARD-BAD", null);
        terminalPay.pay(ba.attemptNo(), 1000);
        terminal.apply(ba.attemptNo(), "EV-C3", new StoreTerminalPaymentResultPort.PaidFacts(null, null, "VISA",
                "4111111111111111", null, null, null));
        assertNull(jdbc.queryForObject("SELECT card_masked FROM ord_terminal_payment WHERE attempt_no=?",
                String.class, ba.attemptNo()));
        assertNull(terminal.get(TILL, c.storeOrderNo(), ba.attemptNo(), false).authCode());
    }

    /** 06 号契约 §7.2–7.3：实际付款方式回查优先、推送补缺，只收四个取值；card 只在刷卡时给；历史刷卡行回 CARD */
    @Test
    void walletPaymentMethodComesFromTheQueryThenThePushAndHistoricCardRowsReadAsCard() {
        // 回查给了 APPLE_PAY：推送里不同的值不用；钱包单没有 card
        var a = sale("POS-WQ-APPLE");
        var wa = wallet(a, "WQ-APPLE");
        terminalPay.payBy(wa.attemptNo(), 1000, "APPLE_PAY");
        assertEquals(Outcome.APPLIED, terminal.apply(wa.attemptNo(), "EV-W1", new StoreTerminalPaymentResultPort
                .PaidFacts("P3-01", null, "VISA", "3294", null, null, null, "GOOGLE_PAY")));
        var v = terminal.get(TILL, a.storeOrderNo(), wa.attemptNo(), false);
        assertEquals("SUCCEEDED", v.status());
        assertEquals("WALLET_QR", v.method());
        assertEquals("APPLE_PAY", v.paymentMethod());
        assertNull(v.card(), "钱包单不给 card");
        assertEquals("PAID", orders.get(CLERK, a.storeOrderNo()).status());

        // 回查还没给：取推送的 CARD_WEB
        var b = sale("POS-WQ-WEB");
        var wb = wallet(b, "WQ-WEB");
        terminalPay.pay(wb.attemptNo(), 1000);
        terminal.apply(wb.attemptNo(), "EV-W2", new StoreTerminalPaymentResultPort.PaidFacts(null, null, null, null,
                null, null, null, "card_web"));
        assertEquals("CARD_WEB", terminal.get(TILL, b.storeOrderNo(), wb.attemptNo(), false).paymentMethod());

        // 不认识的取值不落库（TWQR 自扫码篇 AS-4 起是认得的方式，这里换一个真不认识的）
        var c = sale("POS-WQ-ODD");
        var wc = wallet(c, "WQ-ODD");
        terminalPay.payBy(wc.attemptNo(), 1000, "BITCOIN");
        terminal.apply(wc.attemptNo(), "EV-W3", null);
        assertNull(jdbc.queryForObject("SELECT payment_method FROM ord_terminal_payment WHERE attempt_no=?",
                String.class, wc.attemptNo()));
        assertNull(terminal.get(TILL, c.storeOrderNo(), wc.attemptNo(), false).paymentMethod());

        // 刷卡单：回查给 CARD 时落库；历史行没存时视图也回 CARD，card 照给
        var d = sale("POS-WQ-CARD");
        var cd = charge(d, "WQ-CARD-PAID", null);
        terminalPay.payWithCard(cd.attemptNo(), 1000, "VISA", "4242", "A1", 1_765_400_000_000L);
        terminal.apply(cd.attemptNo(), "EV-W4", null);
        assertNull(jdbc.queryForObject("SELECT payment_method FROM ord_terminal_payment WHERE attempt_no=?",
                String.class, cd.attemptNo()), "旧查单没给付款方式");
        var cv = terminal.get(TILL, d.storeOrderNo(), cd.attemptNo(), false);
        assertEquals("CARD", cv.paymentMethod());
        assertEquals(new StoreTerminalPaymentService.CardView("VISA", "4242", "CHIP"), cv.card());
        assertNull(charge(sale("POS-WQ-PENDING"), "WQ-PENDING", null).paymentMethod(), "未付没有付款方式");
    }

    // ------------------------------------------------------------------ S-8 关单 / 退款推送（契约 §3.2）

    @Test
    void terminalClosedEventReleasesOnlyAfterTheQueryConfirmsAndIsIdempotent() {
        var view = sale("POS-TP-EV-CLOSED");
        var a = charge(view, "TP-EV-CLOSED", null);
        assertEquals(Outcome.PENDING, terminal.closed(a.attemptNo(), "PAYMENT_CLOSED|PYO|1"), "回查仍开着：不放");
        assertTrue(terminal.hasActive(view.storeOrderNo()));
        terminalPay.expire(a.attemptNo());
        assertEquals(Outcome.APPLIED, terminal.closed(a.attemptNo(), "PAYMENT_CLOSED|PYO|1"));
        assertEquals("EXPIRED|", attemptStatus(a.attemptNo()));
        assertFalse(terminal.hasActive(view.storeOrderNo()));
        assertEquals(Outcome.DUPLICATE, terminal.closed(a.attemptNo(), "PAYMENT_CLOSED|PYO|1"), "重复事件");
        assertEquals(Outcome.IGNORED, terminal.closed("TPA-NO-SUCH", "PAYMENT_CLOSED|X|1"));
    }

    // ------------------------------------------------------------------ 终端退款申请（TDD-POS统一登录与角色权限 S-7）

    static final StoreTerminalRefundService.Scope REFUNDER = new StoreTerminalRefundService.Scope("E1", "S1", "MA-MGR", true);
    static final StoreTerminalRefundService.Scope CASHIER = new StoreTerminalRefundService.Scope("E1", "S1", "MA-CLK", false);

    /** 收成功一笔 1000 的终端收款 */
    private StoreTerminalPaymentService.AttemptView paidCharge(String clientNo) {
        var view = sale(clientNo);
        var a = charge(view, "TP-" + clientNo, null);
        terminalPay.pay(a.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-" + clientNo));
        return terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false);
    }

    private StoreTerminalRefundService.RefundView refund(StoreTerminalRefundService.Scope scope,
            StoreTerminalPaymentService.AttemptView a, String key, long amount, String grantNo) {
        return terminalRefunds.create(scope, a.storeOrderNo(),
                new StoreTerminalRefundService.CreateCmd(key, a.payOrderNo(), amount, "AUTO", "退货", grantNo));
    }

    private String refundStatus(String attemptNo) {
        return jdbc.queryForObject("SELECT CONCAT_WS('|',status,IFNULL(fail_code,'')) FROM ord_terminal_refund "
                + "WHERE refund_attempt_no=?", String.class, attemptNo);
    }

    private void backdate(String attemptNo, int minutes) {
        // 按 JVM 时钟（服务比较用的那个），不用库的 NOW()：测试库是 UTC，JVM 可能不是
        var at = java.time.LocalDateTime.now().minusMinutes(minutes);
        jdbc.update("UPDATE ord_terminal_refund SET created_at=?, updated_at=?,"
                + " expire_at=IF(expire_at IS NULL,NULL,?) WHERE refund_attempt_no=?", at, at, at, attemptNo);
    }

    @Test
    void terminalRefundIsPreparedOncePerKeyWithinTheRefundableAmountAndFollowsTheRefundEvent() {
        var a = paidCharge("POS-TR-PREP");
        var r = refund(REFUNDER, a, "TR-1", 400, null);
        assertEquals("PREPARED", r.status());
        assertEquals("RF-" + r.refundAttemptNo(), r.refundNo());
        assertEquals(r.refundNo(), r.requestNo());
        assertEquals("REFUND", r.kind());
        assertEquals(Boolean.TRUE, r.needCard());
        assertEquals(400, r.amountMinor());
        assertNotNull(r.expireAt());
        assertEquals("MA-MGR", r.operatorNo());
        assertNull(r.approverNo(), "自己有退款权限：没有审批人");
        var sent = refundPay.prepares.getFirst();
        assertEquals(List.of(a.payOrderNo(), "AUTO", "MA-MGR", r.refundAttemptNo()),
                List.of(sent.payOrderNo(), sent.kind(), sent.operatorNo(), sent.outRefundNo()));
        assertNull(sent.approverNo());

        // 同 key 重放：原尝试、不再预建；同 key 不同请求：冲突
        var again = refund(REFUNDER, a, "TR-1", 400, null);
        assertTrue(again.replayed());
        assertEquals(r.refundAttemptNo(), again.refundAttemptNo());
        assertEquals(1, refundPay.prepares.size());
        assertCode(ErrorCode.CONFLICT, () -> refund(REFUNDER, a, "TR-1", 300, null));

        // 可退额 = 实收 1000 − 已退 0 − 未了结 400
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(REFUNDER, a, "TR-2", 700, null));
        var second = refund(REFUNDER, a, "TR-3", 600, null);
        assertEquals("PREPARED", second.status());
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(REFUNDER, a, "TR-4", 100, null));

        // 不是本单的支付单 / 没收成功的那笔
        assertCode(ErrorCode.NOT_FOUND, () -> terminalRefunds.create(REFUNDER, a.storeOrderNo(),
                new StoreTerminalRefundService.CreateCmd("TR-5", "PYO-OTHER", 100, "AUTO", null, null)));
        var unpaidView = sale("POS-TR-UNPAID");
        var unpaid = charge(unpaidView, "TP-TR-UNPAID", null);
        assertCode(ErrorCode.PAY_ORDER_STATE, () -> refund(REFUNDER, unpaid, "TR-6", 100, null));

        // REFUND_SUCCEEDED 经结果端口入账后，按退款单号跟上；运营端发起的退款（不在本表）不受影响
        var results = new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds);
        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 400L);
        assertEquals(Outcome.APPLIED, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + r.refundNo() + "|1",
                refundFacts(a, r.refundNo(), 400, 400)));
        assertEquals("SUCCEEDED|", refundStatus(r.refundAttemptNo()));
        assertEquals("PREPARED|", refundStatus(second.refundAttemptNo()));
        assertEquals("SUCCEEDED", terminalRefunds.get(REFUNDER, a.storeOrderNo(), r.refundAttemptNo(), true).status());
        // 已退 400 + 未了结 600 = 实收：再申请仍超额
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(REFUNDER, a, "TR-7", 100, null));
        assertCode(ErrorCode.NOT_FOUND, () -> terminalRefunds.get(REFUNDER, unpaidView.storeOrderNo(), r.refundAttemptNo(), false));
    }

    @Test
    void terminalRefundWithoutThePermissionNeedsASingleUseManagerGrant() {
        var a = paidCharge("POS-TR-GRANT");
        var e = assertThrows(BizException.class, () -> refund(CASHIER, a, "TRG-1", 300, null));
        assertEquals(ErrorCode.BIZ_ROLE_FORBIDDEN, e.errorCode());
        assertEquals(0, refundPay.prepares.size());
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ord_terminal_refund WHERE store_order_no=?", Long.class,
                a.storeOrderNo()));

        grants.byNo.put("MGA-1", "MA-MGR");
        var r = refund(CASHIER, a, "TRG-2", 300, "MGA-1");
        assertEquals("PREPARED", r.status());
        assertEquals("MA-CLK", r.operatorNo());
        assertEquals("MA-MGR", r.approverNo());
        assertEquals(List.of("E1|S1|MGA-1|" + BizPerms.PAY_REFUND + "|MA-CLK|TRA"), grants.consumed);
        assertEquals("MA-MGR", refundPay.prepares.getFirst().approverNo());
        assertEquals("MGA-1", jdbc.queryForObject("SELECT grant_no FROM ord_terminal_refund WHERE refund_attempt_no=?",
                String.class, r.refundAttemptNo()));

        // 重放不再核销；换个 key 再用同一张授权单：已用过
        assertTrue(refund(CASHIER, a, "TRG-2", 300, "MGA-1").replayed());
        assertEquals(1, grants.consumed.size());
        assertCode(ErrorCode.MANAGER_GRANT_INVALID, () -> refund(CASHIER, a, "TRG-3", 300, "MGA-1"));
        // 超额在核销之前就挡：授权单不白白用掉
        grants.byNo.put("MGA-2", "MA-MGR");
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(CASHIER, a, "TRG-4", 800, "MGA-2"));
        assertTrue(grants.byNo.containsKey("MGA-2"));
    }

    @Test
    void terminalRefundRejectionFailsWhileUnknownIsResentAndPastTheWindowItExpires() {
        var a = paidCharge("POS-TR-RECON");
        // near-pay 明确拒绝：FAILED，不占可退额
        refundPay.reject = BizException.of(ErrorCode.PAY_APP_REFUND_LIMIT);
        assertCode(ErrorCode.PAY_APP_REFUND_LIMIT, () -> refund(REFUNDER, a, "TRR-1", 1000, null));
        String rejected = jdbc.queryForObject("SELECT refund_attempt_no FROM ord_terminal_refund WHERE idem_key='TRR-1'",
                String.class);
        assertEquals("FAILED|PAY_APP_REFUND_LIMIT", refundStatus(rejected));
        refundPay.reject = null;

        // 调用失败：UNKNOWN，刷新时用同一尝试号重发
        refundPay.fails = new IllegalStateException("timeout");
        var unknown = refund(REFUNDER, a, "TRR-2", 300, null);
        assertEquals("UNKNOWN", unknown.status());
        assertNull(unknown.refundNo());
        refundPay.fails = null;
        var resent = terminalRefunds.get(REFUNDER, a.storeOrderNo(), unknown.refundAttemptNo(), true);
        assertEquals("PREPARED", resent.status());
        assertEquals(List.of(unknown.refundAttemptNo(), unknown.refundAttemptNo()),
                refundPay.prepares.stream().skip(1).map(StoreTerminalRefundPort.Prepare::outRefundNo).toList());

        // 补偿：UNKNOWN 重发；过了执行时限、near-pay 给不出状态的置 EXPIRED；还在时限内的不动
        refundPay.fails = new IllegalStateException("timeout");
        var later = refund(REFUNDER, a, "TRR-3", 200, null);
        refundPay.fails = null;
        var fresh = refund(REFUNDER, a, "TRR-4", 100, null);
        backdate(later.refundAttemptNo(), 2);
        backdate(resent.refundAttemptNo(), 2);
        assertEquals(2, terminalRefunds.reconcile(10).done());
        assertEquals("PREPARED|", refundStatus(later.refundAttemptNo()));
        assertEquals("EXPIRED|", refundStatus(resent.refundAttemptNo()));
        assertEquals("PREPARED|", refundStatus(fresh.refundAttemptNo()));
        // 过期释放了 300：可以再申请
        assertEquals("PREPARED", refund(REFUNDER, a, "TRR-5", 300, null).status());

        // near-pay 有状态时以回查为准；过期后再到的成功推送仍改成 SUCCEEDED
        refundPay.remote.put(fresh.refundNo(), new StoreTerminalRefundPort.Status(fresh.refundNo(), "PROCESSING"));
        assertEquals("PROCESSING", terminalRefunds.get(REFUNDER, a.storeOrderNo(), fresh.refundAttemptNo(), true).status());
        refundPay.remote.put(fresh.refundNo(), new StoreTerminalRefundPort.Status(fresh.refundNo(), "REJECTED"));
        assertEquals("FAILED", terminalRefunds.get(REFUNDER, a.storeOrderNo(), fresh.refundAttemptNo(), true).status());
        terminalRefunds.succeeded(resent.refundNo());
        assertEquals("SUCCEEDED|", refundStatus(resent.refundAttemptNo()));
        // 已判 FAILED 的再收到成功推送（入账后才调到这里）：near-pay 改判过了（a4b5fc52，替代 2026-12-14 的约定），改成已退并留痕
        terminalRefunds.succeeded(fresh.refundNo());
        assertEquals("SUCCEEDED|SUCCEEDED_AFTER_FAILURE", refundStatus(fresh.refundAttemptNo()));

        // 预建结果不明超过 30 分钟：按 outRefundNo 查一次定论，不再重发。查不到置 FAILED；查到就补上退款单号跟上
        refundPay.fails = new IllegalStateException("timeout");
        var lost = refund(REFUNDER, a, "TRR-6", 100, null);
        var landed = refund(REFUNDER, a, "TRR-7", 100, null);
        refundPay.fails = null;
        refundPay.remote.put("RF-" + landed.refundAttemptNo(),
                new StoreTerminalRefundPort.Status("RF-" + landed.refundAttemptNo(), "PREPARED"));
        backdate(lost.refundAttemptNo(), 60);
        backdate(landed.refundAttemptNo(), 60);
        int sent = refundPay.prepares.size();
        assertEquals(2, terminalRefunds.reconcile(10).done());
        assertEquals(sent, refundPay.prepares.size(), "超过上限不再重发");
        assertEquals("FAILED|PREPARE_ABANDONED", refundStatus(lost.refundAttemptNo()));
        assertEquals("PREPARED|", refundStatus(landed.refundAttemptNo()));
        terminalRefunds.succeeded("RF-" + landed.refundAttemptNo());
        assertEquals("SUCCEEDED|", refundStatus(landed.refundAttemptNo()));
    }

    /**
     * review A4：事件开关关着（推送不来）时，刷新 / 补偿回查到退款成功也要入账；推送与回查谁先到都只入账一次。
     */
    @Test
    void terminalRefundSucceededByQueryIsBookedOnceWhetherTheQueryOrThePushComesFirst() {
        var a = paidCharge("POS-TR-QBOOK");
        var r = refund(REFUNDER, a, "TRQ-1", 400, null);
        refundPay.remote.put(r.refundNo(), new StoreTerminalRefundPort.Status(r.refundNo(), "SUCCEEDED"));
        // 原支付单回查还没跟上：不入账、本行不动，记 BOOK_PENDING
        assertEquals("PREPARED", terminalRefunds.get(REFUNDER, a.storeOrderNo(), r.refundAttemptNo(), true).status());
        assertEquals("PREPARED|BOOK_PENDING", refundStatus(r.refundAttemptNo()));
        assertEquals(0, terminal.get(TILL, a.storeOrderNo(), a.attemptNo(), false).refundedMinor());
        // 跟上后刷新：入账，订单已退额 400，可退额减少
        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 400L);
        assertEquals("SUCCEEDED", terminalRefunds.get(REFUNDER, a.storeOrderNo(), r.refundAttemptNo(), true).status());
        assertEquals("SUCCEEDED|", refundStatus(r.refundAttemptNo()));
        assertEquals(400, terminal.get(TILL, a.storeOrderNo(), a.attemptNo(), false).refundedMinor());
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(REFUNDER, a, "TRQ-2", 700, null));
        // 之后才到的推送：已入过
        var results = new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds);
        assertEquals(Outcome.DUPLICATE, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + r.refundNo() + "|1",
                refundFacts(a, r.refundNo(), 400, 400)));
        assertEquals(400, terminal.get(TILL, a.storeOrderNo(), a.attemptNo(), false).refundedMinor());

        // 推送先入账、本行还没跟上时补偿回查到成功：DUPLICATE，只改本行；退完子单 REFUNDED
        var rest = refund(REFUNDER, a, "TRQ-3", 600, null);
        terminalPay.refund(a.attemptNo(), "REFUNDED", 1000L);
        assertEquals(Outcome.APPLIED, terminal.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + rest.refundNo() + "|1",
                refundFacts(a, rest.refundNo(), 600, 1000)));
        refundPay.remote.put(rest.refundNo(), new StoreTerminalRefundPort.Status(rest.refundNo(), "SUCCEEDED"));
        backdate(rest.refundAttemptNo(), 40);
        assertEquals(1, terminalRefunds.reconcile(10).done());
        assertEquals("SUCCEEDED|", refundStatus(rest.refundAttemptNo()));
        assertEquals(1000, terminal.get(TILL, a.storeOrderNo(), a.attemptNo(), false).refundedMinor());
        assertEquals(List.of(r.refundNo() + "|-400", rest.refundNo() + "|-600"), jdbc.queryForList(
                "SELECT CONCAT_WS('|',request_key,amount_minor) FROM ord_payment WHERE purpose='REFUND' AND store_order_no="
                        + "(SELECT store_order_no FROM ord_terminal_payment WHERE attempt_no=?) ORDER BY id", String.class,
                a.attemptNo()));
        assertEquals("REFUNDED", jdbc.queryForObject("SELECT s.status FROM ord_store_order s JOIN ord_terminal_payment p "
                + "ON p.store_order_no=s.store_order_no WHERE p.attempt_no=?", String.class, a.attemptNo()));
    }

    /** review B4：预建结果不明、事后查到 PREPARED 的没有执行时限：按 created_at + 30 分钟兜底，之后照常回查、过期 */
    @Test
    void terminalRefundFoundPreparedAfterUnknownGetsAFallbackDeadlineAndExpires() {
        var a = paidCharge("POS-TR-B4");
        refundPay.fails = new IllegalStateException("timeout");
        var u = refund(REFUNDER, a, "TRB4-1", 300, null);
        refundPay.fails = null;
        refundPay.remote.put("RF-" + u.refundAttemptNo(),
                new StoreTerminalRefundPort.Status("RF-" + u.refundAttemptNo(), "PREPARED"));
        backdate(u.refundAttemptNo(), 60);
        assertEquals(1, terminalRefunds.reconcile(10).done());
        assertEquals("PREPARED|", refundStatus(u.refundAttemptNo()));
        assertEquals(1L, jdbc.queryForObject("SELECT COUNT(*) FROM ord_terminal_refund WHERE refund_attempt_no=? "
                + "AND expire_at = DATE_ADD(created_at, INTERVAL 30 MINUTE)", Long.class, u.refundAttemptNo()));
        // 时限已过、near-pay 仍是 PREPARED：下一轮收尾为 EXPIRED，释放可退额
        jdbc.update("UPDATE ord_terminal_refund SET updated_at=? WHERE refund_attempt_no=?",
                java.time.LocalDateTime.now().minusMinutes(5), u.refundAttemptNo());
        assertEquals(1, terminalRefunds.reconcile(10).done());
        assertEquals("EXPIRED|", refundStatus(u.refundAttemptNo()));
        assertEquals("PREPARED", refund(REFUNDER, a, "TRB4-2", 1000, null).status());
    }

    // ------------------------------------------------------------------ 退回异常收款（P3 review B5）

    private StoreTerminalRefundService.RefundView returnOf(StoreTerminalRefundService.Scope scope,
            StoreTerminalPaymentService.AttemptView a, String key, String grantNo) {
        return terminalRefunds.returnException(scope, a.storeOrderNo(), a.attemptNo(),
                new StoreTerminalRefundService.ReturnCmd(key, "核对不过", grantNo));
    }

    private java.util.Optional<StoreTerminalRefundService.ExceptionCase> exceptionCase(String status, String attemptNo) {
        return terminalRefunds.exceptions(status, 200).stream().filter(c -> attemptNo.equals(c.attemptNo())).findFirst();
    }

    /**
     * B5：核对不过（没记进订单）的那笔只能整笔退回：走 near-pay 预建（kind AUTO），成功后尝试置 RETURNED、释放子单；
     * 不写退款流水、不发 SUB_ORDER_REFUNDED、订单状态不动。普通退款不认 EXCEPTION，退回不认已入账的。
     */
    @Test
    void terminalExceptionIsReturnedInFullWithoutTouchingTheOrderAndReleasesTheSubOrder() {
        var view = sale("POS-TRT-MISMATCH");
        var a = charge(view, "TP-TRT-MISMATCH", null);
        terminalPay.pay(a.attemptNo(), 900);
        assertEquals(Outcome.EXCEPTION, terminal.apply(a.attemptNo(), "EV-TRT-M"));
        var ex = exceptionCase("EXCEPTION", a.attemptNo()).orElseThrow();
        assertEquals(List.of("AMOUNT_MISMATCH", "900", "S1"), List.of(ex.failCode(), String.valueOf(ex.paidMinor()),
                ex.storeNo()));
        assertNull(ex.returnStatus());
        // Pocket 按主单号（OD）读本单全部尝试找待退回的那笔：EXCEPTION 在列表里，带支付单号与原因码
        var listed = terminal.list(TILL, view.storeOrderNo()).stream().filter(x -> x.attemptNo().equals(a.attemptNo()))
                .findFirst().orElseThrow();
        assertEquals(List.of("EXCEPTION", "AMOUNT_MISMATCH", a.payOrderNo(), view.storeOrderNo()),
                List.of(listed.status(), listed.failCode(), listed.payOrderNo(), listed.storeOrderNo()));
        assertTrue(view.storeOrderNo().startsWith("OS") && view.storeOrderNo().equals(view.storeOrderNo()));

        // 普通退款只认已入账的；退回只认 EXCEPTION
        assertCode(ErrorCode.PAY_ORDER_STATE, () -> terminalRefunds.create(REFUNDER, a.storeOrderNo(),
                new StoreTerminalRefundService.CreateCmd("TRT-N", a.payOrderNo(), 900, "AUTO", null, null)));
        var ok = paidCharge("POS-TRT-OK");
        assertCode(ErrorCode.PAY_ORDER_STATE, () -> returnOf(REFUNDER, ok, "TRT-OK", null));
        assertCode(ErrorCode.NOT_FOUND, () -> terminalRefunds.returnException(REFUNDER, ok.storeOrderNo(), a.attemptNo(),
                new StoreTerminalRefundService.ReturnCmd("TRT-X", null, null)));

        var r = returnOf(REFUNDER, a, "TRT-1", null);
        assertEquals("PREPARED", r.status());
        assertEquals(900, r.amountMinor());
        var sent = refundPay.prepares.getLast();
        assertEquals(List.of(a.payOrderNo(), "AUTO", "900", r.refundAttemptNo()),
                List.of(sent.payOrderNo(), sent.kind(), String.valueOf(sent.amountMinor()), sent.outRefundNo()));
        assertEquals("RETURN", jdbc.queryForObject("SELECT kind_requested FROM ord_terminal_refund WHERE "
                + "refund_attempt_no=?", String.class, r.refundAttemptNo()));
        // 同 key 重放：原尝试、不再预建；已有一笔在退：再申请超额
        int prepared = refundPay.prepares.size();
        assertTrue(returnOf(REFUNDER, a, "TRT-1", null).replayed());
        assertEquals(prepared, refundPay.prepares.size());
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> returnOf(REFUNDER, a, "TRT-2", null));
        assertEquals(r.refundAttemptNo(), exceptionCase("EXCEPTION", a.attemptNo()).orElseThrow().returnAttemptNo());

        // 部分退款对不上：不处置
        var results = new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds);
        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 500L);
        assertEquals(Outcome.EXCEPTION, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|RP|1",
                refundFacts(a, "RP", 500, 500)));
        assertEquals("EXCEPTION|AMOUNT_MISMATCH", attemptStatus(a.attemptNo()));
        // 整笔退回：near-pay 回查已退完才认
        terminalPay.refund(a.attemptNo(), "REFUNDED", 900L);
        assertEquals(Outcome.APPLIED, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + r.refundNo() + "|1",
                refundFacts(a, r.refundNo(), 900, 900)));
        assertEquals("RETURNED|AMOUNT_MISMATCH", attemptStatus(a.attemptNo()));
        assertEquals("SUCCEEDED|", refundStatus(r.refundAttemptNo()));
        assertEquals(900, terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false).refundedMinor());
        assertEquals(Outcome.DUPLICATE, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + r.refundNo() + "|1",
                refundFacts(a, r.refundNo(), 900, 900)));
        assertEquals(Outcome.DUPLICATE, terminal.apply(a.attemptNo(), "EV-TRT-M2"), "已退回：收款推送重到不再挂单");

        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE store_order_no=?", Long.class,
                view.storeOrderNo()), "这笔从没进过订单：不写任何流水");
        assertTrue(outbox.selectList(null).stream().noneMatch(e -> "SUB_ORDER_REFUNDED".equals(e.getEventType())
                && view.storeOrderNo().equals(e.getAggregateId())));
        assertEquals("AWAITING_PAYMENT", orders.get(CLERK, view.storeOrderNo()).status());
        assertTrue(exceptionCase("EXCEPTION", a.attemptNo()).isEmpty());
        assertEquals("SUCCEEDED", exceptionCase("RETURNED", a.attemptNo()).orElseThrow().returnStatus());
        var returned = terminal.list(TILL, view.storeOrderNo()).stream().filter(x -> x.attemptNo().equals(a.attemptNo()))
                .findFirst().orElseThrow();
        assertEquals(List.of("RETURNED", "AMOUNT_MISMATCH", "900"),
                List.of(returned.status(), returned.failCode(), String.valueOf(returned.refundedMinor())));
        // 异常原因码只在已公布的 9 个之内（含本类其他用例造出来的）
        assertTrue(StoreTerminalPaymentService.EXCEPTION_REASONS.containsAll(jdbc.queryForList(
                "SELECT DISTINCT fail_code FROM ord_terminal_payment WHERE status IN ('EXCEPTION','RETURNED')",
                String.class)));
        // 完整详情：没挂进流水的异常收款也列出，且不显示成收款成功；退回另列一笔
        assertEquals(List.of("CREATED", "EXCEPTION_RETURNED", "PAYMENT_EXCEPTION"), saleEvents(view.storeOrderNo()).stream().sorted().toList());
        // 子单释放：可以重新收款
        assertEquals("PENDING", charge(view, "TP-TRT-MISMATCH-2", null).status());
    }

    /**
     * 22 号 D2：原单刷卡结果不明，收银端「保留原單，另開新單」，新单带 replacesStoreOrderNo。原单那笔之后才付成功：
     * 判 EXCEPTION / DUPLICATE_AFTER_REORDER，不挂原单（原单仍待付款），进运营端异常收款列表，可走 B5 退回。
     */
    @Test
    void originalPaidAfterReorderIsADuplicateExceptionLeftForReturn() {
        var original = sale("POS-D2-ORIG");
        var a = charge(original, "TP-D2-ORIG", null);
        // 22 号 D1：主单 / 子单 / 收款尝试号都是「前缀 + yyMMdd + 6 位」
        assertTrue(original.storeOrderNo().matches("OS[0-9]{12}"), original.storeOrderNo());
        assertTrue(a.attemptNo().matches("TPA[0-9]{12}"), a.attemptNo());
        var lines = List.of(custom(1, 1000, null, null));
        // 原单要是本店的门店销售单：别店 / 不存在 → NOT_FOUND
        assertCode(ErrorCode.NOT_FOUND, () -> orders.create(new Scope("E1", "S2", "U1", false, false),
                new CreateCmd("K-D2-X", "POS-D2-X", "POS", "TWD", lines, List.of(), null, null, null, null,
                        original.storeOrderNo())));
        var replacement = orders.create(CLERK, new CreateCmd("K-D2-NEW", "POS-D2-NEW", "POS", "TWD", lines, List.of(),
                null, null, null, null, original.storeOrderNo()));
        assertEquals(original.storeOrderNo(), jdbc.queryForObject(
                "SELECT replaces_store_order_no FROM ord_store_order WHERE store_order_no=?", String.class,
                replacement.storeOrderNo()));

        terminalPay.pay(a.attemptNo(), 1000);
        assertEquals(Outcome.EXCEPTION, terminal.apply(a.attemptNo(), "EV-D2"));
        assertEquals("EXCEPTION|DUPLICATE_AFTER_REORDER", attemptStatus(a.attemptNo()));
        assertEquals("AWAITING_PAYMENT", orders.get(CLERK, original.storeOrderNo()).status(), "原单保留原状，不挂这笔");
        assertEquals(0L, jdbc.queryForObject("SELECT COUNT(*) FROM ord_payment WHERE store_order_no=?", Long.class,
                original.storeOrderNo()));
        assertTrue(exceptionCase("EXCEPTION", a.attemptNo()).isPresent(), "进运营端异常收款列表");
        var r = returnOf(REFUNDER, terminal.get(TILL, original.storeOrderNo(), a.attemptNo(), false), "D2-RET", null);
        assertEquals("PREPARED", r.status(), "可走 B5 退回");
        assertTrue(r.refundAttemptNo().matches("TRA[0-9]{12}"), r.refundAttemptNo());

        // 新单已取消：原单之后付成功就是正常收款
        var other = sale("POS-D2-ORIG2");
        var b = charge(other, "TP-D2-ORIG2", null);
        var cancelled = orders.create(CLERK, new CreateCmd("K-D2-NEW2", "POS-D2-NEW2", "POS", "TWD", lines,
                List.of(), null, null, null, null, other.storeOrderNo()));
        jdbc.update("UPDATE ord_store_order SET status='CANCELLED' WHERE store_order_no=?", cancelled.storeOrderNo());
        terminalPay.pay(b.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(b.attemptNo(), "EV-D2-2"));
    }

    /**
     * B5：已挂进订单的异常收款（取消后才到账 LATE_PAYMENT）退回时记一行负数流水抵掉，标 RETURN、发票处理 NONE；
     * 子单状态不动、不发 SUB_ORDER_REFUNDED。没权限的凭店长授权单；回查到成功同样入账（A4 路径）。
     */
    @Test
    void terminalLatePaymentReturnedByQueryOffsetsTheCollectionWithoutARefundEvent() {
        var late = sale("POS-TRT-LATE");
        var b = charge(late, "TP-TRT-LATE", null);
        jdbc.update("UPDATE ord_store_order SET status='CANCELLED' WHERE store_order_no=?", late.storeOrderNo());
        terminalPay.pay(b.attemptNo(), 1000);
        assertEquals(Outcome.EXCEPTION, terminal.apply(b.attemptNo(), null));
        assertEquals("EXCEPTION|LATE_PAYMENT", attemptStatus(b.attemptNo()));
        var a = terminal.get(TILL, late.storeOrderNo(), b.attemptNo(), false);

        assertCode(ErrorCode.BIZ_ROLE_FORBIDDEN, () -> returnOf(CASHIER, a, "TRT-L0", null));
        grants.byNo.put("MGA-TRT", "MA-MGR");
        var r = returnOf(CASHIER, a, "TRT-L1", "MGA-TRT");
        assertEquals(List.of("PREPARED", "MA-CLK", "MA-MGR"), List.of(r.status(), r.operatorNo(), r.approverNo()));

        refundPay.remote.put(r.refundNo(), new StoreTerminalRefundPort.Status(r.refundNo(), "SUCCEEDED"));
        terminalPay.refund(a.attemptNo(), "REFUNDED", 1000L);
        assertEquals("SUCCEEDED", terminalRefunds.get(REFUNDER, a.storeOrderNo(), r.refundAttemptNo(), true).status());
        assertEquals("RETURNED|LATE_PAYMENT", attemptStatus(a.attemptNo()));
        assertEquals(List.of(r.refundNo() + "|-1000|RETURN"), jdbc.queryForList(
                "SELECT CONCAT_WS('|',request_key,amount_minor,note) FROM ord_payment WHERE store_order_no=? "
                        + "AND purpose='REFUND' ORDER BY id", String.class, late.storeOrderNo()));
        var shown = orders.get(CLERK, late.storeOrderNo()).refunds();
        assertEquals(List.of("RETURN|NONE"), shown.stream().map(x -> x.kind() + "|" + x.invoiceAction()).toList());
        assertEquals("CANCELLED", jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?",
                String.class, late.storeOrderNo()));
        assertTrue(outbox.selectList(null).stream().noneMatch(e -> "SUB_ORDER_REFUNDED".equals(e.getEventType())
                && late.storeOrderNo().equals(e.getAggregateId())));
        // 推送晚到：已处置
        assertEquals(Outcome.DUPLICATE, new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds).refunded(
                a.attemptNo(), "REFUND_SUCCEEDED|" + r.refundNo() + "|1", refundFacts(a, r.refundNo(), 1000, 1000)));
        assertEquals(1, jdbc.queryForList("SELECT id FROM ord_payment WHERE store_order_no=? AND purpose='REFUND'",
                late.storeOrderNo()).size());
        // 完整详情：挂上的异常收款显示「異常收款」，负数行显示「退回異常收款」，都不是收款成功 / 退款成功
        assertEquals(List.of("CREATED", "EXCEPTION_RETURNED", "PAYMENT_EXCEPTION"), saleEvents(late.storeOrderNo()).stream().sorted().toList());
    }

    /** 28 号 AS1：收银链路只认门店订单号；同一张单的合并支付单号查不到 */
    @Test
    void payGroupNoNoLongerFindsAStoreOrder() {
        var view = sale("POS-AS1-GROUP");
        jdbc.update("UPDATE ord_store_order SET pay_group_no='OD-AS1' WHERE store_order_no=?", view.storeOrderNo());
        assertEquals(view.storeOrderNo(), orders.get(CLERK, view.storeOrderNo()).storeOrderNo());
        assertCode(ErrorCode.NOT_FOUND, () -> orders.get(CLERK, "OD-AS1"));
        assertCode(ErrorCode.NOT_FOUND, () -> terminal.create(TILL, "OD-AS1",
                new StoreTerminalPaymentService.CreateCmd("TP-AS1", "P3-01", null, "TWD")));
        assertCode(ErrorCode.NOT_FOUND, () -> terminalRefunds.get(REFUNDER, "OD-AS1", "TRA0", false));
    }

    /** 28 号 AS3：付款明细给真实渠道与实际付款方式；没收款为空，异常收款不算一笔付款 */
    @Test
    void saleDetailPaymentsCarryTheRealChannel() {
        var card = sale("POS-AS3-CARD");
        assertEquals(List.of(), salePayments(card.storeOrderNo()));
        var a = wallet(card, "AS3-CARD");
        terminalPay.payBy(a.attemptNo(), 1000, "APPLE_PAY");
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-AS3"));
        var row = jdbc.queryForMap("SELECT pay_channel, pay_order_no FROM ord_payment WHERE store_order_no=?", card.storeOrderNo());
        assertNotNull(row.get("pay_channel"));
        var paid = salePayments(card.storeOrderNo());
        assertEquals(1, paid.size());
        assertEquals(List.of("ONLINE", row.get("pay_channel"), 1000L, "APPLE_PAY", card.storeOrderNo()),
                List.of(paid.getFirst().kind(), paid.getFirst().channel(), paid.getFirst().amountMinor(),
                        paid.getFirst().paymentMethod(), paid.getFirst().payDocumentNo()));

        assertEquals("TERMINAL_WALLET_QR", paid.getFirst().payEntry());
        assertEquals("TERMINAL", paid.getFirst().refundRoute());
        var cash = sale("POS-AS3-CASH");
        pay(cash, 1000);
        var offline = salePayments(cash.storeOrderNo());
        assertEquals("CASH", offline.getFirst().refundRoute());
        jdbc.update("UPDATE ord_store_order SET pay_summary=NULL WHERE store_order_no=?", cash.storeOrderNo());
        var cashRow = queries.page("E1", List.of("S1"), new ai.neargo.shop.trade.service.OrderPageQueryService.Query(
                List.of("STORE"), null, null, null, null, null, null, 5, null, null, cash.storeOrderNo())).items().getFirst();
        assertEquals("CASH", cashRow.entry());
        assertEquals("CASH", cashRow.paySummary());
        assertEquals(List.of("OFFLINE|OFFLINE|1000"), offline.stream()
                .map(p -> p.kind() + "|" + p.channel() + "|" + p.amountMinor()).toList());

        var wrong = sale("POS-AS3-EXC");
        var b = charge(wrong, "AS3-EXC", null);
        terminalPay.payOn(b.attemptNo(), 1000, "P3-99");
        assertEquals(Outcome.EXCEPTION, terminal.apply(b.attemptNo(), "EV-AS3-X"));
        assertEquals(List.of(), salePayments(wrong.storeOrderNo()));
    }

    private List<ai.neargo.shop.trade.dto.MerchantOrderFullVO.Payment> salePayments(String storeOrderNo) {
        var sub = new OrdSubOrder();
        var row = jdbc.queryForMap("SELECT tenant_no, entity_no, store_no FROM ord_store_order WHERE store_order_no=?",
                storeOrderNo);
        sub.setTenantNo((String) row.get("tenant_no"));
        sub.setEntityNo((String) row.get("entity_no"));
        sub.setStoreNo((String) row.get("store_no"));
        sub.setStoreOrderNo(storeOrderNo);
        return new StoreSaleDetail(collectionRows, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class))
                .payments(sub);
    }

    private List<String> saleEvents(String subOrderNo) {
        var sub = new OrdSubOrder();
        var row = jdbc.queryForMap("SELECT tenant_no, entity_no, store_no, created_at FROM ord_store_order "
                + "WHERE store_order_no=?", subOrderNo);
        sub.setTenantNo((String) row.get("tenant_no"));
        sub.setEntityNo((String) row.get("entity_no"));
        sub.setStoreNo((String) row.get("store_no"));
        sub.setStoreOrderNo(subOrderNo);
        sub.setCreatedAt((java.time.LocalDateTime) row.get("created_at"));
        var detail = new StoreSaleDetail(collectionRows, new StaticListableBeanFactory().getBeanProvider(InvoicePort.class));
        return detail.operations(sub).stream().map(x -> x.event()).toList();
    }

    /**
     * 06 号契约 §7.4：钱包单退款与刷卡同一端点、同一状态机，不改代码。near-pay 回 needCard=false，
     * 不进终端，回查到 SUCCEEDED 即成功；VOID 与 REFUND 都照常；退款事件照常累计到钱包尝试上。
     */
    @Test
    void walletRefundNeedsNoCardAndFollowsTheQueryLikeACardRefund() {
        var view = sale("POS-WQ-REFUND");
        var w = wallet(view, "WQ-REFUND");
        terminalPay.payBy(w.attemptNo(), 1000, "GOOGLE_PAY");
        assertEquals(Outcome.APPLIED, terminal.apply(w.attemptNo(), "EV-WQ-REFUND", null));
        var paid = terminal.get(TILL, view.storeOrderNo(), w.attemptNo(), false);
        assertEquals("GOOGLE_PAY", paid.paymentMethod());

        refundPay.needCard = false;
        var r = refund(REFUNDER, paid, "WQR-1", 400, null);
        assertEquals("PREPARED", r.status());
        assertEquals(Boolean.FALSE, r.needCard());
        assertEquals("AUTO", refundPay.prepares.getLast().kind());
        refundPay.remote.put(r.refundNo(), new StoreTerminalRefundPort.Status(r.refundNo(), "SUCCEEDED"));
        // review A4：原支付单回查跟上后，刷新回查到成功即入账（与刷卡同一条路）
        terminalPay.refund(w.attemptNo(), "PARTIALLY_REFUNDED", 400L);
        assertEquals("SUCCEEDED", terminalRefunds.get(REFUNDER, view.storeOrderNo(), r.refundAttemptNo(), true).status());
        assertEquals(400, terminal.get(TILL, view.storeOrderNo(), w.attemptNo(), false).refundedMinor());
        // 之后才到的推送：已入过
        assertEquals(Outcome.DUPLICATE, terminal.refunded(w.attemptNo(), "REFUND_SUCCEEDED|" + r.refundNo() + "|1",
                refundFacts(paid, r.refundNo(), 400, 400)));
        assertEquals(400, terminal.get(TILL, view.storeOrderNo(), w.attemptNo(), false).refundedMinor());

        var v = terminalRefunds.create(REFUNDER, view.storeOrderNo(),
                new StoreTerminalRefundService.CreateCmd("WQR-VOID", paid.payOrderNo(), 600, "VOID", null, null));
        assertEquals("VOID", v.kind());
        assertEquals(Boolean.FALSE, v.needCard());
    }

    /** 扫码篇 AS-4：店员扫 LINE 码收的钱记 LINE_PAY / SCAN_CUSTOMER，退款行沿用原收款行的方式与入口 */
    @Test
    void scannedLinePayIsBookedWithItsMethodAndRefundRowsKeepIt() {
        var view = sale("POS-SCAN-LINE");
        var a = charge(view, "SCAN-LINE", null);
        terminalPay.payBy(a.attemptNo(), 1000, "LINE_PAY");
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-SCAN-LINE", new StoreTerminalPaymentResultPort
                .PaidFacts(null, null, null, null, null, null, null, "LINE_PAY", "SCAN_CUSTOMER")));
        var paid = terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false);
        assertEquals("LINE_PAY", paid.paymentMethod());
        assertEquals("SCAN_CUSTOMER", salePayments(view.storeOrderNo()).getFirst().payEntry());
        assertEquals(List.of("LINE_PAY|SCAN_CUSTOMER"), jdbc.queryForList("SELECT CONCAT_WS('|',method,pay_entry) "
                + "FROM ord_payment WHERE pay_order_no=? AND purpose='PAY'", String.class, paid.payOrderNo()));

        refundPay.needCard = false;
        var r = refund(REFUNDER, paid, "SCAN-LINE-R1", 400, null);
        refundPay.remote.put(r.refundNo(), new StoreTerminalRefundPort.Status(r.refundNo(), "SUCCEEDED"));
        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 400L);
        assertEquals("SUCCEEDED", terminalRefunds.get(REFUNDER, view.storeOrderNo(), r.refundAttemptNo(), true).status());
        assertEquals(List.of("LINE_PAY|SCAN_CUSTOMER"), jdbc.queryForList("SELECT CONCAT_WS('|',method,pay_entry) "
                + "FROM ord_payment WHERE store_order_no=? AND purpose='REFUND'", String.class, view.storeOrderNo()));
    }

    /**
     * 配套 near-pay 改判（a4b5fc52）：终端退款被判失败、渠道后来确认已退，near-pay 推成功。改回已退（fail_code 记
     * SUCCEEDED_AFTER_FAILURE 留痕），流水、已退额、退款计划里刷卡那一笔都补上；同一推送重到不重复记。
     */
    @Test
    void terminalRefundJudgedFailedThenConfirmedByNearPayIsRecordedAsRefunded() {
        var a = paidCharge("POS-LATE-OK");
        var plan = refunds.refund(REFUND_SCOPE, new ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd(
                a.storeOrderNo(), 400L, "退货", "LATE-OK-00001"));
        String attempt = plan.legs().getFirst().refundNo();
        String no = jdbc.queryForObject("SELECT refund_no FROM ord_terminal_refund WHERE refund_attempt_no=?",
                String.class, attempt);
        refundPay.remote.put(no, new StoreTerminalRefundPort.Status(no, "FAILED"));
        assertEquals("FAILED", terminalRefunds.get(REFUNDER, a.storeOrderNo(), attempt, true).status());
        refunds.get(REFUND_SCOPE, a.storeOrderNo(), plan.refundNo());
        assertEquals("CARD|FAILED", legState(plan.refundNo()));

        terminalPay.refund(a.attemptNo(), "PARTIALLY_REFUNDED", 400L);
        var results = new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds);
        for (var expected : List.of(Outcome.APPLIED, Outcome.DUPLICATE)) {
            assertEquals(expected, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + no + "|1",
                    refundFacts(a, no, 400, 400)));
            assertEquals("SUCCEEDED|SUCCEEDED_AFTER_FAILURE", refundStatus(attempt));
        }
        assertEquals("CARD|SUCCEEDED", legState(plan.refundNo()));
        assertEquals(400, terminal.get(TILL, a.storeOrderNo(), a.attemptNo(), false).refundedMinor());
        assertEquals(List.of(no + "|-400"), jdbc.queryForList("SELECT CONCAT_WS('|',request_key,amount_minor) FROM ord_payment"
                + " WHERE purpose='REFUND' AND store_order_no=?", String.class, a.storeOrderNo()));
        assertEquals(400L, jdbc.queryForObject("SELECT refunded_minor FROM ord_store_order WHERE store_order_no=?", Long.class,
                a.storeOrderNo()));
        assertCode(ErrorCode.PAY_REFUND_EXCEEDS, () -> refund(REFUNDER, a, "LATE-OK-2", 700, null));
    }

    /** 退回异常收款：第一笔判失败、第二笔已退回之后，第一笔才被确认已退：不改成功（会掩盖退了两次），记 fail_code 待人工 */
    @Test
    void lateSuccessOfAFailedReturnAfterAnotherReturnSucceededIsLeftForReview() {
        var view = sale("POS-LATE-RET");
        var a = charge(view, "TP-LATE-RET", null);
        terminalPay.pay(a.attemptNo(), 900);
        assertEquals(Outcome.EXCEPTION, terminal.apply(a.attemptNo(), "EV-LATE-RET"));
        var first = returnOf(REFUNDER, a, "LRT-1", null);
        refundPay.remote.put(first.refundNo(), new StoreTerminalRefundPort.Status(first.refundNo(), "FAILED"));
        assertEquals("FAILED", terminalRefunds.get(REFUNDER, view.storeOrderNo(), first.refundAttemptNo(), true).status());
        var second = returnOf(REFUNDER, a, "LRT-2", null);
        terminalPay.refund(a.attemptNo(), "REFUNDED", 900L);
        var results = new StoreTerminalPaymentResultPortImpl(terminal, terminalRefunds, refunds);
        assertEquals(Outcome.APPLIED, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + second.refundNo() + "|1",
                refundFacts(a, second.refundNo(), 900, 900)));
        assertEquals(Outcome.DUPLICATE, results.refunded(a.attemptNo(), "REFUND_SUCCEEDED|" + first.refundNo() + "|1",
                refundFacts(a, first.refundNo(), 900, 900)));
        assertEquals("FAILED|LATE_SUCCESS_NEEDS_REVIEW", refundStatus(first.refundAttemptNo()));
        assertEquals("SUCCEEDED|", refundStatus(second.refundAttemptNo()));
        assertEquals("RETURNED|AMOUNT_MISMATCH", attemptStatus(a.attemptNo()));
    }

    private StoreTerminalPaymentResultPort.RefundFacts refundFacts(StoreTerminalPaymentService.AttemptView a,
            String refundNo, long refund, long total) {
        return new StoreTerminalPaymentResultPort.RefundFacts(a.payOrderNo(), refundNo, refund, total, "TWD", "REFUND",
                1_765_400_000_000L, "U9");
    }

    @Test
    void terminalRefundEventsAreConfirmedByQueryIdempotentAndCloseTheSubOrderWhenFull() {
        var view = sale("POS-TP-REFUND");
        var a = charge(view, "TP-REFUND", null);
        terminalPay.pay(a.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-R0"));
        a = terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false);
        String no = a.attemptNo();

        // 回查还没看到退款：不入账，推送重试
        assertEquals(Outcome.PENDING, terminal.refunded(no, "REFUND_SUCCEEDED|R1|1", refundFacts(a, "R1", 300, 300)));
        // 部分退款两次
        terminalPay.refund(no, "PARTIALLY_REFUNDED", null);
        assertEquals(Outcome.APPLIED, terminal.refunded(no, "REFUND_SUCCEEDED|R1|1", refundFacts(a, "R1", 300, 300)));
        assertEquals(Outcome.DUPLICATE, terminal.refunded(no, "REFUND_SUCCEEDED|R1|1", refundFacts(a, "R1", 300, 300)),
                "重复事件");
        terminalPay.refund(no, "PARTIALLY_REFUNDED", 600L);
        assertEquals(Outcome.APPLIED, terminal.refunded(no, "REFUND_SUCCEEDED|R2|1", refundFacts(a, "R2", 300, 600)));
        assertEquals(600, terminal.get(TILL, view.storeOrderNo(), no, false).refundedMinor());
        // 回查已退累计 600，本地已记 600：推送累计写错的再一笔会超过回查值，不记
        assertEquals(Outcome.EXCEPTION, terminal.refunded(no, "REFUND_SUCCEEDED|R5|1", refundFacts(a, "R5", 100, 600)));
        assertEquals(600, terminal.get(TILL, view.storeOrderNo(), no, false).refundedMinor());
        assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
        assertEquals("600/PARTIAL", jdbc.queryForObject(
                "SELECT CONCAT(refunded_minor,'/',refund_progress) FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
        // 回查的已退累计落后于推送：等
        assertEquals(Outcome.PENDING, terminal.refunded(no, "REFUND_SUCCEEDED|R3|1", refundFacts(a, "R3", 400, 1000)));
        // 金额不符：超过剩余可退，不记
        terminalPay.refund(no, "REFUNDED", 1000L);
        assertEquals(Outcome.EXCEPTION, terminal.refunded(no, "REFUND_SUCCEEDED|RX|1", refundFacts(a, "RX", 500, 1100)));
        // 退完：子单 REFUNDED
        assertEquals(Outcome.APPLIED, terminal.refunded(no, "REFUND_SUCCEEDED|R3|1", refundFacts(a, "R3", 400, 1000)));
        assertEquals(1000, terminal.get(TILL, view.storeOrderNo(), no, false).refundedMinor());
        assertEquals("SUCCEEDED", terminal.get(TILL, view.storeOrderNo(), no, false).status(), "尝试仍是已收款，退款看 refundedMinor");
        assertEquals("REFUNDED", jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
        assertEquals("1000/FULL", jdbc.queryForObject(
                "SELECT CONCAT(refunded_minor,'/',refund_progress) FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
        // 全额退完后再来一个事件：不记
        assertEquals(Outcome.EXCEPTION, terminal.refunded(no, "REFUND_SUCCEEDED|R4|1", refundFacts(a, "R4", 100, 1100)));
        assertEquals(Outcome.DUPLICATE, terminal.refunded(no, "REFUND_SUCCEEDED|R3|1", refundFacts(a, "R3", 400, 1000)));

        // 退款流水：三行负数，不带 order_no / pay_order_no，指回原收款行；收款口径不受影响
        assertEquals(List.of("R1|-300|REFUND", "R2|-300|REFUND", "R3|-400|REFUND"), jdbc.queryForList(
                "SELECT CONCAT_WS('|',request_key,amount_minor,note) FROM ord_payment WHERE store_order_no=? "
                        + "AND purpose='REFUND' AND pay_group_no IS NULL AND pay_order_no IS NULL AND corrects_record_no IS NOT NULL "
                        + "ORDER BY id", String.class, view.storeOrderNo()));
        assertEquals(1, collectionRows.collections(view.storeOrderNo()).size());
        assertEquals(1000, collectionRows.collections(view.storeOrderNo()).getFirst().getPaidMinor());
        // 每笔一个 SUB_ORDER_REFUNDED；最后一笔 full=true
        var refunded = outbox.selectList(null).stream().filter(e -> "SUB_ORDER_REFUNDED".equals(e.getEventType())
                && view.storeOrderNo().equals(e.getAggregateId())).toList();
        assertEquals(3, refunded.size());
        assertTrue(refunded.getLast().getPayload().contains("\"full\":true"), refunded.getLast().getPayload());
        // 未付 / 别的单的尝试收到退款：不记
        var other = sale("POS-TP-REFUND-UNPAID");
        var b = charge(other, "TP-REFUND-UNPAID", null);
        assertEquals(Outcome.EXCEPTION, terminal.refunded(b.attemptNo(), "REFUND_SUCCEEDED|RU|1",
                refundFacts(b, "RU", 100, 100)));
    }

    /** 拆单付款（现金 400 + 刷卡 600）：刷卡退完只是子单部分退，子单投影按全部收款累计，不置 REFUNDED、事件 full=false */
    @Test
    void terminalRefundOfOneSplitPaymentIsAPartialRefundOfTheSubOrder() {
        var view = sale("POS-TP-SPLIT");
        pay(view, 400);
        var a = charge(view, "TP-SPLIT", 600L);
        terminalPay.pay(a.attemptNo(), 600);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-SPLIT"));
        a = terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false);
        terminalPay.refund(a.attemptNo(), "REFUNDED", 600L);
        assertEquals(Outcome.APPLIED, terminal.refunded(a.attemptNo(), "REFUND_SUCCEEDED|RS1|1",
                refundFacts(a, "RS1", 600, 600)));
        assertEquals("COMPLETED|600/PARTIAL", jdbc.queryForObject(
                "SELECT CONCAT(status,'|',refunded_minor,'/',refund_progress) FROM ord_store_order WHERE store_order_no=?",
                String.class, view.storeOrderNo()));
        var refunded = outbox.selectList(null).stream().filter(e -> "SUB_ORDER_REFUNDED".equals(e.getEventType())
                && view.storeOrderNo().equals(e.getAggregateId())).toList();
        assertEquals(1, refunded.size());
        assertTrue(refunded.getFirst().getPayload().contains("\"full\":false"), refunded.getFirst().getPayload());
    }

    /**
     * T-10：退款 → SUB_ORDER_REFUNDED → 发票处理消费者；订单详情逐笔显示发票处理。开关关时不认领、显示 PENDING；
     * 失败交 outbox 重试，重投按退款号幂等；部分退款折让、退完后有折让则再折让（作废规则在 InvoiceServiceMysqlTest）。
     */
    @Test
    void terminalRefundsAdjustTheInvoiceThroughTheConsumerAndShowOnTheOrder() {
        var view = create(CLERK, "POS-TP-REF-INV", "K-POS-TP-REF-INV", List.of(custom(1, 1000, "清潔用品", "TAXABLE")),
                List.of(), null);
        var a = charge(view, "TP-REF-INV", null);
        terminalPay.pay(a.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-RI"));
        invoices.issue(new InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", view.storeOrderNo(),
                InvoicePort.Buyer.consumer());
        a = terminal.get(TILL, view.storeOrderNo(), a.attemptNo(), false);
        String no = a.attemptNo();
        var off = new InvoiceRefundAdjustConsumer(invoices, false, tools.jackson.databind.json.JsonMapper.builder().build());
        var on = new InvoiceRefundAdjustConsumer(invoices, true, tools.jackson.databind.json.JsonMapper.builder().build());
        assertFalse(off.supports("SUB_ORDER_REFUNDED"), "默认关：不认领，不对外动发票");
        assertTrue(on.supports("SUB_ORDER_REFUNDED"));

        terminalPay.refund(no, "PARTIALLY_REFUNDED", 400L);
        assertEquals(Outcome.APPLIED, terminal.refunded(no, "REFUND_SUCCEEDED|RI1|1", refundFacts(a, "RI1", 400, 400)));
        var r1 = refundedEvents(view).getFirst();
        assertEquals("PENDING", orders.get(CLERK, view.storeOrderNo()).refunds().getFirst().invoiceAction());
        // 第一次失败 → 抛给 outbox 重试；重投成功；再重投不重复折让
        int adjusted = invoices.adjusted.size();
        invoices.adjustFailsOnce = new IllegalStateException("invoice db down");
        assertThrows(IllegalStateException.class, () -> on.consume(r1));
        on.consume(r1);
        on.consume(r1);
        var shown = orders.get(CLERK, view.storeOrderNo()).refunds();
        assertEquals(1, shown.size());
        assertEquals(List.of("RI1", "400", "REFUND", "ALLOWANCE", "AL-RI1"), List.of(shown.getFirst().refundNo(),
                Long.toString(shown.getFirst().amountMinor()), shown.getFirst().kind(), shown.getFirst().invoiceAction(),
                shown.getFirst().allowanceNo()));
        assertEquals(adjusted + 1, invoices.adjusted.size());

        // 退完：已有折让，作废不了 → 再折让剩余
        terminalPay.refund(no, "REFUNDED", 1000L);
        assertEquals(Outcome.APPLIED, terminal.refunded(no, "REFUND_SUCCEEDED|RI2|1", refundFacts(a, "RI2", 600, 1000)));
        on.consume(refundedEvents(view).getLast());
        assertEquals(List.of("ALLOWANCE", "ALLOWANCE"), orders.get(CLERK, view.storeOrderNo()).refunds().stream()
                .map(StoreOrderService.RefundView::invoiceAction).toList());
        assertEquals("REFUNDED", orders.get(CLERK, view.storeOrderNo()).status());
    }

    /** 订单领域第 3 期通过标准：六种收款方式都从订单退，先退一部分再退完；订单、付款记录、发票都对得上 */
    @Test
    void everyWayOfPayingIsRefundedFromTheOrderInPartThenInFull() {
        var scope = new ai.neargo.shop.trade.service.StoreOrderRefundService.Scope("E1", "S1", "U1", true, true);
        var adjust = new InvoiceRefundAdjustConsumer(invoices, true, tools.jackson.databind.json.JsonMapper.builder().build());
        for (String way : List.of("CASH", "CARD", "SCAN", "WALLET", "QR", "LINK")) {
            String no = "D-ALL-" + way;
            var view = create(CLERK, "POS-" + no, "K-" + no, List.of(custom(1, 1000, "清潔用品", "TAXABLE")), List.of(), null);
            String attempt = null;
            boolean atTerminal = false;
            switch (way) {
                case "CASH" -> pay(view, 1000);
                case "QR", "LINK" -> {
                    collect(view, no, way);
                    collected(no);
                    assertTrue(settlements.attachCollection(collection("PYO-" + no, "S1", view.storeOrderNo(), "TWD", 1000)));
                }
                default -> {
                    atTerminal = true;
                    var a = "WALLET".equals(way) ? wallet(view, no) : charge(view, no, null);
                    attempt = a.attemptNo();
                    terminalPay.payBy(attempt, 1000, Map.of("CARD", "CARD", "SCAN", "LINE_PAY", "WALLET", "APPLE_PAY").get(way));
                    assertEquals(Outcome.APPLIED, terminal.apply(attempt, "EV-" + no, null), way);
                }
            }
            invoices.issue(new InvoicePort.Scope("MAIN", "E1", "S1", "U1"), "SUB_ORDER", view.storeOrderNo(),
                    InvoicePort.Buyer.consumer());
            collectionRefunds.status = "SUCCEEDED";
            int adjusted = invoices.adjusted.size();
            long done = 0;
            for (Long amount : java.util.Arrays.asList(400L, null)) {
                long expected = amount == null ? 600 : amount;
                assertEquals(1000 - done, refunds.preview(scope, view.storeOrderNo(), null).refundableMinor(), way);
                var r = refund(view, amount, no + "-" + expected);
                var leg = r.legs().getFirst();
                assertEquals(expected, leg.amountMinor(), way);
                done += expected;
                if (atTerminal) {
                    assertEquals("TERMINAL_REQUIRED", leg.outcome(), way);
                    // 终端做完：near-pay 那边已退，查进度就落帐
                    String refundNo = jdbc.queryForObject("SELECT refund_no FROM ord_terminal_refund WHERE refund_attempt_no=?",
                            String.class, leg.refundNo());
                    refundPay.remote.put(refundNo, new StoreTerminalRefundPort.Status(refundNo, "SUCCEEDED"));
                    terminalPay.refund(attempt, done == 1000 ? "REFUNDED" : "PARTIALLY_REFUNDED", done);
                    leg = refunds.get(scope, view.storeOrderNo(), r.refundNo()).legs().getFirst();
                }
                assertEquals("CASH".equals(way) ? "CASH_TO_RETURN" : "SUCCEEDED", leg.outcome(), way);
                assertEquals((done == 1000 ? "REFUNDED|" : "COMPLETED|") + done, orderState(view), way);
                assertEquals(done, jdbc.queryForObject("SELECT SUM(ABS(amount_minor)) FROM ord_payment WHERE store_order_no=? "
                        + "AND purpose='REFUND'", Long.class, view.storeOrderNo()), way);
            }
            assertEquals(0, refunds.preview(scope, view.storeOrderNo(), null).refundableMinor(), way);
            var events = refundedEvents(view);
            assertEquals(2, events.size(), way);
            events.forEach(adjust::consume);
            assertEquals(adjusted + 2, invoices.adjusted.size(), way + "：两次退款各调整一次发票");
        }
    }

    @Test
    void fullTerminalRefundOfAnInvoicedOrderVoidsAndAnUninvoicedOneHasNothingToAdjust() {
        var on = new InvoiceRefundAdjustConsumer(invoices, true, tools.jackson.databind.json.JsonMapper.builder().build());
        var invoiced = sale("POS-TP-REF-VOID");
        var a = charge(invoiced, "TP-REF-VOID", null);
        terminalPay.pay(a.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(a.attemptNo(), "EV-RV"));
        invoices.active.put(invoiced.storeOrderNo(), new InvoicePort.InvoiceReceipt("IV-" + invoiced.storeOrderNo(), "TW_EGUI",
                "AB00000009", "11512", "0000", "ISSUED", false, "TWD", 1000));
        a = terminal.get(TILL, invoiced.storeOrderNo(), a.attemptNo(), false);
        terminalPay.refund(a.attemptNo(), "REFUNDED", 1000L);
        assertEquals(Outcome.APPLIED, terminal.refunded(a.attemptNo(), "REFUND_SUCCEEDED|RV1|1",
                refundFacts(a, "RV1", 1000, 1000)));
        on.consume(refundedEvents(invoiced).getFirst());
        var shown = orders.get(CLERK, invoiced.storeOrderNo()).refunds().getFirst();
        assertEquals(List.of("VOIDED", "IV-" + invoiced.storeOrderNo()), List.of(shown.invoiceAction(), shown.invoiceNo()));

        var bare = sale("POS-TP-REF-NONE");
        var b = charge(bare, "TP-REF-NONE", null);
        terminalPay.pay(b.attemptNo(), 1000);
        assertEquals(Outcome.APPLIED, terminal.apply(b.attemptNo(), "EV-RN"));
        b = terminal.get(TILL, bare.storeOrderNo(), b.attemptNo(), false);
        terminalPay.refund(b.attemptNo(), "REFUNDED", 1000L);
        assertEquals(Outcome.APPLIED, terminal.refunded(b.attemptNo(), "REFUND_SUCCEEDED|RN1|1",
                refundFacts(b, "RN1", 1000, 1000)));
        on.consume(refundedEvents(bare).getFirst());
        assertEquals("NONE", orders.get(CLERK, bare.storeOrderNo()).refunds().getFirst().invoiceAction());
    }

    /**
     * X57：零售按商品退一件、再只填金额退一笔，之后才开票：开的是净收，两笔都显示不用处理，晚到的事件不折让；
     * 开票后又退的照常折让。详情只列收款码那笔，但现金退的也算在累计里，不然分不清哪笔已经扣过。
     */
    @Test
    void anOrderRefundedInPartIsInvoicedForTheRestAndTheRefundIsNotTakenOffTwice() {
        var on = new InvoiceRefundAdjustConsumer(invoices, true,
                tools.jackson.databind.json.JsonMapper.builder().build());
        var issuer = new InvoicePort.Scope("MAIN", "E1", "S1", "U1");
        var view = create(MANAGER, "POS-X57", "K-X57", List.of(custom(2, 300, "清潔用品", "TAXABLE"),
                custom(1, 400, "書籍", "EXEMPT")), List.of(), null);
        assertTrue(settlements.attachCollection(collection("PYO-X57", "S1", view.storeOrderNo(), "TWD", 600)));
        pay(view, 400);
        collectionRefunds.status = "SUCCEEDED";

        assertEquals(300, refundLines(view, null, "X57-LINE-0001", itemId(view), 1).amountMinor());
        assertEquals(List.of(100L, 100L), refund(view, 200L, "X57-AMOUNT-0001").legs().stream()
                .map(l -> l.amountMinor()).toList(), "现金剩 100，另 100 退收款码");
        assertEquals("COMPLETED|500", orderState(view));
        assertEquals("READY", orders.get(CLERK, view.storeOrderNo()).invoiceReadiness().state());
        var lines = invoiceSource.load(issuer, "SUB_ORDER", view.storeOrderNo()).lines();
        assertEquals(List.of("清潔用品|600|TAXABLE", "書籍|400|EXEMPT", "退款|-400|TAXABLE", "退款|-100|EXEMPT"),
                lines.stream().map(l -> l.name() + "|" + l.amountMinor() + "|" + l.taxType()).toList(),
                "清潔用品退一件 300；另 200 按剩下的 300 : 400 分到整元，各 100");

        assertEquals(500, invoices.issue(issuer, "SUB_ORDER", view.storeOrderNo(), InvoicePort.Buyer.consumer())
                .totalMinor());
        assertEquals("ISSUED", orders.get(CLERK, view.storeOrderNo()).invoiceReadiness().state());
        assertEquals(List.of("NONE"), invoiceActions(view));
        refundedEvents(view).forEach(on::consume);
        assertEquals(3, refundedEvents(view).size());
        assertTrue(invoices.adjusted.values().stream()
                .noneMatch(x -> ("IV-" + view.storeOrderNo()).equals(x.invoiceNo())));

        refund(view, 100L, "X57-AMOUNT-0002");
        assertEquals(List.of("NONE", "PENDING"), invoiceActions(view));
        on.consume(refundedEvents(view).getLast());
        assertEquals(List.of("NONE", "ALLOWANCE"), invoiceActions(view));
    }

    private List<String> invoiceActions(StoreSaleView view) {
        return orders.get(CLERK, view.storeOrderNo()).refunds().stream()
                .map(StoreOrderService.RefundView::invoiceAction).toList();
    }

    private List<SysOutbox> refundedEvents(StoreSaleView view) {
        return outbox.selectList(null).stream().filter(e -> "SUB_ORDER_REFUNDED".equals(e.getEventType())
                && view.storeOrderNo().equals(e.getAggregateId())).toList();
    }

    /** 把尝试的创建 / 更新时间拨回 5 分钟，让补偿任务看得到 */
    private void age(String attemptNo) {
        jdbc.update("UPDATE ord_terminal_payment SET created_at=created_at - INTERVAL 5 MINUTE,"
                + "updated_at=updated_at - INTERVAL 5 MINUTE WHERE attempt_no=?", attemptNo);
    }

    @Test
    void terminalReconcileSettlesPaidPendingFinishesClosingAndHonoursTheBatchLimit() {
        // 推送丢了：PENDING 的单回查已付 → 入账
        var paidSale = sale("POS-TP-RC-PAID");
        var paid = charge(paidSale, "TP-RC-PAID", null);
        terminalPay.pay(paid.attemptNo(), 1000);
        // 撤回时支付服务不可达：停在 CLOSING；之后回查已关 → CANCELLED
        var closingSale = sale("POS-TP-RC-CLOSING");
        var closing = charge(closingSale, "TP-RC-CLOSING", null);
        terminalPay.closeUnknown = true;
        assertEquals("CLOSING", terminal.cancel(TILL, closingSale.storeOrderNo(), closing.attemptNo()).status());
        terminalPay.expire(closing.attemptNo());
        // 第三笔仍待刷卡
        var waitingSale = sale("POS-TP-RC-WAIT");
        var waiting = charge(waitingSale, "TP-RC-WAIT", null);
        for (var a : List.of(paid, closing, waiting)) age(a.attemptNo());

        assertEquals(2, terminal.reconcile(2).done(), "每批上限：只取最久没变的两笔");
        assertEquals("SUCCEEDED|", attemptStatus(paid.attemptNo()));
        assertEquals("PAID", orders.get(CLERK, paidSale.storeOrderNo()).status());
        assertEquals("CANCELLED|", attemptStatus(closing.attemptNo()));
        assertFalse(terminal.hasActive(closingSale.storeOrderNo()));
        assertEquals("PENDING|", attemptStatus(waiting.attemptNo()), "超出本批，下一轮再查");
        assertEquals(0, terminal.reconcile(200).done(), "仍待刷卡：查了但没收尾");
        assertEquals("PENDING|", attemptStatus(waiting.attemptNo()));
        // 扫描条件命中 idx_otp_reconcile(status, created_at)，不为补偿另加索引
        var plan = jdbc.queryForMap("EXPLAIN FORMAT=TRADITIONAL SELECT id FROM ord_terminal_payment WHERE status IN "
                + "('CREATING','PENDING','UNKNOWN','CLOSING') AND created_at < NOW() AND updated_at < NOW() "
                + "ORDER BY updated_at, id LIMIT 200");
        assertTrue(String.valueOf(plan.get("possible_keys")).contains("idx_otp_reconcile"), plan.toString());
    }

    /** 收款挂单是 P2；这里直接把子单置为已付，只为驱动发票来源与准备度 */
    private void markPaid(StoreSaleView view) {
        jdbc.update("UPDATE ord_store_order SET status='WAIT_FULFILL',paid_at=? WHERE store_order_no=?",
                System.currentTimeMillis(), view.storeOrderNo());
    }

    private OfflineRecordService.Scope cashScope() {
        return new OfflineRecordService.Scope("E1", "S1", "U1");
    }

    private OfflineRecordService.OfflineRecordView pay(StoreSaleView view, long amount) {
        return cash.record(cashScope(), new OfflineRecordService.RecordCmd("CASH-" + UUID.randomUUID(), amount, "TWD",
                "CASH", view.storeOrderNo(), null, null, null));
    }

    /** 库里这张单由店员记下的收款笔数 */
    private long cashRows(StoreSaleView view) {
        return count("SELECT COUNT(*) FROM ord_payment WHERE source='OFFLINE' AND store_order_no='"
                + view.storeOrderNo() + "'");
    }

    private static boolean isOverDue(Object outcome) {
        return outcome instanceof BizException e && e.errorCode() == ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE;
    }

    private static PaidCollection collection(String payOrderNo, String storeNo, String bizNo, String currency,
            long amount) {
        return new PaidCollection(payOrderNo, storeNo, bizNo, currency, amount, "WX_NATIVE");
    }

    /** 这张单的 outbox 事件，按写入顺序：聚合类型:聚合号:事件类型 */
    private List<String> events(StoreSaleView view) {
        return jdbc.queryForList("SELECT CONCAT_WS(':',aggregate_type,aggregate_id,event_type) FROM sys_outbox "
                + "WHERE aggregate_id IN (?,?) ORDER BY id", String.class, view.storeOrderNo(), view.storeOrderNo());
    }

    /** 这张单的 ORDER_PAID（生产上由同进程的 outbox 投递泵交给自动开票消费者） */
    private SysOutbox orderPaid(StoreSaleView view) {
        return outbox.selectList(null).stream().filter(e -> "ORDER_PAID".equals(e.getEventType())
                && view.storeOrderNo().equals(e.getAggregateId())).findFirst().orElseThrow();
    }

    /** 两个动作同时起跑；返回各自的结果或异常 */
    private static List<Object> race(Supplier<?> a, Supplier<?> b) throws Exception {
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var futures = new ArrayList<Future<Object>>();
            for (Supplier<?> action : List.of(a, b)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return (Object) action.get();
                    } catch (RuntimeException e) {
                        return e;
                    }
                }));
            }
            start.countDown();
            var out = new ArrayList<Object>();
            for (var f : futures) out.add(f.get());
            return out;
        } finally {
            pool.shutdown();
        }
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private static void assertCode(ErrorCode code, Runnable action) {
        var e = assertThrows(BizException.class, action::run);
        assertEquals(code, e.errorCode());
    }

    // ------------------------------------------------------------------ fixture

    static final class Db {
        static final String SCHEMA = "store_order_test_" + UUID.randomUUID().toString().replace("-", "");
        static final String TEMPLATE = System.getenv().getOrDefault("STORE_ORDER_MYSQL_TEMPLATE", "store_order_template");
        static final String URL = System.getenv("COMMERCE_MYSQL_URL");
        static final String USER = System.getenv("COMMERCE_MYSQL_USER");
        static final String PASS = System.getenv("COMMERCE_MYSQL_PASSWORD");
        static final List<String> TABLES = List.of("ord_pay_group", "ord_store_order", "ord_item",
                "ord_industry_order_source", "ord_price_quote", "ord_price_quote_line", "ord_price_quote_allocation",
                "ord_payment", "ord_invoice_data_fill", "mch_role", "sys_outbox", "ord_after_sale",
                "ord_after_sale_item", "ord_status_log", "ord_create_intent",
                "ord_manual_service_admission", "ord_pricing_definition");
        static DataSource ds;
        static DataSource platform;
        static boolean created;

        private static void copyTables(JdbcTemplate root, JdbcTemplate jdbc, boolean generate) throws Exception {
            String source = generate ? SCHEMA + "_template" : TEMPLATE;
            if (generate) root.execute("CREATE DATABASE " + source + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            try {
                if (generate) {
                    var template = new DriverManagerDataSource(URL.replace("/?", "/" + source + "?"), USER, PASS);
                    try (var connection = template.getConnection()) {
                        ScriptUtils.executeSqlScript(connection, new EncodedResource(
                                new ClassPathResource("schema-mysql-test.sql"), StandardCharsets.UTF_8),
                                false, false, "--", "$$", "/*", "*/");
                    }
                }
                for (var table : TABLES) {
                    // SHOW CREATE TABLE 保留 CHECK 原名（CREATE TABLE … LIKE 会改成 _chk_N）
                    String ddl = root.queryForMap("SHOW CREATE TABLE " + source + "." + table).get("Create Table")
                            .toString();
                    jdbc.execute(ddl.replaceAll(" AUTO_INCREMENT=[0-9]+", ""));
                }
            } finally {
                if (generate) root.execute("DROP DATABASE " + source);
            }
        }

        static synchronized DataSource dataSource() throws Exception {
            if (ds != null) return ds;
            assumeTrue(URL != null && URL.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"),
                    "COMMERCE_MYSQL_URL not set — native MySQL 9 test skipped");
            if (!TEMPLATE.matches("[a-zA-Z0-9_]{1,64}")) {
                throw new IllegalArgumentException("Invalid STORE_ORDER_MYSQL_TEMPLATE schema name");
            }
            var root = new JdbcTemplate(new DriverManagerDataSource(URL, USER, PASS));
            boolean generate = System.getenv("STORE_ORDER_MYSQL_TEMPLATE") == null
                    && root.queryForObject("SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name=?",
                            Long.class, TEMPLATE) == 0;
            if (!generate && root.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=?"
                    + " AND table_name IN ('" + String.join("','", TABLES) + "')", Long.class, TEMPLATE) != TABLES.size()) {
                throw new IllegalStateException("Missing or incomplete StoreOrder MySQL template: " + TEMPLATE);
            }
            root.execute("CREATE DATABASE " + SCHEMA);
            created = true;
            ds = new DriverManagerDataSource(URL.replace("/?", "/" + SCHEMA + "?"), USER, PASS);
            String platformSchema = SCHEMA + "_platform";
            root.execute("CREATE DATABASE " + platformSchema);
            platform = new DriverManagerDataSource(URL.replace("/?", "/" + platformSchema + "?"), USER, PASS);
            var platformJdbc = new JdbcTemplate(platform);
            platformJdbc.execute("CREATE TABLE mch_entity(tenant_no VARCHAR(16), entity_no VARCHAR(16) PRIMARY KEY,"
                    + " deleted BOOLEAN NOT NULL DEFAULT FALSE, ownership_change_no VARCHAR(32))");
            platformJdbc.execute("CREATE TABLE mch_store(tenant_no VARCHAR(16), store_no VARCHAR(16) PRIMARY KEY,"
                    + " entity_no VARCHAR(16), deleted BOOLEAN NOT NULL DEFAULT FALSE, ownership_change_no VARCHAR(32))");
            platformJdbc.update("INSERT INTO mch_entity(tenant_no, entity_no) VALUES ('MAIN','E1')");
            platformJdbc.update("INSERT INTO mch_store(tenant_no, store_no, entity_no) VALUES ('MAIN','S1','E1')");
            var jdbc = new JdbcTemplate(ds);
            try {
                copyTables(root, jdbc, generate);
            } catch (Exception failure) {
                drop();
                throw failure;
            }
            // 旧链里 NOT NULL 无默认、设计 DDL 里可空或有默认的列（created_at、created_by、报价金额列…），
            // 按 05-n_trade.sql 的列定义放宽：设计路径的写入不带这些列
            String design = Files.readString(Path.of(System.getProperty("user.dir")).getParent().getParent()
                    .resolve("docs/technical/design/schema/ddl/05-n_trade.sql"));
            // 指定终端收款尝试表（2026-12-10 新增）：模板库还没有，按设计 DDL 原样建
            var terminalDdl = Pattern.compile("CREATE TABLE `ord_terminal_payment` \\(.*?\\n\\) ENGINE[^;]*", Pattern.DOTALL)
                    .matcher(design);
            if (terminalDdl.find()) jdbc.execute(terminalDdl.group());
            // 终端退款尝试表（S-7 新增）：同上，按设计 DDL 原样建
            var refundDdl = Pattern.compile("CREATE TABLE `ord_terminal_refund` \\(.*?\\n\\) ENGINE[^;]*", Pattern.DOTALL)
                    .matcher(design);
            if (refundDdl.find()) jdbc.execute(refundDdl.group());
            // 订单改造 C8：统一退款的计划借退款义务表，按设计 DDL 原样建
            var obligationDdl = Pattern.compile("CREATE TABLE `ord_refund_obligation` \\(.*?\\n\\) ENGINE[^;]*",
                    Pattern.DOTALL).matcher(design);
            if (obligationDdl.find()) jdbc.execute(obligationDdl.group());
            // 云端挂单表：模板库没有，按模块迁移原样建
            try (var hold = StoreOrderMysqlTest.class.getResourceAsStream("/db/n_trade/V7__pos_hold.sql")) {
                jdbc.execute(new String(hold.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            // 店内备注列：模板库还没有时按模块迁移补上
            if (jdbc.queryForList("SHOW COLUMNS FROM ord_store_order LIKE 'store_remark'").isEmpty()) {
                try (var remark = StoreOrderMysqlTest.class.getResourceAsStream(
                        "/db/n_trade/V18__store_order_store_remark.sql")) {
                    jdbc.execute(new String(remark.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            // 操作纪录代号两列：同上
            if (jdbc.queryForList("SHOW COLUMNS FROM ord_status_log LIKE 'action_code'").isEmpty()) {
                try (var action = StoreOrderMysqlTest.class.getResourceAsStream(
                        "/db/n_trade/V25__status_log_action.sql")) {
                    jdbc.execute(new String(action.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            // 优惠名称列：同上
            if (jdbc.queryForList("SHOW COLUMNS FROM ord_price_quote_allocation LIKE 'benefit_name'").isEmpty()) {
                try (var name = StoreOrderMysqlTest.class.getResourceAsStream(
                        "/db/n_trade/V21__quote_allocation_benefit_name.sql")) {
                    jdbc.execute(new String(name.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            // 待交付单元（TDD-付清后按商品种类交接 步骤 2）：同上，按设计 DDL 原样建
            var unitDdl = Pattern.compile("CREATE TABLE `ord_fulfillment_unit` \\(.*?\\n\\) ENGINE[^;]*", Pattern.DOTALL)
                    .matcher(design);
            if (unitDdl.find()) jdbc.execute(unitDdl.group());
            // 统一号码工具的计数器（22 号 D1，基础库的 sys_number_range；这里与交易表同库即可）
            jdbc.execute("CREATE TABLE sys_number_range(range_key varchar(255) PRIMARY KEY, next_value bigint NOT NULL,"
                    + " sealed boolean NOT NULL DEFAULT FALSE)");
            for (var col : jdbc.queryForList("SELECT table_name t, column_name c FROM information_schema.columns"
                    + " WHERE table_schema=DATABASE() AND is_nullable='NO' AND column_default IS NULL"
                    + " AND extra NOT LIKE '%auto_increment%'")) {
                var table = Pattern.compile("CREATE TABLE `" + col.get("t") + "` \\((.*?)\\n\\) ENGINE", Pattern.DOTALL)
                        .matcher(design);
                if (!table.find()) continue;
                var def = Pattern.compile("^\\s*`" + col.get("c") + "`\\s+(.*?)(\\s+COMMENT\\s+'.*)?,?$", Pattern.MULTILINE)
                        .matcher(table.group(1));
                if (def.find() && (def.group(1).contains("DEFAULT") || !def.group(1).contains("NOT NULL"))) {
                    jdbc.execute("ALTER TABLE " + col.get("t") + " MODIFY `" + col.get("c") + "` " + def.group(1));
                }
            }
            // 旧链留下的 CHECK（如 V602/V615/V693 的 ck_counter_order_party：散客单不得带 user_no；报价表 23 条 _chk_N）
            // 设计 DDL 里没有，门店会员单、设计报价行都会撞上；设计里有的同名约束保留
            for (var check : jdbc.queryForList("SELECT table_name t, constraint_name c FROM information_schema"
                    + ".table_constraints WHERE table_schema=DATABASE() AND constraint_type='CHECK'")) {
                if (!design.contains("CONSTRAINT `" + check.get("c") + "`")) {
                    jdbc.execute("ALTER TABLE " + check.get("t") + " DROP CHECK `" + check.get("c") + "`");
                }
            }
            jdbc.update("INSERT INTO mch_role(entity_no,role_code,name,perms,builtin,tenant_no,created_at,updated_at)"
                    + " VALUES ('*','MANAGER','店长','[\"biz:order:view\", \"biz:order:create\", \"biz:order:reprice\","
                    + " \"biz:invoice:tax-override\"]',1,'MAIN',NOW(),NOW()),"
                    + " ('*','CLERK','店员','[\"biz:invoice:read\", \"biz:order:create\"]',1,'MAIN',NOW(),NOW())");
            String numbering = new ClassPathResource("db/migration/V542__document_numbers.sql")
                    .getContentAsString(StandardCharsets.UTF_8);
            for (String statement : numbering.replaceAll("(?m)^--.*$", "").split(";")) {
                if (!statement.isBlank()) jdbc.execute(statement);
            }
            // 门店交易库把 SKU 定价策略并进了 prd_sku（tax_class / promotion_eligible），门店由商品归属给出；
            // 模板库还是旧结构，这里只建策略读取用到的列
            jdbc.execute("CREATE TABLE prd_goods(id BIGINT AUTO_INCREMENT PRIMARY KEY,goods_no VARCHAR(32),"
                    + "entity_no VARCHAR(32),store_no VARCHAR(32),tenant_no VARCHAR(32),deleted TINYINT DEFAULT 0)");
            jdbc.execute("CREATE TABLE prd_sku(id BIGINT AUTO_INCREMENT PRIMARY KEY,sku_no VARCHAR(32),"
                    + "goods_no VARCHAR(32),entity_no VARCHAR(32),market VARCHAR(8),tenant_no VARCHAR(32),"
                    + "tax_class VARCHAR(24),promotion_eligible TINYINT,version BIGINT NOT NULL DEFAULT 0,"
                    + "deleted TINYINT DEFAULT 0)");
            jdbc.update("INSERT INTO prd_goods(goods_no,entity_no,store_no,tenant_no) VALUES"
                    + " ('G-A','E1','S1','MAIN'),('G-X','E1','S1','MAIN'),"
                    + "('G-S','E1','S1','MAIN'),('G-C','E1','S1','MAIN')");
            jdbc.update("INSERT INTO prd_sku(sku_no,goods_no,entity_no,market,tenant_no,tax_class,promotion_eligible,"
                    + "version) VALUES ('SKU-A','G-A','E1','CN','MAIN','STANDARD',1,1),"
                    + " ('SKU-X','G-X','E1','CN','MAIN','OUT_OF_SCOPE',1,1),"
                    + "('SKU-S','G-S','E1','CN','MAIN','STANDARD',1,1),('SKU-C','G-C','E1','CN','MAIN','STANDARD',1,1)");
            return ds;
        }

        /** 删掉随机库；同一个 JVM 里后面的测试类再要时重新建 */
        static synchronized void drop() {
            if (!created) return;
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(URL, USER, PASS));
            jdbc.execute("DROP DATABASE " + SCHEMA);
            jdbc.execute("DROP DATABASE IF EXISTS " + SCHEMA + "_platform");
            created = false;
            ds = null;
            platform = null;
        }
    }

    @AfterAll
    static void dropSchema() {
        Db.drop();
    }

    /** 发票域替身：预存买受人与有效发票；载具号格式不对按发票域的口径回 26004（真实校验在 TwBuyerRules） */
    /** 餐饮那边按桌号找到的结帐单 */
    static final class FakeTableBills implements ai.neargo.shop.spi.trade.OfflineTableBillPort {
        final Map<String, String> byTable = new ConcurrentHashMap<>();
        final List<PaidTable> asked = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public java.util.Optional<String> storeOrderOf(PaidTable paid) {
            asked.add(paid);
            return java.util.Optional.ofNullable(byTable.get(paid.tableCode()));
        }
    }

    /**
     * 券端口替身：只按券主人的约定行事 —— 一张券同一时刻只能被一张单占着，退回后才能再用。
     * 真实的占用（锁券行、占用意图、提交后转用掉）由 {@code MerchantCouponTemplateFlowTest} 覆盖，这里只验交易侧何时调、被拒后怎么收场。
     */
    static final class FakeCoupons implements ai.neargo.shop.spi.marketing.CouponPort {
        final Map<String, Long> amounts = new ConcurrentHashMap<>();
        final Map<String, String> usedBy = new ConcurrentHashMap<>();

        @Override
        public Allocation allocate(String userNo, String couponNo, List<MerchantAmount> groups) {
            Long off = amounts.get(couponNo);
            if (off == null || usedBy.containsKey(couponNo)) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
            var group = groups.getFirst();
            return new Allocation(off, true, List.of(new MerchantDiscount(group.merchantNo(), off, group.storeNo())),
                    "券 " + couponNo);
        }

        @Override
        public void markUsed(String userNo, String couponNo, String orderNo, Allocation allocation) {
            if (usedBy.putIfAbsent(couponNo, orderNo) != null) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
        }

        @Override
        public void release(String orderNo) {
            usedBy.values().removeIf(orderNo::equals);
        }
    }

    /** 库存端口替身：记下每次调用（PLATFORM 的真实锁 / 扣 / 放已由商品域测试覆盖，这里只验交易侧何时调） */
    static final class FakeStock implements StockPort {
        final List<String> calls = java.util.Collections.synchronizedList(new ArrayList<>());
        final java.util.Set<String> shortSkus = ConcurrentHashMap.newKeySet();

        /** 仍是 LOCKED 的锁；confirm / release 只对它们生效（与平台实现同语义：没锁、已结的调用是空操作） */
        final java.util.Set<String> locked = ConcurrentHashMap.newKeySet();
        final java.util.Set<String> settled = ConcurrentHashMap.newKeySet();

        /** 提到这张单的调用，按发生顺序；对已结的锁再调会记成 {@code again:}，用来抓重复扣 */
        List<String> callsOf(String no) {
            synchronized (calls) {
                return calls.stream().filter(c -> c.contains(no)).toList();
            }
        }

        private void settle(String verb, String lockNo) {
            if (locked.remove(lockNo)) {
                settled.add(lockNo);
                calls.add(verb + ":" + lockNo);
            } else if (settled.contains(lockNo)) {
                calls.add("again-" + verb + ":" + lockNo);
            }
        }

        private static String lines(List<SkuQty> items) {
            return String.join(",", items.stream().map(i -> i.skuNo() + "*" + i.qty() + "@" + i.storeNo()).toList());
        }

        @Override public List<String> lock(String lockNo, List<SkuQty> items) {
            var failed = items.stream().map(SkuQty::skuNo).filter(shortSkus::contains).toList();
            if (!failed.isEmpty()) throw new ai.neargo.shop.product.port.StockPortImpl.PartialLockException(failed);
            calls.add("lock:" + lockNo + ":" + lines(items));
            locked.add(lockNo);
            return List.of();
        }
        @Override public void release(String lockNo) { settle("release", lockNo); }
        @Override public void confirm(String lockNo) { settle("confirm", lockNo); }
        @Override public void restoreSale(String restoreNo, String originalLockNo, List<SkuQty> items) {
            calls.add("restore:" + restoreNo + ":" + lines(items));
        }
        @Override public RestoreResult restore(String restoreNo, String originalOrderNo, List<SkuQty> items) {
            calls.add("restore:" + restoreNo + ":" + originalOrderNo + ":" + lines(items));
            return RestoreResult.COMPLETED;
        }
        @Override public void setOnHand(String skuNo, String storeNo, int onHand, String reason) { }
        @Override public int sellable(String skuNo, String storeNo) { return sellable(skuNo); }
        @Override public int sellable(String skuNo) { return shortSkus.contains(skuNo) ? 0 : Integer.MAX_VALUE; }
    }

    static final class FakeInvoices implements InvoicePort {
        final Map<String, Buyer> buyers = new ConcurrentHashMap<>();
        final Map<String, InvoiceReceipt> active = new ConcurrentHashMap<>();
        final Map<String, Buyer> issuedBuyers = new ConcurrentHashMap<>();
        /** 开票时已经扣掉的退款 */
        final Map<String, Long> deducted = new ConcurrentHashMap<>();
        final Map<String, StoreItem> items = new ConcurrentHashMap<>();
        volatile StoreSettings settings = new StoreSettings(null, "MANUAL");
        /** 开票前按真实发票来源读一遍：不 READY 抛 26002，与发票域同口径 */
        volatile SubOrderInvoiceSourcePortImpl source;
        Runnable beforeRememberBuyer = () -> {};

        @Override
        public InvoiceReceipt issue(Scope scope, String sourceType, String sourceNo, Buyer buyer) {
            var loaded = source.load(scope, sourceType, sourceNo);
            var receipt = new InvoiceReceipt("IV-" + sourceNo, "TW_EGUI", "AB00000002", "11512", "0000", "ISSUED",
                    false, loaded.currency(), loaded.totalMinor());
            active.put(sourceNo, receipt);
            deducted.put(sourceNo, -loaded.lines().stream().filter(l -> InvoiceSourcePort.Line.isRefund(
                    l.sourceLineRef())).mapToLong(InvoiceSourcePort.Line::amountMinor).sum());
            issuedBuyers.put(sourceNo, buyer);
            return receipt;
        }

        @Override
        public StoreSettings storeSettings(Scope scope) {
            return settings;
        }

        @Override
        public Optional<StoreItem> defaultStoreItem(Scope scope) {
            return Optional.ofNullable(items.get("DEFAULT"));
        }

        @Override
        public Optional<StoreItem> storeItem(Scope scope, String storeItemNo) {
            return Optional.ofNullable(items.get(storeItemNo));
        }

        @Override
        public Optional<InvoiceReceipt> activeOf(Scope scope, String sourceType, String sourceNo) {
            return Optional.ofNullable(active.get(sourceNo));
        }

        @Override
        public void rememberBuyer(Scope scope, String sourceType, String sourceNo, Buyer buyer) {
            beforeRememberBuyer.run();
            if (buyer.carrierId() != null && !buyer.carrierId().matches("/[0-9A-Z.+-]{7}"))
                throw BizException.of(ErrorCode.INVOICE_BUYER_INVALID);
            buyers.put(sourceNo, buyer);
        }

        @Override
        public Optional<Buyer> rememberedBuyer(Scope scope, String sourceType, String sourceNo) {
            return Optional.ofNullable(buyers.get(sourceNo));
        }

        @Override
        public Optional<InvoiceReceipt> issueIfAutomatic(Scope scope, String sourceType, String sourceNo) {
            return Optional.empty();
        }

        /** 退款发票处理（真实规则在 InvoiceServiceMysqlTest 对发票域验）：有效票、退完且没折让过 → 作废，否则折让 */
        final Map<String, RefundAdjustment> adjusted = new ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicInteger adjustCalls = new java.util.concurrent.atomic.AtomicInteger();
        volatile RuntimeException adjustFailsOnce;

        @Override
        public RefundAdjustment adjustForRefund(Scope scope, String sourceType, String sourceNo, String refundNo,
                long refundMinor, long refundedThroughMinor, boolean full) {
            adjustCalls.incrementAndGet();
            var fail = adjustFailsOnce;
            if (fail != null) {
                adjustFailsOnce = null;
                throw fail;
            }
            var done = adjusted.get(refundNo);
            if (done != null) return done;
            var inv = active.get(sourceNo);
            if (inv == null || refundedThroughMinor <= deducted.getOrDefault(sourceNo, 0L)) {
                adjusted.put(refundNo, RefundAdjustment.none());
                return RefundAdjustment.none();
            }
            boolean allowedBefore = adjusted.values().stream().anyMatch(a -> inv.invoiceNo().equals(a.invoiceNo()));
            var result = full && !allowedBefore
                    ? new RefundAdjustment(RefundAdjustment.VOIDED, inv.invoiceNo(), null)
                    : new RefundAdjustment(RefundAdjustment.ALLOWANCE, inv.invoiceNo(), "AL-" + refundNo);
            if (RefundAdjustment.VOIDED.equals(result.action())) active.remove(sourceNo);
            adjusted.put(refundNo, result);
            return result;
        }

        @Override
        public Optional<RefundAdjustment> refundAdjustment(Scope scope, String sourceType, String sourceNo,
                String refundNo, long refundedThroughMinor) {
            if (active.containsKey(sourceNo) && refundedThroughMinor <= deducted.getOrDefault(sourceNo, 0L))
                return Optional.of(RefundAdjustment.none());
            return Optional.ofNullable(adjusted.get(refundNo));
        }
    }

    /** 支付域替身：已成功的收款码 / 付款链接支付单（内嵌形态由 PaidCollectionPortImpl 读 pay_order） */
    static final class FakeCollections implements PaidCollectionPort {
        final Map<String, PaidCollection> byNo = new ConcurrentHashMap<>();

        @Override
        public Optional<PaidCollection> paidCollection(String payOrderNo) {
            return Optional.ofNullable(byNo.get(payOrderNo));
        }
    }

    /** 支付服务替身：按尝试号（outOrderNo）幂等建单，可置拒绝 / 超时 / 关单结果不明，手动置已付或过期 */
    /** 订单改造 C8：near-pay 原路退；同一个外部退款号回同一笔 */
    static final class FakeCollectionRefunds implements ai.neargo.shop.spi.pay.CollectionRefundPort {
        interface Event {
            void at(String payOrderNo, String refundNo, long amountMinor);
        }

        /** 应答之前先到的退款事件 */
        volatile Event arrives;
        final List<String> calls = new java.util.concurrent.CopyOnWriteArrayList<>();
        volatile String status = "PROCESSING";
        volatile RuntimeException fails;
        volatile String failCode, pending;
        /** 同一个外部退款号的终局（已退 / 失败）near-pay 会记住，重发回同一个结果；测试也可以直接改（模拟 near-pay 改判） */
        final Map<String, String> byOut = new java.util.concurrent.ConcurrentHashMap<>();

        @Override
        public Result refund(String storeNo, String operatorNo, String payOrderNo, long amountMinor, String reason,
                             String outRefundNo) {
            calls.add(payOrderNo + "/" + amountMinor + "/" + outRefundNo);
            if (arrives != null) arrives.at(payOrderNo, "RF-" + outRefundNo.substring(3, 13), amountMinor);
            if (fails != null) throw fails;
            return new Result("RF-" + outRefundNo.substring(3, 13), settled(outRefundNo), 1_765_400_000_000L, failCode, pending);
        }

        private String settled(String outRefundNo) {
            String now = byOut.getOrDefault(outRefundNo, status);
            if ("SUCCEEDED".equals(now) || "FAILED".equals(now)) byOut.putIfAbsent(outRefundNo, now);
            return now;
        }

        @Override
        public Result refundOnline(boolean industry, String payOrderNo, long amountMinor, String outRefundNo,
                                   String operatorNo, String reason) {
            return refundLateOnline("ONLINE", payOrderNo, amountMinor, outRefundNo, operatorNo, reason);
        }

        @Override
        public Result refundLateOnline(String bizType, String payOrderNo, long amountMinor, String outRefundNo,
                                       String operatorNo, String reason) {
            calls.add(bizType + "/" + payOrderNo + "/" + amountMinor + "/" + outRefundNo);
            return new Result("RF-" + outRefundNo.substring(3, 13), settled(outRefundNo), null, failCode, pending);
        }
    }

    /** 订单改造 C6：支付服务那边的收款码 / 付款链接 */
    /** ADR-071：收款码 / 付款链接在 near-pay 的现状与作废 */
    static final class FakeCollectionStatuses implements ai.neargo.shop.spi.pay.CollectionStatusPort {
        final Map<String, Status> byPayOrder = new java.util.concurrent.ConcurrentHashMap<>();
        boolean unreachable;
        final List<String> voided = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<String> asked = new java.util.concurrent.CopyOnWriteArrayList<>();
        volatile boolean voidable = true;

        void clear() {
            unreachable = false;
            asked.clear();
            byPayOrder.clear();
            voided.clear();
            voidable = true;
        }

        @Override
        public java.util.Optional<Status> status(String storeNo, String storeOrderNo, String payOrderNo) {
            asked.add(payOrderNo);
            if (unreachable) throw new IllegalStateException("pay service down");
            return java.util.Optional.ofNullable(byPayOrder.get(payOrderNo));
        }

        @Override
        public boolean voidOne(String storeNo, String payOrderNo, String operatorNo) {
            if (unreachable) throw new IllegalStateException("pay service down");
            voided.add(payOrderNo);
            if (voidable) byPayOrder.put(payOrderNo, new Status(VOIDED, null));
            return voidable;
        }
    }

    static final class FakeOpenCollections implements ai.neargo.shop.spi.pay.OpenCollectionPort {
        final List<String> voided = new java.util.concurrent.CopyOnWriteArrayList<>();
        volatile boolean clear = true;

        @Override
        public boolean voidOpen(String storeNo, String storeOrderNo, String operatorNo) {
            voided.add(storeNo + "/" + storeOrderNo + "/" + operatorNo);
            return clear;
        }
    }

    static final class FakeTerminal implements StoreTerminalPaymentPort {
        final Map<String, Payment> byAttempt = new ConcurrentHashMap<>();
        final List<Create> creates = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile String rejectCode;
        volatile RuntimeException createFails;
        volatile boolean closeUnknown;
        volatile RuntimeException closeFails;
        /** 查这一笔时支付服务不可达 */
        volatile String queryFails;

        void clear() {
            queryFails = null;
            byAttempt.clear();
            creates.clear();
            rejectCode = null;
            createFails = null;
            closeUnknown = false;
            closeFails = null;
        }

        void pay(String attemptNo, long paid) {
            byAttempt.computeIfPresent(attemptNo, (k, p) -> new Payment(p.payOrderNo(), k, p.bizNo(), p.storeNo(),
                    "SUCCEEDED", p.amountMinor(), paid, p.currency(), "CARD", "TX-" + k));
        }

        /** 已付，且查单已返回 P3 卡资料（near-pay 补上查单字段之后的样子） */
        void payWithCard(String attemptNo, long paid, String brand, String last4, String auth, long paidAt) {
            byAttempt.computeIfPresent(attemptNo, (k, p) -> new Payment(p.payOrderNo(), k, p.bizNo(), p.storeNo(),
                    "SUCCEEDED", p.amountMinor(), paid, p.currency(), "CARD", "TX-" + k, "SUCCEEDED", auth,
                    new Card(brand, last4, "CHIP"), paidAt, 0L));
        }

        /** 已付，回查带了实际付款方式（06 号契约 §7.3；钱包没有卡资料） */
        void payBy(String attemptNo, long paid, String paymentMethod) {
            byAttempt.computeIfPresent(attemptNo, (k, p) -> new Payment(p.payOrderNo(), k, p.bizNo(), p.storeNo(),
                    "SUCCEEDED", p.amountMinor(), paid, p.currency(), "NEWEBPAY", "TX-" + k, "SUCCEEDED", null, null,
                    null, 0L, null, paymentMethod));
        }

        /** 已付，回查带了终端号（契约修订后 near-pay 查单返回 terminalNo） */
        void payOn(String attemptNo, long paid, String terminalNo) {
            byAttempt.computeIfPresent(attemptNo, (k, p) -> new Payment(p.payOrderNo(), k, p.bizNo(), p.storeNo(),
                    "SUCCEEDED", p.amountMinor(), paid, p.currency(), "CARD", "TX-" + k, "SUCCEEDED", null, null, null,
                    0L, terminalNo));
        }

        /** 支付服务那边已退款：原单状态与（可选）已退累计 */
        void refund(String attemptNo, String orderStatus, Long refundedMinor) {
            byAttempt.computeIfPresent(attemptNo, (k, p) -> new Payment(p.payOrderNo(), k, p.bizNo(), p.storeNo(),
                    "SUCCEEDED", p.amountMinor(), p.paidMinor(), p.currency(), p.payChannel(), p.channelTradeNo(),
                    orderStatus, p.authCode(), p.card(), p.paidAt(), refundedMinor));
        }

        void expire(String attemptNo) {
            byAttempt.computeIfPresent(attemptNo, (k, p) -> new Payment(p.payOrderNo(), k, p.bizNo(), p.storeNo(),
                    "CLOSED", p.amountMinor(), 0, p.currency(), null, null));
        }

        @Override
        public Created create(Create c) {
            creates.add(c);
            if (createFails != null) throw createFails;
            if (rejectCode != null) return new Created(null, rejectCode);
            return new Created(byAttempt.computeIfAbsent(c.attemptNo(), k -> new Payment("PYO-" + k, k, c.subOrderNo(),
                    c.storeNo(), "PENDING", c.amountMinor(), 0, c.currency(), null, null)), null);
        }

        @Override
        public Optional<Payment> query(String entityNo, String storeNo, String payOrderNo, String attemptNo) {
            if (attemptNo.equals(queryFails)) throw new IllegalStateException("near-pay 不可达");
            return Optional.ofNullable(byAttempt.get(attemptNo));
        }

        /** 带 refresh 查过的尝试号（AS-5：只有补偿对账带） */
        final List<String> refreshed = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public Optional<Payment> query(String entityNo, String storeNo, String payOrderNo, String attemptNo, boolean refresh) {
            if (refresh) refreshed.add(attemptNo);
            return query(entityNo, storeNo, payOrderNo, attemptNo);
        }

        @Override
        public Optional<Payment> close(String entityNo, String storeNo, String payOrderNo, String attemptNo) {
            if (closeFails != null) throw closeFails;
            if (closeUnknown) return Optional.empty();
            var p = byAttempt.get(attemptNo);
            if (p == null) return Optional.of(Payment.notFound(payOrderNo, attemptNo));
            if (p.paid()) return Optional.of(p);
            expire(attemptNo);
            return Optional.of(byAttempt.get(attemptNo));
        }
    }

    /** near-pay 退款预建替身：按 outRefundNo 幂等（同 near-pay），AUTO 判成 REFUND、要刷卡 */
    static final class FakeRefunds implements StoreTerminalRefundPort {
        final List<Prepare> prepares = java.util.Collections.synchronizedList(new ArrayList<>());
        final Map<String, Prepared> byOut = new ConcurrentHashMap<>();
        final Map<String, Status> remote = new ConcurrentHashMap<>();
        volatile BizException reject;
        volatile RuntimeException fails;
        volatile RuntimeException queryFails;
        /** near-pay 说不用刷卡（钱包单、CARD_WEB，06 号契约 §7.4）；空 = 按 kind（REFUND 要刷卡） */
        volatile Boolean needCard;

        void clear() {
            prepares.clear();
            byOut.clear();
            remote.clear();
            reject = null;
            fails = null;
            queryFails = null;
            needCard = null;
        }

        @Override
        public Prepared prepare(Prepare c) {
            prepares.add(c);
            if (fails != null) throw fails;
            if (reject != null) throw reject;
            String kind = "AUTO".equals(c.kind()) ? "REFUND" : c.kind();
            return byOut.computeIfAbsent(c.outRefundNo(), k -> new Prepared("RF-" + k, "RF-" + k, kind,
                    needCard != null ? needCard : "REFUND".equals(kind), c.amountMinor(),
                    java.time.Instant.now().plusSeconds(1800)));
        }

        @Override
        public Optional<Status> query(String entityNo, String refundNo, String outRefundNo) {
            if (queryFails != null) throw queryFails;
            return Optional.ofNullable(remote.get(refundNo != null ? refundNo : "RF-" + outRefundNo));
        }
    }

    /** 店长授权单替身：一次性，对不上抛 MANAGER_GRANT_INVALID */
    static final class FakeGrants implements ManagerGrantPort {
        final Map<String, String> byNo = new ConcurrentHashMap<>();
        final List<String> consumed = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public Approval consume(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
                String usedBy) {
            String approver = byNo.remove(grantNo);
            if (approver == null) throw BizException.of(ErrorCode.MANAGER_GRANT_INVALID);
            consumed.add(String.join("|", merchantNo, storeNo, grantNo, perm, requesterNo,
                    usedBy.startsWith(BizKey.TERMINAL_REFUND_ATTEMPT) ? "TRA" : usedBy));
            return new Approval(grantNo, approver);
        }

        @Override
        public Approval consumeFor(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
                String usedBy, String orderNo, long amountMinor) {
            throw new AssertionError("零售退款不走打折授权");
        }
    }

    @Configuration
    @MapperScan(basePackageClasses = TerminalPaymentMapper.class,
            markerInterface = ai.neargo.shop.common.config.TradeTableMapper.class, sqlSessionFactoryRef = "sqlSessionFactory",
            nameGenerator = org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator.class)
    @MapperScan(basePackageClasses = {OrderMapper.class, SkuSqlMapper.class, SysOutboxMapper.class},
            markerInterface = BaseMapper.class,
            sqlSessionFactoryRef = "sqlSessionFactory")
    @MapperScan(basePackageClasses = PosActivitySaleMapper.class, annotationClass = org.apache.ibatis.annotations.Mapper.class,
            sqlSessionFactoryRef = "sqlSessionFactory")
    @MapperScan(basePackageClasses = OfflinePaymentMapper.class,
            markerInterface = ai.neargo.shop.common.config.TradeSqlMapper.class, sqlSessionFactoryRef = "sqlSessionFactory")
    // 门店交易库生成的商品 Mapper（定价策略服务用），按全限定名起 bean 名，不与其他模块的同名 Mapper 冲突
    @MapperScan(basePackageClasses = ai.neargo.shop.store.mapper.GoodsMappers.class,
            markerInterface = ai.neargo.shop.common.config.ProductTableMapper.class, sqlSessionFactoryRef = "sqlSessionFactory",
            nameGenerator = org.springframework.context.annotation.FullyQualifiedAnnotationBeanNameGenerator.class)
    static class Config {
        // 订单改造 K2：付清、退完、取消经状态机（TradeStatusWriter）
        @Bean
        org.mybatis.spring.mapper.MapperFactoryBean<RefundLedgerMapper> refundLedgerMapper(
                SqlSessionFactory f) {
            var b = new org.mybatis.spring.mapper.MapperFactoryBean<>(RefundLedgerMapper.class);
            b.setSqlSessionFactory(f);
            return b;
        }

        @Bean
        org.mybatis.spring.mapper.MapperFactoryBean<ai.neargo.shop.trade.order.mapper.StatusCasMapper> statusCasMapper(
                SqlSessionFactory f) {
            var b = new org.mybatis.spring.mapper.MapperFactoryBean<>(ai.neargo.shop.trade.order.mapper.StatusCasMapper.class);
            b.setSqlSessionFactory(f);
            return b;
        }

        @Bean
        org.mybatis.spring.mapper.MapperFactoryBean<ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper> orderStatusLogMapper(
                SqlSessionFactory f) {
            var b = new org.mybatis.spring.mapper.MapperFactoryBean<>(ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper.class);
            b.setSqlSessionFactory(f);
            return b;
        }

        // 到店服务单按行退款：把退掉的份数记到订单行上
        @Bean
        org.mybatis.spring.mapper.MapperFactoryBean<ai.neargo.shop.trade.order.mapper.OrderItemMapper> refundItemMapper(
                SqlSessionFactory f) {
            var b = new org.mybatis.spring.mapper.MapperFactoryBean<>(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class);
            b.setSqlSessionFactory(f);
            return b;
        }

        // 付清后按商品种类交接：付清时登记待交付
        @Bean
        OrderLineDelivery orderLineDelivery(ai.neargo.shop.trade.order.mapper.OrderItemMapper items,
                FulfillmentUnitMapper units) {
            return new OrderLineDelivery(items, units);
        }

        @Bean
        IndustryLineProgress industryLineProgress(ai.neargo.shop.trade.order.mapper.OrderItemMapper items,
                FulfillmentUnitMapper units) {
            return new IndustryLineProgress(items, units);
        }

        @Bean
        ai.neargo.shop.trade.service.impl.ServiceLineRefunds serviceLineRefunds(
                ai.neargo.shop.trade.order.mapper.OrderItemMapper items,
                ai.neargo.shop.trade.mapper.StoreOrderRefundMapper plans,
                IndustryLineProgress progress,
                ai.neargo.shop.trade.order.mapper.StatusCasMapper locks,
                ai.neargo.shop.trade.order.transition.TradeStatusWriter writer, OutboxEventBus events,
                ai.neargo.shop.common.CashSteps cashSteps) {
            return new ai.neargo.shop.trade.service.impl.ServiceLineRefunds(items, plans, progress, locks, writer, events,
                    cashSteps);
        }

        @Bean
        ai.neargo.shop.trade.order.printing.service.OrderPrintFactService orderPrintFacts() {
            return mock(ai.neargo.shop.trade.order.printing.service.OrderPrintFactService.class);
        }

        // 订单改造 K3：付清后在同一事务里刷新门店订单投影列（pay_state 等），单店新单没有合并支付单可抄
        @Bean
        org.mybatis.spring.mapper.MapperFactoryBean<ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper> storeOrderProjectionMapper(
                SqlSessionFactory f) {
            var b = new org.mybatis.spring.mapper.MapperFactoryBean<>(ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper.class);
            b.setSqlSessionFactory(f);
            return b;
        }

        @Bean
        ai.neargo.shop.trade.order.projection.StoreOrderProjection storeOrderProjection(
                ai.neargo.shop.trade.order.mapper.StoreOrderProjectionMapper m) {
            return new ai.neargo.shop.trade.order.projection.StoreOrderProjection(m);
        }

        @Bean
        ai.neargo.shop.trade.order.transition.TradeStatusWriter tradeStatusWriter(
                ai.neargo.shop.trade.order.mapper.StatusCasMapper cas, ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper logs) {
            return new ai.neargo.shop.trade.order.transition.TradeStatusWriter(cas, logs);
        }

        @Bean tools.jackson.databind.ObjectMapper objectMapper() {
            return tools.jackson.databind.json.JsonMapper.builder().build();
        }

        /** 停售与限量有自己的连库测试（SaleRestrictionMysqlTest），这里一律当没设 */
        @Bean
        ai.neargo.shop.spi.product.SaleRestrictionPort saleRestrictions() {
            return mock(ai.neargo.shop.spi.product.SaleRestrictionPort.class);
        }
        @Bean OrderActivityService posActivityPort() { return mock(OrderActivityService.class); }
        @Bean FakeCoupons coupons() { return new FakeCoupons(); }
        @Bean
        ai.neargo.shop.spi.marketing.OrderBenefitPort orderBenefits(OrderActivityService activities, FakeCoupons coupons,
                ai.neargo.shop.common.CashSteps cashSteps) {
            return new ai.neargo.shop.promotion.port.OrderBenefitPortImpl(activities, coupons, cashSteps,
                    mock(ai.neargo.shop.spi.member.MemberQueryPort.class));
        }

        @Bean
        ai.neargo.shop.common.CashSteps cashSteps() {
            var markets = mock(MarketPort.class);
            when(markets.all()).thenReturn(List.of(
                    new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true)));
            return new ai.neargo.shop.common.CashSteps(markets);
        }

        @Bean
        ai.neargo.shop.trade.service.CounterQuoteService counterQuotes(
                ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper quotes, GoodsQueryPort goods,
                ai.neargo.shop.spi.product.SaleRestrictionPort saleRestrictions,
                ai.neargo.shop.spi.marketing.OrderBenefitPort benefits, PosSaleMemberPort members, StoreOrderService orders,
                PosHoldService holds, tools.jackson.databind.ObjectMapper json, ai.neargo.shop.common.CashSteps cashSteps,
                PlatformTransactionManager tx) {
            return new ai.neargo.shop.trade.service.impl.CounterQuoteServiceImpl(quotes, goods, saleRestrictions, benefits,
                    members, orders, holds, json, cashSteps, tx, 300);
        }

        @Bean
        PosHoldService posHolds(PosHoldMapper holds, GoodsQueryPort goods, StoreOrderService orders,
                OfflineRecordService records, tools.jackson.databind.ObjectMapper json) {
            return new PosHoldServiceImpl(holds, goods, orders, records, json, mock(MerchantQueryPort.class));
        }

        /** 商品快照替身：建单主干与柜台试算读同一份门店现价 */
        @Bean
        GoodsQueryPort goods() {
            var goods = mock(GoodsQueryPort.class);
            when(goods.snapshot(anyList(), anyMap())).thenAnswer(inv -> {
                var out = new java.util.HashMap<String, SkuSnapshot>();
                for (String no : inv.<List<String>>getArgument(0)) {
                    switch (no) {
                        case "SKU-A" -> out.put(no, snapshot(no, "G-A", "S1", "Test Tissue", 2500));
                        case "SKU-X" -> out.put(no, snapshot(no, "G-X", "S1", "Imported Tea", 600));
                        case "SKU-S" -> out.put(no, snapshot(no, "G-S", "S1", "Wash", 300, GoodsTypes.SERVICE));
                        case "SKU-C" -> out.put(no, snapshot(no, "G-C", "S1", "Ten Washes", 5000, GoodsTypes.CARD));
                        case "SKU-OTHER-STORE" -> out.put(no, snapshot(no, "G-O", "S9", "Elsewhere", 100));
                        default -> { }
                    }
                }
                return out;
            });
            return goods;
        }
        @Bean PosSaleMemberPort posSaleMemberPort() { return mock(PosSaleMemberPort.class); }
        @Bean
        DataSource dataSource() throws Exception {
            return Db.dataSource();
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource ds) throws Exception {
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            var global = new GlobalConfig();
            global.setMetaObjectHandler(new AuditMetaObjectHandler());
            factory.setGlobalConfig(global);
            // 与生产 PrimaryPersistenceConfiguration 同一个乐观锁插件：现金记录作废 / 更正靠 @Version
            var interceptor = new MybatisPlusInterceptor();
            // 数据域也与生产同一个插件：没有登录人就不过滤
            var scopes = new DataScopeTableRegistry();
            scopes.register("ord_store_order", Map.of(ScopeDim.MERCHANT, "entity_no"));
            interceptor.addInnerInterceptor(new DataPermissionInterceptor(new DataScopeHandler(scopes)));
            interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
            factory.setPlugins(interceptor, new SqlCounter());
            return factory.getObject();
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        JdbcTemplate jdbcTemplate(DataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        FakeInvoices invoices() {
            return new FakeInvoices();
        }

        @Bean
        SubOrderInvoiceSourcePortImpl invoiceSource(SubOrderMapper subs, OrderMapper orders, OrderItemMapper items,
                IndustryOrderSourceMapper bindings, PriceQuoteLineMapper quoteLines, FakeInvoices invoices,
                ai.neargo.shop.common.CashSteps cashSteps) {
            var source = new SubOrderInvoiceSourcePortImpl(subs, orders, items, bindings, quoteLines, null,
                    tools.jackson.databind.json.JsonMapper.builder().build(), cashSteps);
            invoices.source = source;
            return source;
        }

        @Bean
        FakeTableBills tableBills() {
            return new FakeTableBills();
        }

        @Bean
        FakeStock stock() {
            return new FakeStock();
        }

        @Bean
        FakeTerminal terminalPay() {
            return new FakeTerminal();
        }

        @Bean
        ai.neargo.shop.trade.service.OrderPageQueryService storeOrderQueries(SubOrderMapper subs,
                ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper items, TerminalPaymentMapper attempts,
                ai.neargo.shop.trade.mapper.StoreOrderRefundMapper refundPlans,
                ai.neargo.shop.trade.mapper.OpsStoreOrderMapper details,
                ai.neargo.shop.trade.support.StoreCalendars calendars, OrderLineDelivery lineDelivery) {
            return new ai.neargo.shop.trade.service.impl.OrderPageQueryServiceImpl(subs, items, attempts, refundPlans,
                    details, calendars, lineDelivery, org.mockito.Mockito.mock(PaymentExceptionNotices.class),
                    new org.springframework.beans.factory.support.StaticListableBeanFactory(Map.of("directory",
                            mock(ai.neargo.shop.spi.user.OpsCustomerDirectoryPort.class)))
                            .getBeanProvider(ai.neargo.shop.spi.user.OpsCustomerDirectoryPort.class));
        }

        @Bean
        ai.neargo.shop.trade.service.MoneySummaryService moneySummaries(
                ai.neargo.shop.trade.mapper.MoneySummaryMapper mapper,
                ai.neargo.shop.trade.support.StoreCalendars calendars) {
            return new ai.neargo.shop.trade.service.impl.MoneySummaryServiceImpl(mapper, calendars);
        }

        @Bean
        ai.neargo.shop.trade.support.StoreCalendars storeCalendars() {
            var merchants = mock(MerchantQueryPort.class);
            when(merchants.marketOf("E1")).thenReturn("TW");
            var markets = mock(MarketPort.class);
            when(markets.find("TW")).thenReturn(Optional.of(
                    new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true)));
            return new ai.neargo.shop.trade.support.StoreCalendars(merchants, markets);
        }

        @Bean
        FakeCollectionRefunds fakeCollectionRefunds() {
            return new FakeCollectionRefunds();
        }

        @Bean
        ai.neargo.shop.trade.service.AbnormalPaymentService abnormalPaymentService(OfflinePaymentMapper payments,
                ai.neargo.shop.trade.mapper.StoreOrderRefundMapper plans, StoreOrderSettlementService settlements,
                ObjectProvider<ai.neargo.shop.spi.pay.CollectionRefundPort> refunds) {
            return new ai.neargo.shop.trade.service.impl.AbnormalPaymentServiceImpl(payments, plans, settlements, refunds);
        }

        @Bean
        ai.neargo.shop.trade.service.StoreOrderRefundService storeOrderRefunds(SubOrderMapper subs,
                OfflinePaymentMapper payments, ai.neargo.shop.trade.mapper.StoreOrderRefundMapper plans,
                OrderItemMapper items, RefundLedgerMapper ledger,
                StoreOrderSettlementService settlements, StoreTerminalRefundService terminalRefunds,
                FakeCollectionRefunds collectionRefunds, ai.neargo.shop.trade.service.impl.ServiceLineRefunds serviceLines,
                ai.neargo.shop.common.CashSteps cashSteps, PlatformTransactionManager tx) {
            return new ai.neargo.shop.trade.service.impl.StoreOrderRefundServiceImpl(subs, payments, plans, items,
                    ledger, settlements,
                    new StaticListableBeanFactory(Map.of("t", terminalRefunds))
                            .getBeanProvider(StoreTerminalRefundService.class),
                    new StaticListableBeanFactory(Map.of("c", collectionRefunds))
                            .getBeanProvider(ai.neargo.shop.spi.pay.CollectionRefundPort.class),
                    serviceLines, cashSteps, tx, new StaticListableBeanFactory().getBeanProvider(java.time.Clock.class));
        }

        @Bean
        FakeOpenCollections fakeOpenCollections() {
            return new FakeOpenCollections();
        }

        @Bean
        FakeCollectionStatuses collectionStatuses() {
            return new FakeCollectionStatuses();
        }

        @Bean
        ai.neargo.shop.trade.service.CollectionAttempts collectionAttempts(TerminalPaymentMapper attempts, SubOrderMapper subs,
                StoreOrderSettlementService settlements, FakeCollectionStatuses statuses, PlatformTransactionManager tx) {
            return new ai.neargo.shop.trade.service.impl.CollectionAttemptsImpl(attempts, subs, settlements,
                    new StaticListableBeanFactory(Map.of("s", statuses))
                            .getBeanProvider(ai.neargo.shop.spi.pay.CollectionStatusPort.class), tx);
        }

        @Bean
        StoreTerminalPaymentService terminal(TerminalPaymentMapper attempts, OrderMapper orders, SubOrderMapper subs,
                OfflinePaymentMapper payments, StoreOrderSettlementService settlements, FakeTerminal terminalPay,
                ai.neargo.shop.trade.service.CollectionAttempts collections, ai.neargo.shop.common.CashSteps cashSteps,
                PlatformTransactionManager tx) {
            var service = new StoreTerminalPaymentServiceImpl(attempts, orders, subs, payments, settlements,
                    new StaticListableBeanFactory(Map.of("terminalPay", terminalPay))
                            .getBeanProvider(StoreTerminalPaymentPort.class), cashSteps, tx, 10);
            service.setSequenceNumbers(sequences(tx));
            service.setCollectionAttempts(collections);
            return service;
        }

        /** 22 号 D1：TPA、TRA 走统一号码工具（前缀 + yyMMdd + 6 位） */
        static CosIdSequences sequences(PlatformTransactionManager tx) {
            return new CosIdSequences(((DataSourceTransactionManager) tx).getDataSource(),
                    Clock.system(ZoneId.of("Asia/Taipei")));
        }

        @Bean
        FakeRefunds refundPay() {
            return new FakeRefunds();
        }

        @Bean
        FakeGrants grants() {
            return new FakeGrants();
        }

        @Bean
        StoreTerminalRefundService terminalRefunds(TerminalRefundMapper refunds, TerminalPaymentMapper attempts,
                OrderMapper orders, FakeRefunds refundPay, FakeGrants grants, StoreTerminalPaymentService terminal,
                ai.neargo.shop.common.CashSteps cashSteps, PlatformTransactionManager tx) {
            var service = new StoreTerminalRefundServiceImpl(refunds, attempts, orders,
                    new StaticListableBeanFactory(Map.of("refundPay", refundPay))
                            .getBeanProvider(StoreTerminalRefundPort.class),
                    new StaticListableBeanFactory(Map.of("grants", grants)).getBeanProvider(ManagerGrantPort.class),
                    new StaticListableBeanFactory(Map.of("terminal", terminal))
                            .getBeanProvider(StoreTerminalPaymentService.class), cashSteps, tx);
            service.setSequenceNumbers(sequences(tx));
            return service;
        }

        /** 储值付的那部分怎么退由会员营销库负责，另由 {@code StoredValueReturnMysqlTest} 测 */
        @Bean
        StoredValueReturnPort storedValueReturns() {
            return mock(StoredValueReturnPort.class);
        }

        @Bean
        FakeCollections payOrders() {
            return new FakeCollections();
        }

        @Bean
        OutboxEventBus outboxEventBus(SysOutboxMapper rows) {
            return new OutboxEventBus(rows, tools.jackson.databind.json.JsonMapper.builder().build(),
                    new StaticListableBeanFactory().getBeanProvider(OutboxPump.class));
        }

        @Bean
        SequenceNumbers sequenceNumbers(PlatformTransactionManager tx) {
            return sequences(tx);
        }

        @Bean
        StoreOrderSettlementService settlements(OrderMapper orders, SubOrderMapper subs, OfflinePaymentMapper payments,
                EventPublisher events, FakeCollections payOrders,
                ObjectProvider<InvoicePort> invoicePort, PlatformTransactionManager tx) {
            return new StoreOrderSettlementServiceImpl(orders, subs, payments, events,
                    new StaticListableBeanFactory(Map.of("payOrders", payOrders)).getBeanProvider(PaidCollectionPort.class),
                    invoicePort, tx);
        }

        @Bean
        OfflineRecordService cash(OfflinePaymentMapper payments, SubOrderMapper subs,
                PlatformTransactionManager tx) {
            var merchants = mock(MerchantQueryPort.class);
            when(merchants.marketOf("E1")).thenReturn("TW");
            var markets = mock(MarketPort.class);
            when(markets.find("TW")).thenReturn(Optional.of(
                    new MarketPort.MarketBrief("TW", "台灣", "TWD", 0, "Asia/Taipei", 1, true)));
            // setOwnershipWrites / setStoreSettlements 由容器按 @Autowired 注入
            return new OfflineRecordServiceImpl(payments, subs, merchants, markets, mock(UserQueryPort.class), tx);
        }

        @Bean
        StoreOwnershipWritePort ownershipWrites() {
            return new StoreOwnershipWritePort() {
                @Override public <T> T withStoreLock(String t, String e, String s, Supplier<T> write) { return write.get(); }
                @Override public void lockAndCheck(String t, String e, String s) { }
                @Override public void lockEntityAndCheck(String t, String e) { }
            };
        }

        @Bean
        InvoiceAutoIssueConsumer autoIssue(FakeInvoices invoices, SubOrderMapper subs, OrderMapper orders) {
            return new InvoiceAutoIssueConsumer(invoices, subs, orders,
                    tools.jackson.databind.json.JsonMapper.builder().build());
        }

        @Bean
        StoreOrderService storeOrders(OrderMapper orders, SubOrderMapper subs, OrderItemMapper items,
                InvoiceDataFillMapper fills, ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper goodsRows,
                ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper skuRows,
                PlatformTransactionManager tx, FakeInvoices invoices, StoreOrderSettlementService settlements,
                GoodsQueryPort goods) {
            var policyPort = new GoodsPricingPolicyPortImpl(new GoodsPricingPolicyServiceImpl(goodsRows, skuRows,
                    mock(RequestIdempotencyPortImpl.class), tx));
            var platformManager = new DataSourceTransactionManager(Db.platform);
            var ownership = new StoreOwnershipWritePortImpl(new JdbcTemplate(Db.ds), new JdbcTemplate(Db.platform),
                    platformManager);
            var provider = new StaticListableBeanFactory(Map.of("invoices", invoices)).getBeanProvider(InvoicePort.class);
            return new StoreOrderServiceImpl(orders, subs, items, fills, goods, policyPort, ownership, sequences(tx),
                    provider, tx, settlements);
        }

        private static SkuSnapshot snapshot(String skuNo, String goodsNo, String storeNo, String title, long price) {
            return snapshot(skuNo, goodsNo, storeNo, title, price, GoodsTypes.NORMAL);
        }

        private static SkuSnapshot snapshot(String skuNo, String goodsNo, String storeNo, String title, long price,
                String type) {
            return new SkuSnapshot(skuNo, goodsNo, "E1", title, null, null, type, null, price, 10, true,
                    new ArrayList<>(), null, null, null, null, null, storeNo);
        }
    }
}
