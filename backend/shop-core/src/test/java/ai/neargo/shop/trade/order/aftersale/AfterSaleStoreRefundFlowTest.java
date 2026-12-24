package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.promotion.port.OrderBenefitPortImpl;
import ai.neargo.shop.promotion.service.OrderActivityService;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.pay.CollectionRefundPort.Result;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.aftersale.AfterSaleRefundCompletion.Refunded;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleRefundMapper;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.RefundLedgerMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.printing.service.OrderPrintFactService;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.BasicRefundPolicy;
import ai.neargo.shop.trade.order.refund.service.OriginalRefundEvidenceService;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderRefundService.LineQty;
import ai.neargo.shop.trade.service.StoreOrderRefundService.RefundCmd;
import ai.neargo.shop.trade.service.StoreOrderRefundService.Scope;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreTerminalRefundService;
import ai.neargo.shop.trade.service.impl.ServiceLineRefunds;
import ai.neargo.shop.trade.service.impl.StoreOrderRefundServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 售后同意后由统一退款单执行（TDD-售后退款走统一退款单 §2.5）：定方案、发起、等结果、再退、收尾、归还库存。
 * 退款表用内存库跑真实 SQL；支付、库存与订单落帐是替身。
 */
class AfterSaleStoreRefundFlowTest {

    private static final String ONLINE = "ONLINE";
    private static final String SCAN = "STORE_COLLECT";

    private final OrdAfterSale afterSale = new OrdAfterSale();
    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdItem item = new OrdItem();
    private final List<Map<String, Object>> sources = new ArrayList<>();
    private final List<Map<String, Object>> groupCash = new ArrayList<>();
    private final StoreOrderSettlementService settlements = mock(StoreOrderSettlementService.class);
    private final CollectionRefundPort pay = mock(CollectionRefundPort.class);
    private final StockPort stock = mock(StockPort.class);
    private final CouponPort coupons = mock(CouponPort.class);
    private final OrderActivityService activities = mock(OrderActivityService.class);
    private final AfterSaleRefundCompletion completion = mock(AfterSaleRefundCompletion.class);
    private final RefundLedgerMapper ledger = mock(RefundLedgerMapper.class);
    private final StatusCasMapper orders = mock(StatusCasMapper.class);
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager manager;
    private SqlSessionTemplate session;
    private AfterSaleRefundSettlement settlement;
    private StoreOrderRefundServiceImpl refunds;
    private AfterSaleStoreRefunds storeRefunds;

    @BeforeEach
    void setUp() throws Exception {
        facts();
        database();
        intent.setStockAuthority("PLATFORM");
        rebuild();
    }

    @Test
    void refundsTheOnlinePaymentAndClosesTheAfterSale() {
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "SUCCEEDED", null));

        assertThat(accept()).isTrue();

        verify(pay).refundOnline(eq(false), eq("PAY1"), eq(2000L), anyString(), eq("M1"), eq("售后退款"));
        assertClosed(2000, true, false);
        assertThat(afterSale.getRefundPaymentNo()).isEqualTo("PR1");
        assertThat(afterSale.getApprovedMinor()).isEqualTo(2000);
        assertThat(afterSale.getSplitReversed()).isTrue();
        verify(ledger).addItemRefund(7, 2, 2000);
        verify(stock).restoreOriginal(eq("ASR-AS1"), eq("PG1"), eq("SO1"),
                eq(List.of(new StockPort.SkuQty("SKU-A", 2, "S1"))));
        assertThat(jdbc.queryForList("SELECT DISTINCT after_sale_no FROM ord_refund_obligation", String.class))
                .containsExactly("AS1");
        assertThat(storeRefunds.progress("AS1")).satisfies(p -> {
            assertThat(p.status()).isEqualTo("SUCCEEDED");
            assertThat(p.resourceStatus()).isEqualTo("DONE");
            assertThat(p.paymentNo()).isEqualTo("PR1");
            assertThat(p.cashReturnStatus()).as("没有现金要退").isNull();
        });
        assertThat(storeRefunds.unfinished("AS1")).isFalse();
    }

    /** 还没出结果：售后不动，再点一次也不会多发一笔；到时间用同一个退款号问结果 */
    @Test
    void waitsForAPendingRefundAndNeverSendsASecondOne() {
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "PROCESSING", null));
        accept();

        storeRefunds.retry("AS1", "OP1");
        verify(pay, times(1)).refundOnline(anyBoolean(), any(), anyLong(), any(), any(), any());
        verifyNoInteractions(completion);
        assertThat(storeRefunds.progress("AS1").status()).isEqualTo("PROCESSING");
        assertThat(needsAttention()).as("在途的不进待办").isFalse();

        replies(new Result("PR1", "SUCCEEDED", null));
        jdbc.update("UPDATE ord_refund_obligation SET next_attempt_at=0 WHERE execution_no LIKE 'SRX%'");
        refunds.reconcile(10);

        assertClosed(2000, true, false);
        var key = ArgumentCaptor.forClass(String.class);
        verify(pay, times(2)).refundOnline(anyBoolean(), any(), anyLong(), key.capture(), any(), any());
        assertThat(key.getAllValues().getFirst()).isEqualTo(key.getAllValues().getLast());
    }

    /** 明确失败：停下来说清原因，人点了才用新的退款号再退 */
    @Test
    void aRefusedRefundStopsUntilSomeoneRetries() {
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "FAILED", null, "CHANNEL_REFUSED", null));
        accept();

        assertThat(storeRefunds.progress("AS1")).satisfies(p -> {
            assertThat(p.status()).isEqualTo("FAILED");
            assertThat(p.errorCode()).isEqualTo("CHANNEL_REFUSED");
        });
        assertThat(needsAttention()).as("退不成的进待办").isTrue();
        refunds.reconcile(10);
        verify(pay, times(1)).refundOnline(anyBoolean(), any(), anyLong(), any(), any(), any());

        replies(new Result("PR2", "SUCCEEDED", null));
        storeRefunds.retry("AS1", "OP1");

        assertClosed(2000, true, false);
        assertThat(needsAttention()).as("退成了就不在待办里").isFalse();
        var key = ArgumentCaptor.forClass(String.class);
        verify(pay, times(2)).refundOnline(anyBoolean(), any(), anyLong(), key.capture(), any(), any());
        assertThat(key.getAllValues().getFirst()).isNotEqualTo(key.getAllValues().getLast());
    }

    /** 旧执行（{@code RF-}）的失败也认，在途的不认 */
    @ParameterizedTest
    @CsvSource({"FAILED,true", "PROCESSING,false", "UNKNOWN,false", "PENDING,false", "SUCCEEDED,false"})
    void theFormerExecutionNeedsAttentionOnlyWhenItFailed(String state, boolean expected) {
        jdbc.update("INSERT INTO ord_refund_obligation(tenant_no,execution_no,after_sale_no,store_order_no,kind,"
                + "source_no,state) VALUES('MAIN','RF-AS1','AS1','SO1','CASH','P1',?)", state);
        assertThat(needsAttention()).isEqualTo(expected);
    }

    /** 商家待办的那一个条件 */
    private boolean needsAttention() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ord_after_sale WHERE " + AfterSaleRefundMapper.REFUND_FAILED,
                Integer.class) == 1;
    }

    /** 钱已退出去、记账却没成：不能算退失败，否则人点重试就会再退一笔；下次对账用同一个退款号补记 */
    @Test
    void moneyThatLeftIsNeverRefundedAgainWhenBookkeepingFails() {
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "SUCCEEDED", null));
        doThrow(BizException.of(ErrorCode.CONFLICT)).when(completion).complete(any(), any(), any());
        accept();

        assertThat(storeRefunds.progress("AS1").status()).isEqualTo("PROCESSING");
        storeRefunds.retry("AS1", "OP1");
        verify(pay, times(1)).refundOnline(anyBoolean(), any(), anyLong(), any(), any(), any());

        doClose();
        jdbc.update("UPDATE ord_refund_obligation SET next_attempt_at=0 WHERE execution_no LIKE 'SRX%'");
        refunds.reconcile(10);

        assertThat(afterSale.getStatus()).isEqualTo(OrdAfterSale.REFUNDED);
        var key = ArgumentCaptor.forClass(String.class);
        verify(pay, times(2)).refundOnline(anyBoolean(), any(), anyLong(), key.capture(), any(), any());
        assertThat(key.getAllValues().getFirst()).isEqualTo(key.getAllValues().getLast());
    }

    /** 两笔收款退成了一笔：再退只补没退成的那笔 */
    @Test
    void retryOnlySendsWhatIsStillOwed() {
        source(SCAN, "R2", "PAY2", 500);
        source(ONLINE, "R1", "PAY1", 1500);
        when(pay.refund(any(), any(), eq("PAY2"), eq(500L), any(), any()))
                .thenReturn(new Result("PR2", "SUCCEEDED", null));
        replies(new Result("PR1", "FAILED", null, "CHANNEL_REFUSED", null));
        accept();
        verifyNoInteractions(completion);

        replies(new Result("PR3", "SUCCEEDED", null));
        storeRefunds.retry("AS1", "OP1");

        verify(pay, times(1)).refund(any(), any(), any(), anyLong(), any(), any());
        verify(pay, times(2)).refundOnline(anyBoolean(), eq("PAY1"), eq(1500L), any(), any(), any());
        assertClosed(2000, true, false);
    }

    /** 柜台登记的现金由店员在柜台退，不替售后退；也不能让商家的同意撤回 */
    @Test
    void cashIsNeverRefundedOnBehalfOfAnAfterSale() {
        source("OFFLINE", "R1", null, 2000);

        assertThat(accept()).isTrue();

        verifyNoInteractions(pay, completion);
        assertThat(storeRefunds.progress("AS1")).satisfies(p -> {
            assertThat(p.status()).isEqualTo("FAILED");
            assertThat(p.errorCode()).isEqualTo("PAY_REFUND_EXCEEDS");
        });
    }

    /** 线上单当面收的现金：店员点同意就由他退，记在他名下（才进得了他的班次）；再点也不会多退 */
    @Test
    void theStaffWhoAgreesHandsBackTheCashOfAnOnlineOrder() {
        groupCash(2000);

        assertThat(acceptBy("U1")).isTrue();
        storeRefunds.retry("AS1", "OP1");

        verifyNoInteractions(pay);
        var booked = ArgumentCaptor.forClass(StoreOrderSettlementService.OrderRefund.class);
        verify(settlements, times(1)).recordOrderRefund(booked.capture());
        assertThat(booked.getValue()).satisfies(r -> {
            assertThat(r.source()).isEqualTo("OFFLINE");
            assertThat(r.method()).isEqualTo("CASH");
            assertThat(r.kind()).isEqualTo("CASH");
            assertThat(r.correctsRecordNo()).isEqualTo("RG");
            assertThat(r.refundMinor()).isEqualTo(2000);
            assertThat(r.operator()).isEqualTo("U1");
        });
        assertClosed(2000, true, false);
        assertThat(storeRefunds.progress("AS1").status()).isEqualTo("SUCCEEDED");
    }

    /** 买家自己退、平台裁决、运营点恢复：没有店员在场，不能记成现金已经退了；店员来点才退 */
    @Test
    void withoutStaffOnHandTheCashWaits() {
        groupCash(2000);
        accept();
        storeRefunds.retry("AS1", "OP1");

        verify(settlements, never()).recordOrderRefund(any());
        verifyNoInteractions(completion);
        assertThat(storeRefunds.progress("AS1")).satisfies(p -> {
            assertThat(p.status()).isEqualTo("FAILED");
            assertThat(p.errorCode()).isEqualTo("AFTERSALE_CASH_RETURN_REQUIRED");
            assertThat(p.cashReturnStatus()).isEqualTo(CashReturnStatus.PENDING);
        });

        acceptBy("U1");

        assertThat(storeRefunds.progress("AS1").cashReturnStatus()).isEqualTo(CashReturnStatus.RETURNED);

        verify(settlements, times(1)).recordOrderRefund(any());
        assertClosed(2000, true, false);
    }

    /** 加上当面收的现金也不够退：是钱不够，不是等店员 */
    @Test
    void cashThatWouldNotCoverItIsAPlainShortfall() {
        groupCash(1500);

        accept();

        assertThat(storeRefunds.progress("AS1")).satisfies(p -> {
            assertThat(p.errorCode()).isEqualTo("PAY_REFUND_EXCEEDS");
            assertThat(p.cashReturnStatus()).isNull();
        });
    }

    @Test
    void nothingPaidMeansOnlyClosing() {
        item.setPaidShareMinor(0L);
        item.setAmount(0L);
        order.setPayAmount(0L);
        afterSale.setRefundMinor(0L);
        when(orderItems.selectList(any())).thenAnswer(call -> {
            item.setRefundedQty(2);
            return List.of(item);
        });

        accept();

        verifyNoInteractions(pay);
        assertClosed(0, true, true);
    }

    @Test
    void switchedOffLeavesNewDecisionsAloneButFinishesItsOwn() {
        source(ONLINE, "R1", "PAY1", 2000);
        var off = storeRefunds(false);
        assertThat(inTransaction(() -> off.accept(afterSale, "M1", null))).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_refund_obligation", Integer.class)).isZero();

        replies(new Result("PR1", "FAILED", null, "CHANNEL_REFUSED", null));
        accept();
        replies(new Result("PR2", "SUCCEEDED", null));
        off.retry("AS1", "OP1");

        assertClosed(2000, true, false);
    }

    @Test
    void stockFailureIsRetriedWithoutTouchingTheRefund() {
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "SUCCEEDED", null));
        when(stock.restoreOriginal(anyString(), anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException("STOCK_DOWN"))
                .thenReturn(StockPort.RestoreResult.COMPLETED);
        accept();

        assertClosed(2000, true, false);
        assertThat(storeRefunds.unfinished("AS1")).isTrue();
        assertThat(storeRefunds.progress("AS1").resourceErrorCode()).isEqualTo("STOCK_DOWN");

        jdbc.update("UPDATE ord_refund_obligation SET next_attempt_at=0 WHERE kind='AFTER_SALE'");
        refunds.reconcile(10);

        assertThat(storeRefunds.unfinished("AS1")).isFalse();
        verify(pay, times(1)).refundOnline(anyBoolean(), any(), anyLong(), any(), any(), any());
        verify(completion, times(1)).complete(any(), any(), any());
    }

    /** 发了货没退回来的，退钱不还库存 */
    @Test
    void shippedGoodsStayOutOfStock() {
        order.setStatus(OrdSubOrder.COMPLETED);
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "SUCCEEDED", null));

        accept();

        assertClosed(2000, true, false);
        verifyNoInteractions(stock);
    }

    /** 退回来的只加回能再卖的那几件（§2.13） */
    @ParameterizedTest
    @CsvSource({"false,1", "true,0"})
    void onlyReturnedGoodsThatCanBeSoldAgainGoBackToStock(boolean unsaleable, int restores) {
        order.setStatus(OrdSubOrder.COMPLETED);
        afterSale.setType(OrdAfterSale.RETURN_REFUND);
        afterSale.setReturnReceivedAt(1L);
        afterSale.setRestockApproved(true);
        if (unsaleable) {
            this.unsaleable.add(7L);
        }
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "SUCCEEDED", null));

        accept();

        assertClosed(2000, true, false);
        verify(stock, times(restores)).restoreOriginal("ASR-AS1", "PG1", "SO1",
                List.of(new StockPort.SkuQty("SKU-A", 2, "S1")));
        assertThat(storeRefunds.unfinished("AS1")).isFalse();
    }

    @Test
    void aDifferentAmountThanAgreedIsRefusedAndLeavesNothing() {
        source(ONLINE, "R1", "PAY1", 2000);
        afterSale.setApprovedMinor(1500L);

        assertThatThrownBy(this::accept).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.AFTERSALE_AMOUNT_INVALID));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_refund_obligation", Integer.class)).isZero();
    }

    /** 售后正在退的单，店员这时按行退会把同几件退两遍 */
    @Test
    void staffCannotRefundLinesWhileTheAfterSaleIsPaying() {
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "PROCESSING", null));
        accept();

        assertThatThrownBy(() -> refunds.refund(new Scope("E1", "S1", "OP1", true, true),
                new RefundCmd("SO1", null, "x", "K1", List.of(new LineQty(7L, 1)))))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    /** 行业先付单的券与活动名额占在门店订单号上：整单退完按它放回 */
    @Test
    void aFullyRefundedIndustryPrepayOrderGivesItsBenefitsBack() {
        order.setCaller("FOOD");
        order.setOrderKind("NORMAL");
        order.setAdmissionKind("LEGACY_FUNDED");
        source(ONLINE, "R1", "PAY1", 2000);
        replies(new Result("PR1", "SUCCEEDED", null));

        accept();

        assertClosed(2000, true, false);
        verify(coupons).release("SO1");
        verify(activities).release("SO1");
    }

    /**
     * 按行退一部分（§2.9）：两件实付 2000、运费 100、减了 300。先退一件 1000，再退一件带上运费 1100，合计正好退完；
     * 占着货没出库的单只放掉退了的那一件，不能把整张单的占用都放掉。
     */
    @Test
    void linesAreRefundedOneAfterAnotherAndOnlyTheirGoodsAreReleased() {
        discounted();
        order.setInventoryLifecycleVersion(2);
        intent.setStockAuthority("INVENTORY");
        source(ONLINE, "R1", "PAY1", 2100);
        replies(new Result("PR1", "SUCCEEDED", null));
        saved.add(new RefundLine(7, 1, 1000));
        afterSale.setRefundMinor(1000L);

        inventory = "INVENTORY";
        rebuild();
        accept();

        verify(pay).refundOnline(eq(false), eq("PAY1"), eq(1000L), anyString(), any(), any());
        assertClosed(1000, false, false);
        verify(ledger).addItemRefund(7, 1, 1000);
        verify(stock).releaseAllocatedTo("SO1", "PG1", List.of(new StockPort.SkuQty("SKU-A", 1, "S1")));
        verify(stock, never()).releaseAllocated(any(), any());
        verifyNoInteractions(coupons);

        item.setRefundedQty(1);
        item.setRefundedMinor(1000L);
        order.setRefundedMinor(1000L);
        assertThat(BasicRefundPolicy.payable(order, List.of(item), BasicRefundPolicy.select(order, List.of(item),
                List.of(new RefundLine(7, 1, 0)), null, 100, null), 100)).isEqualTo(1100);
    }

    /** 退一件不带运费，退完最后一件才带；定了方案就读方案，之后订单再变也不变 */
    @Test
    void theFreightShownIsTheFreightRefunded() {
        discounted();
        saved.add(new RefundLine(7, 1, 1000));
        assertThat(storeRefunds.freightMinor(afterSale, order)).isZero();

        saved.clear();
        saved.add(new RefundLine(7, 2, 2000));
        assertThat(storeRefunds.freightMinor(afterSale, order)).isEqualTo(100);

        source(ONLINE, "R1", "PAY1", 2100);
        afterSale.setRefundMinor(2100L);
        replies(new Result("PR1", "SUCCEEDED", null));
        accept();
        item.setRefundedQty(2);
        assertThat(storeRefunds.freightMinor(afterSale, order)).isEqualTo(100);
    }

    /** 还没定方案、订单已经不能这样退了：不给，不报错 */
    @Test
    void noFreightWhenTheOrderHasMovedOn() {
        saved.add(new RefundLine(7, 1, 1000));
        order.setStatus(OrdSubOrder.COMPLETED);
        assertThat(storeRefunds.freightMinor(afterSale, order)).isNull();
    }

    /** 同一个 SKU 的正价行与赠品行，放货时合成一个累计数 */
    @Test
    void releaseTargetsAreCumulativePerSku() {
        item.setRefundedQty(1);
        var gift = new OrdItem();
        gift.setId(8L);
        gift.setSkuNo("SKU-A");
        gift.setQty(3);
        var plan = new RefundPlan("SO1", List.of(new RefundLine(8, 1, 0)), 0);

        assertThat(AfterSaleRestock.releaseTargets(order, List.of(item, gift), plan))
                .containsExactly(new StockPort.SkuQty("SKU-A", 2, "S1"));

        // 全退完的留空：把剩下的占用一次放掉
        assertThat(AfterSaleRestock.releaseTargets(order, List.of(item, gift), new RefundPlan("SO1",
                List.of(new RefundLine(7, 1, 0), new RefundLine(8, 3, 0)), 0))).isEmpty();
    }

    /** 只放开零售的线上单；带赠品的、占着货而库存在本地的，也不开 */
    @Test
    void lineRefundsAreOpenOnlyForRetailOnlineOrders() {
        assertThat(lineBlock()).isNull();
        assertThat(storeRefunds(false).lineRefundBlock(order, List.of(item)))
                .isEqualTo(ErrorCode.AFTERSALE_LINES_NOT_OPEN);

        order.setInventoryLifecycleVersion(2);
        assertThat(lineBlock()).isEqualTo(ErrorCode.AFTERSALE_LINES_STOCK_RESERVED);
        intent.setStockAuthority("INVENTORY");
        assertThat(lineBlock()).isNull();

        order.setAdmissionKind(StoreOrderValues.Admission.STORE_SALE);
        assertThat(lineBlock()).isEqualTo(ErrorCode.AFTERSALE_LINES_NOT_OPEN);
        order.setAdmissionKind(StoreOrderValues.Admission.LEGACY_FUNDED);
        order.setCaller(StoreOrderValues.Caller.FOOD);
        assertThat(lineBlock()).isEqualTo(ErrorCode.AFTERSALE_LINES_NOT_OPEN);
        order.setCaller(StoreOrderValues.Caller.RETAIL);
        item.setPaidShareMinor(0L);
        assertThat(lineBlock()).isEqualTo(ErrorCode.AFTERSALE_LINES_FREE_ITEM);
    }

    private ErrorCode lineBlock() {
        return storeRefunds.lineRefundBlock(order, List.of(item));
    }

    // ------------------------------------------------------------------ 场景

    private final OrdCreateIntent intent = new OrdCreateIntent();
    private final List<RefundLine> saved = new ArrayList<>();
    private final Set<Long> unsaleable = new HashSet<>();
    private String inventory = "PLATFORM";

    private void discounted() {
        item.setAmount(2300L);
        order.setDiscountAmount(300L);
        order.setDiscountMerchant(300L);
        order.setFreightAmount(100L);
        order.setPayAmount(2100L);
    }

    private void rebuild() {
        reset(settlements);
        settlement = settlement();
        refunds = refunds();
        storeRefunds = storeRefunds(true);
    }

    private final OrderItemMapper orderItems = mock(OrderItemMapper.class);

    private void facts() {
        afterSale.setAfterSaleNo("AS1");
        afterSale.setStoreOrderNo("SO1");
        afterSale.setType(OrdAfterSale.REFUND_ONLY);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        afterSale.setRefundMinor(2000L);
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setCaller(StoreOrderValues.Caller.RETAIL);
        order.setAdmissionKind(StoreOrderValues.Admission.LEGACY_FUNDED);
        order.setCurrency("TWD");
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        order.setPayAmount(2000L);
        order.setRefundedMinor(0L);
        item.setId(7L);
        item.setStoreOrderNo("SO1");
        item.setSkuNo("SKU-A");
        item.setQty(2);
        item.setShippedQty(0);
        item.setAmount(2000L);
        item.setPaidShareMinor(2000L);
        when(orders.lockOrder("SO1")).thenReturn(order);
        when(orders.openAfterSaleNo("SO1")).thenAnswer(
                call -> OrdAfterSale.REFUNDING.equals(afterSale.getStatus()) ? "AS1" : null);
        when(ledger.addItemRefund(anyLong(), anyInt(), anyLong())).thenReturn(1);
        when(stock.restoreOriginal(anyString(), anyString(), anyString(), any()))
                .thenReturn(StockPort.RestoreResult.COMPLETED);
        when(orderItems.selectList(any())).thenReturn(List.of(item));
        doClose();
    }

    private void doClose() {
        doAnswer(call -> {
            afterSale.setStatus(OrdAfterSale.REFUNDED);
            return null;
        }).when(completion).complete(any(), any(), any());
    }

    private void source(String source, String recordNo, String payOrderNo, long amount) {
        Map<String, Object> row = new HashMap<>();
        row.put("record_no", recordNo);
        row.put("source", source);
        row.put("method", payOrderNo == null ? "CASH" : null);
        row.put("pay_order_no", payOrderNo);
        row.put("amount_minor", amount);
        row.put("refunded_minor", 0L);
        row.put("terminal", 0);
        sources.add(row);
        jdbc.update("INSERT INTO ord_payment(tenant_no,record_no,source,pay_channel) VALUES('MAIN',?,?,'WX')",
                recordNo, source);
    }

    /** 线上单当面收的现金那一行 */
    private void groupCash(long amount) {
        source("OFFLINE", "RG", null, amount);
        groupCash.add(sources.removeLast());
        jdbc.update("UPDATE ord_payment SET method='CASH' WHERE record_no='RG'");
    }

    private boolean acceptBy(String cashierNo) {
        return inTransaction(() -> storeRefunds.accept(afterSale, "M1", cashierNo));
    }

    private void replies(Result result) {
        when(pay.refundOnline(anyBoolean(), any(), anyLong(), any(), any(), any())).thenReturn(result);
    }

    private boolean accept() {
        return inTransaction(() -> storeRefunds.accept(afterSale, "M1", null));
    }

    private boolean inTransaction(BooleanSupplier action) {
        return Boolean.TRUE.equals(new TransactionTemplate(manager).execute(tx -> action.getAsBoolean()));
    }

    private void assertClosed(long cash, boolean full, boolean closeOrder) {
        var refunded = ArgumentCaptor.forClass(Refunded.class);
        verify(completion, times(1)).complete(eq(afterSale), eq(order), refunded.capture());
        assertThat(refunded.getValue().cashMinor()).isEqualTo(cash);
        assertThat(refunded.getValue().fullyRefunded()).isEqualTo(full);
        assertThat(refunded.getValue().closeOrder()).isEqualTo(closeOrder);
    }

    // ------------------------------------------------------------------ 装配

    private void database() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:after-sale-refund-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE ord_refund_obligation (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32) NOT NULL, execution_no VARCHAR(32),
                    after_sale_no VARCHAR(32), store_order_no VARCHAR(32), kind VARCHAR(24), source_no VARCHAR(32),
                    currency VARCHAR(8), amount_minor BIGINT NOT NULL DEFAULT 0, payload_json MEDIUMTEXT,
                    state VARCHAR(10), authority_proof VARCHAR(128), result_json MEDIUMTEXT, error_code VARCHAR(128),
                    attempt_count BIGINT NOT NULL DEFAULT 0, last_attempt_at BIGINT,
                    next_attempt_at BIGINT NOT NULL DEFAULT 0,
                    finished_at BIGINT, deleted TINYINT NOT NULL DEFAULT 0, version BIGINT NOT NULL DEFAULT 0,
                    created_by VARCHAR(64), input_hash CHAR(64), UNIQUE (execution_no, kind, source_no))
                """);
        jdbc.execute("CREATE TABLE ord_payment (tenant_no VARCHAR(32), record_no VARCHAR(32), method VARCHAR(32),"
                + " source VARCHAR(32), pay_channel VARCHAR(32))");
        jdbc.execute("CREATE TABLE ord_terminal_refund (tenant_no VARCHAR(32), refund_attempt_no VARCHAR(32),"
                + " status VARCHAR(16))");
        jdbc.execute("CREATE TABLE ord_store_order (tenant_no VARCHAR(32), store_order_no VARCHAR(32),"
                + " entity_no VARCHAR(32), store_no VARCHAR(32))");
        jdbc.update("INSERT INTO ord_store_order VALUES('MAIN','SO1','E1','S1')");
        jdbc.execute("CREATE TABLE ord_after_sale (after_sale_no VARCHAR(32), store_order_no VARCHAR(32))");
        jdbc.update("INSERT INTO ord_after_sale VALUES('AS1','SO1')");
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AfterSaleRefundMapper.class);
        configuration.addMapper(StoreOrderRefundMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        session = new SqlSessionTemplate(factory.getObject());
        manager = new DataSourceTransactionManager(dataSource);
    }

    private AfterSaleRefundSettlement settlement() {
        var afterSales = mock(AfterSaleMapper.class);
        when(afterSales.selectOne(any())).thenReturn(afterSale);
        var siblings = mock(StoreOrderMapper.class);
        when(siblings.selectOne(any())).thenReturn(order);
        when(siblings.selectList(any())).thenReturn(List.of(order));
        var resources = new AfterSaleResourceReturn(stock, siblings, provider(OrderBenefitPort.class,
                new OrderBenefitPortImpl(activities, coupons, null, null)),
                provider(PlatformSwitchPort.class, null), inventory);
        return new AfterSaleRefundSettlement(session.getMapper(AfterSaleRefundMapper.class), afterSales, orders,
                orderItems, ledger, completion, resources, provider(OrderPrintFactService.class, null),
                new ObjectMapper(), manager);
    }

    /** 订单落帐的替身：记上这一笔、退完转已退款，然后像真的一样交给售后收尾 */
    private StoreOrderSettlementService bookkeeping() {
        var booked = settlements;
        Consumer<String> book = proof -> {
            jdbc.update("UPDATE ord_refund_obligation SET state='SUCCEEDED',error_code=NULL WHERE authority_proof=?",
                    proof);
            long paid = jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM ord_refund_obligation"
                    + " WHERE execution_no LIKE 'SRX%' AND state='SUCCEEDED'", Long.class);
            if (paid >= order.getPayAmount()) {
                order.setStatus(OrdSubOrder.REFUNDED);
            }
            settlement.settle(order);
        };
        when(booked.recordOrderRefund(any())).thenAnswer(call -> inTransaction(() -> {
            StoreOrderSettlementService.OrderRefund refund = call.getArgument(0);
            book.accept(refund.requestKey());
            return true;
        }));
        when(booked.recordCollectionRefund(any(), any(), anyLong(), any(), any())).thenAnswer(
                call -> inTransaction(() -> {
                    book.accept(call.getArgument(1));
                    return true;
                }));
        return booked;
    }

    private StoreOrderRefundServiceImpl refunds() {
        var subOrders = mock(TradeMappers.SubOrderMapper.class);
        when(subOrders.selectOne(any())).thenReturn(order);
        var payments = mock(OfflinePaymentMapper.class);
        when(payments.refundSources("SO1")).thenAnswer(call -> List.copyOf(sources.stream().map(row -> {
            var current = new HashMap<>(row);
            current.put("refunded_minor", jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor),0) FROM"
                    + " ord_refund_obligation WHERE source_no=? AND state='SUCCEEDED'", Long.class,
                    row.get("record_no")));
            return (Map<String, Object>) current;
        }).toList()));
        when(payments.groupCashSource("SO1")).thenAnswer(call -> List.copyOf(groupCash));
        var service = new StoreOrderRefundServiceImpl(subOrders, payments,
                session.getMapper(StoreOrderRefundMapper.class),
                mock(TradeMappers.OrderItemMapper.class), ledger, bookkeeping(),
                provider(StoreTerminalRefundService.class, null),
                provider(CollectionRefundPort.class, pay), mock(ServiceLineRefunds.class), CashStepsFixture.taiwan(), manager,
                provider(Clock.class, null));
        service.setAfterSales(settlement);
        return service;
    }

    private AfterSaleStoreRefunds storeRefunds(boolean enabled) {
        var afterSales = mock(AfterSaleMapper.class);
        when(afterSales.selectOne(any())).thenReturn(afterSale);
        when(afterSales.updateById(any(OrdAfterSale.class))).thenReturn(1);
        var query = mock(RefundableQuery.class);
        when(query.lockItems(order)).thenReturn(List.of(item));
        when(query.items(order)).thenReturn(List.of(item));
        var evidence = mock(OriginalRefundEvidenceService.class);
        when(evidence.freeze(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        var intents = mock(CreateIntentMapper.class);
        when(intents.selectOne(any())).thenReturn(intent);
        var lines = mock(AfterSaleLineStore.class);
        when(lines.lines("AS1")).thenAnswer(call -> List.copyOf(saved));
        when(lines.unsaleable("AS1")).thenAnswer(call -> Set.copyOf(unsaleable));
        return new AfterSaleStoreRefunds(session.getMapper(AfterSaleRefundMapper.class), afterSales, orders, query,
                lines, evidence, intents, settlement,
                provider(StoreOrderRefundService.class, refunds), new ObjectMapper(), CashStepsFixture.taiwan(), manager,
                enabled);
    }

    /** {@code value} 为空 = 没有这个 Bean */
    private static <T> ObjectProvider<T> provider(Class<T> type, T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }
        };
    }
}
