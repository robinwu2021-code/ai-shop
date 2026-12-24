package ai.neargo.shop.trade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryReservationApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.invbridge.port.PresaleArrivals;
import ai.neargo.shop.invbridge.port.RemoteInventoryStockPort;
import ai.neargo.shop.invbridge.port.StoreLocations;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.OnlineQuotaPort;
import ai.neargo.shop.spi.product.OriginalStockReturnPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * 零售任务 T1.1：库存权威 = 进销存服务（{@code stock-authority=INVENTORY}）时，柜台门店订单退完要按原单向服务回补。
 *
 * <p>商城这一侧是真的：门店订单、现金、统一退款与 {@code RemoteInventoryStockPort}；进销存服务的客户端是替身。
 * 所以这里证明的是「商城有没有向服务要回补、要的是哪张原单」，服务收到后的入帐不在这条测试里。
 */
@EnabledIfEnvironmentVariable(named = "COMMERCE_MYSQL_URL", matches = ".+")
@SpringJUnitConfig({StoreOrderMysqlTest.Config.class, StoreOrderRefundRemoteStockMysqlTest.RemoteStock.class})
class StoreOrderRefundRemoteStockMysqlTest {

    @Autowired StoreOrderService orders;
    @Autowired OfflineRecordService cash;
    @Autowired StoreOrderRefundService refunds;
    @Autowired InventoryReservationClient service;
    @Autowired JdbcTemplate jdbc;

    @AfterAll
    static void dropSchema() {
        StoreOrderMysqlTest.dropSchema();
    }

    @BeforeEach
    void forgetCalls() {
        clearInvocations(service);
    }

    /** T2.3：按行退成的那几件按原单回补，来源号带退款号；之后退完只补剩下的 */
    @Test
    void lineRefundAsksTheServiceToRestoreThoseUnitsOfTheOriginalOrder() {
        String order = StoreOrderRefundStockMysqlTest.sale(orders, "T23-REMOTE", 2);
        StoreOrderRefundStockMysqlTest.pay(cash, order, 5000);

        var first = StoreOrderRefundStockMysqlTest.refundLine(refunds, jdbc, order, 1, "T23-REMOTE-0001");
        verify(service).restore(eq("E1"), eq("SYSTEM:order"), anyString(), eq(new InventoryStockApi.Restore(
                "SRF" + first.refundNo(), order,
                List.of(new InventoryReservationApi.Line(null, null, "SKU-A", "S1", 1, null)))));

        StoreOrderRefundStockMysqlTest.refund(refunds, order, null, "T23-REMOTE-0002");
        assertEquals("REFUNDED|5000", StoreOrderRefundStockMysqlTest.state(jdbc, order));
        verify(service).restore(eq("E1"), eq("SYSTEM:order"), anyString(), eq(new InventoryStockApi.Restore(
                "SRF" + order, order, List.of(new InventoryReservationApi.Line(null, null, "SKU-A", "S1", 1, null)))));
    }

    /** 离线补传的单没向服务占过库存，服务上没有原单可回补：按行退、退完都不去要 */
    @Test
    void offlineImportedOrderAsksTheServiceForNothing() {
        String order = StoreOrderRefundStockMysqlTest.offlineSale(orders, "G26-REMOTE", 2);
        StoreOrderRefundStockMysqlTest.pay(cash, order, 5000);
        StoreOrderRefundStockMysqlTest.refundLine(refunds, jdbc, order, 1, "G26-REMOTE-0001");
        StoreOrderRefundStockMysqlTest.refund(refunds, order, null, "G26-REMOTE-0002");
        assertEquals("REFUNDED|5000", StoreOrderRefundStockMysqlTest.state(jdbc, order));
        verify(service, never()).reserve(anyString(), anyString(), anyString(), any());
        verify(service, never()).restore(anyString(), anyString(), anyString(), any());
    }

    @Test
    void fullRefundAsksTheServiceToRestoreTheOriginalOrder() {
        String order = StoreOrderRefundStockMysqlTest.sale(orders, "T11-REMOTE", 2);
        verify(service).reserve(eq("E1"), eq("SYSTEM:order"), anyString(), eq(new InventoryReservationApi.Reserve(order,
                List.of(new InventoryReservationApi.Line(null, null, "SKU-A", "S1", 2, null)), 1800L, 1)));

        StoreOrderRefundStockMysqlTest.pay(cash, order, 5000);
        verify(service).commitByRef("SYSTEM:order", order);

        StoreOrderRefundStockMysqlTest.refund(refunds, order, 400L, "T11-REMOTE-0001");
        verify(service, never()).restore(anyString(), anyString(), anyString(), any());

        StoreOrderRefundStockMysqlTest.refund(refunds, order, null, "T11-REMOTE-0002");
        assertEquals("REFUNDED|5000", StoreOrderRefundStockMysqlTest.state(jdbc, order));
        // 服务只按原单回补：原单号 = 建单时预留用的门店订单号
        verify(service).restore(eq("E1"), eq("SYSTEM:order"), anyString(), eq(new InventoryStockApi.Restore(
                "SRF" + order, order, List.of(new InventoryReservationApi.Line(null, null, "SKU-A", "S1", 2, null)))));
    }

    @Configuration
    static class RemoteStock {
        @Bean
        InventoryReservationClient inventoryService() {
            return mock(InventoryReservationClient.class);
        }

        @Bean
        @Primary
        RemoteInventoryStockPort remoteStock(InventoryReservationClient service, AfterSaleMapper afterSales,
                OutboxEventBus events) {
            var client = mock(InventoryClient.class);
            when(client.reservations()).thenReturn(service);
            var products = mock(InventoryProductPort.class);
            when(products.entityOfSkus(anyCollection())).thenReturn(Map.of("SKU-A", "E1"));
            return new RemoteInventoryStockPort(client, products, afterSales, null, events,
                    new StaticListableBeanFactory().getBeanProvider(OriginalStockReturnPort.class),
                    mock(StockPort.class),
                    new StaticListableBeanFactory().getBeanProvider(OnlineQuotaPort.class),
                    mock(PresaleStockService.class), mock(PresaleArrivals.class), mock(StoreLocations.class));
        }
    }
}
