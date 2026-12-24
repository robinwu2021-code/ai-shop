package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.spi.platform.PlatformSwitchPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.ReturnQuality;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.command.OrderActor;
import ai.neargo.shop.trade.order.entity.OrdRefundExecution;
import ai.neargo.shop.trade.order.mapper.AfterSaleItemMapper;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.RefundExecutionMapper;
import ai.neargo.shop.trade.order.mapper.RefundObligationMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.port.AfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.port.impl.MybatisAfterSaleLineStore;
import ai.neargo.shop.trade.order.refund.service.OriginalRefundEvidenceService;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import ai.neargo.shop.trade.order.refund.service.RefundFinancialOwnerService;
import ai.neargo.shop.trade.order.refund.service.RefundObligationService;
import ai.neargo.shop.trade.order.refund.service.RefundableQuery;
import ai.neargo.shop.trade.order.refund.service.impl.PointsRefundResourceServiceImpl;
import ai.neargo.shop.trade.order.refund.service.impl.RefundPreparationServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 退回来的货只加回能再卖的那几件：旧执行与积分单两条路，和「记下、读回」的真实 SQL
 * （TDD-售后退款走统一退款单 §2.11）。统一退款单那条路在 {@link AfterSaleStoreRefundFlowTest}。
 */
class AfterSaleRestockRoutesTest {

    private static final List<SkuQty> ONLY_A = List.of(new SkuQty("SKU-A", 2, "S1"));

    private final ObjectMapper json = new ObjectMapper();
    private final OrdAfterSale afterSale = new OrdAfterSale();
    private final OrdSubOrder order = new OrdSubOrder();
    private final List<OrdItem> items = List.of(item(7, "SKU-A", 2, 200), item(8, "SKU-B", 1, 100));
    private final RefundPlan plan = new RefundPlan("SO1",
            List.of(new RefundLine(7, 2, 200), new RefundLine(8, 1, 100)), 0);
    private final AfterSaleLineStore lines = mock(AfterSaleLineStore.class);
    private final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);

    @BeforeEach
    void setUp() {
        afterSale.setAfterSaleNo("AS1");
        afterSale.setStoreOrderNo("SO1");
        afterSale.setPayGroupNo("PG1");
        afterSale.setType(OrdAfterSale.RETURN_REFUND);
        afterSale.setStatus(OrdAfterSale.REFUNDING);
        afterSale.setRefundMinor(300L);
        afterSale.setReturnReceivedAt(1L);
        afterSale.setRestockApproved(true);
        order.setStoreOrderNo("SO1");
        order.setPayGroupNo("PG1");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setUserNo("U1");
        order.setStatus(OrdSubOrder.COMPLETED);
        order.setPayAmount(300L);
        order.setFreightAmount(0L);
        order.setAdmissionKind(StoreOrderValues.Admission.LEGACY_FUNDED);
        when(lines.unsaleable("AS1")).thenReturn(Set.of(8L));
    }

    @Test
    void theFormerExecutionKeepsOnlySaleableGoods() {
        var cases = mock(AfterSaleMapper.class);
        var locks = mock(StatusCasMapper.class);
        var payments = mock(PaymentMapper.class);
        var orders = mock(StoreOrderMapper.class);
        var query = mock(RefundableQuery.class);
        var executions = mock(RefundExecutionStore.class);
        var owner = mock(RefundFinancialOwnerService.class);
        var evidence = mock(OriginalRefundEvidenceService.class);
        var parent = new OrdOrder();
        parent.setPayGroupNo("PG1");
        parent.setUserNo("U1");
        parent.setStatus(OrdOrder.PAID);
        parent.setPayAmount(300L);
        parent.setCurrency("USD");
        parent.setPayChannel("WECHAT");
        parent.setPayTradeNo("TX1");
        when(cases.selectOne(any())).thenReturn(afterSale);
        when(orders.selectOne(any())).thenReturn(order);
        when(payments.selectOne(any())).thenReturn(parent);
        when(locks.openAfterSaleNo("SO1")).thenReturn("AS1");
        when(locks.lockOrder("SO1")).thenReturn(order);
        when(query.lockItems(order)).thenReturn(items);
        when(evidence.freeze(eq(order), anyList(), any())).thenAnswer(call -> call.getArgument(2));
        when(owner.originFingerprint(afterSale, order, parent)).thenReturn("F");
        when(owner.origin(afterSale, order, parent)).thenReturn(
                new SettlePort.PaymentReceipt("P1", "PG1", "U1", "WECHAT", "TX1", 300, "USD", "SUCCESS"));
        var service = new RefundPreparationServiceImpl(cases, locks, payments, mock(CreateIntentMapper.class), query,
                executions, lines, owner, evidence, mock(SettlePort.class), json, CashStepsFixture.taiwan(), orders,
                manager, mock(RefundObligationService.class), mock(PlatformSwitchPort.class), false);

        service.prepare("AS1", new OrderActor("E1", "S1", "STAFF1"));

        var row = ArgumentCaptor.forClass(OrdRefundExecution.class);
        verify(executions).insert(row.capture());
        assertThat(row.getValue().getRestoreStock()).isTrue();
        assertThat(row.getValue().getStockNeedsJson()).isEqualTo(json.writeValueAsString(ONLY_A));
    }

    /** 「是不是整单」也按要还的几件算，执行前的核对用的就是它 */
    @Test
    void pointsOrdersKeepOnlySaleableGoods() {
        var tasks = mock(RefundObligationMapper.class);
        var sources = mock(RefundExecutionMapper.class);
        when(sources.lockSub("SO1")).thenReturn(order);
        when(sources.fundedSource(any(), any(), any(), any(), any())).thenReturn(1);
        when(sources.lockExecution("AS1")).thenReturn(Map.of("state", "COMMITTED"));
        when(sources.items("SO1")).thenReturn(items);

        new PointsRefundResourceServiceImpl(tasks, sources, mock(CreateIntentMapper.class), mock(StockPort.class),
                lines, json, "PLATFORM", manager).prepare(afterSale, plan);

        var payload = ArgumentCaptor.forClass(String.class);
        verify(tasks).createCanonical(eq("PRF-AS1"), eq("AS1"), eq("SO1"), eq("STOCK"), eq("AS1"), anyString(),
                payload.capture(), eq("PENDING"), any());
        var command = json.readTree(payload.getValue());
        assertThat(command.get("lines").toString()).isEqualTo(json.writeValueAsString(ONLY_A));
        assertThat(command.get("full").asBoolean()).isFalse();
    }

    @Test
    void qualitiesAreKeptPerLine() throws Exception {
        var dataSource = new DriverManagerDataSource("jdbc:h2:mem:after-sale-lines-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("""
                CREATE TABLE ord_after_sale_item (
                    id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32), after_sale_no VARCHAR(32),
                    store_order_no VARCHAR(32), item_id BIGINT, qty INT, refund_minor BIGINT,
                    coupon_return_minor BIGINT, disposition VARCHAR(16), created_at DATETIME, updated_at DATETIME,
                    created_by VARCHAR(64), updated_by VARCHAR(64), version BIGINT, deleted INT)
                """);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AfterSaleItemMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var store = new MybatisAfterSaleLineStore(
                new SqlSessionTemplate(factory.getObject()).getMapper(AfterSaleItemMapper.class));
        store.saveLines("AS1", "SO1", plan.lines());
        store.saveLines("AS2", "SO2", plan.lines());
        assertThat(store.unsaleable("AS1")).as("没逐件记过的都算能再卖").isEmpty();

        store.saveQualities("AS1", Map.of(7L, ReturnQuality.SALEABLE, 8L, ReturnQuality.UNSALEABLE));

        assertThat(store.unsaleable("AS1")).containsExactly(8L);
        assertThat(store.unsaleable("AS2")).isEmpty();
        assertThat(jdbc.queryForList("SELECT disposition FROM ord_after_sale_item WHERE after_sale_no='AS1'"
                + " ORDER BY item_id", String.class)).containsExactly("RESTOCK", "LOSS");
        assertThat(store.lines("AS1")).isEqualTo(plan.lines());
    }

    private static OrdItem item(long id, String skuNo, int qty, long paid) {
        var item = new OrdItem();
        item.setId(id);
        item.setStoreOrderNo("SO1");
        item.setSkuNo(skuNo);
        item.setQty(qty);
        item.setPaidShareMinor(paid);
        return item;
    }
}
