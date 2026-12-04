package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryConsole;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.domain.dto.InventoryVOs.BalanceVO;
import ai.neargo.inventory.domain.service.InventoryOrderTraceService.InventoryOrderTrace;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.api.open.OpenInventoryController;
import ai.neargo.shop.inventory.api.ops.OpsOpenCredentialController;
import ai.neargo.shop.inventory.route.InventoryConsoleRoute;
import ai.neargo.shop.portal.biz.BizOrderInventoryTraceController;
import ai.neargo.shop.portal.ops.OpsInventoryOrderTraceController;
import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.service.MerchantOrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static ai.neargo.shop.invbridge.StockFactsTest.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TDD-进销存独立服务与多业态 §2.31：远程形态下订单库存轨迹（AC-31.5 / AC-31.6）、开放接口与凭证吊销（AC-31.7 / AC-31.8）
 * 走服务，路径、返回结构、错误码与内嵌相同。
 */
class InventoryRemoteTraceAndOpenApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TRACE = """
            {"orderNo":"PAY-1","reservations":[{"reservationId":"RS-1","ownerId":"OW-1","status":"ALLOCATED",
             "lifecycleVersion":2,"outboundNo":null,"createdAt":"2026-12-04T10:00:00",
             "lines":[{"lineNo":1,"fulfillmentRef":"SUB-1","itemId":"IT-1","locationId":"LC-1","reservedQty":2,
               "issuedQty":2,"releasedQty":0,"outboundNo":"OB-1","issuedAt":"2026-12-04T10:05:00","updatedBy":"SYSTEM",
               "issueLedger":[{"id":7,"docNo":"OB-1","reasonCode":"SALE","qtyDelta":-2,"balanceBefore":5,
                 "balanceAfter":3,"operator":"SYSTEM","createdBy":"SYSTEM","occurredAt":"2026-12-04T10:05:00"}],
               "returns":[]}]}],
             "syncEvents":[]}""";

    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryReservationClient reservations = mock(InventoryReservationClient.class);
    /** 远程形态：没有内嵌 ACL */
    private final InventoryConsoleRoute route = new InventoryConsoleRoute(provider(null), provider(reservations),
            provider(client));

    @AfterEach
    void clear() {
        BizContext.clear();
    }

    @Test
    @DisplayName("★★★ AC-31.6：运营按订单号查轨迹 → 服务系统级轨迹，结构与内嵌相同、syncEvents 为空")
    void opsTraceReadsTheServiceAcrossTheSystem() {
        when(client.orderTraceAcross("PAY-1")).thenReturn(JSON.readTree(TRACE));
        var ops = new OpsInventoryOrderTraceController(provider(null), route, JSON);

        InventoryOrderTrace trace = ops.orderTrace("PAY-1");

        assertThat(trace.orderNo()).isEqualTo("PAY-1");
        var line = trace.reservations().getFirst().lines().getFirst();
        assertThat(line.fulfillmentRef()).isEqualTo("SUB-1");
        assertThat(line.issuedAt()).isEqualTo(LocalDateTime.of(2026, 12, 4, 10, 5));
        assertThat(line.issueLedger().getFirst().qtyDelta()).isEqualTo(-2);
        assertThat(trace.syncEvents()).isEmpty();
    }

    @Test
    @DisplayName("★★★ AC-31.5：商家查子单轨迹 → 先判单是这个商家的，再读服务上这本账的轨迹；服务不可用翻成商城码")
    void bizTraceReadsTheMerchantsBookOnTheService() {
        BizContext.set(new BizContext("M1", Set.of(), Set.of()).withStore("S1"));
        MerchantOrderService orders = mock(MerchantOrderService.class);
        OrderVO order = mock(OrderVO.class);
        when(order.payOrderNo()).thenReturn("PAY-1");
        when(orders.detail("M1", "S1", "SUB-1")).thenReturn(order);
        InventoryClient.Session session = mock(InventoryClient.Session.class);
        when(client.owner("M1", null, "SYSTEM")).thenReturn(session);
        when(session.orderTrace("PAY-1")).thenReturn(JSON.readTree(TRACE));
        var biz = new BizOrderInventoryTraceController(orders, provider(null), route, JSON);

        assertThat(biz.trace("SUB-1").reservations()).singleElement()
                .extracting(r -> r.reservationId()).isEqualTo("RS-1");

        when(session.orderTrace("PAY-1")).thenThrow(InventoryException.of(InventoryError.UNAVAILABLE));
        assertThatThrownBy(() -> biz.trace("SUB-1")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    @DisplayName("★★★ AC-31.7：开放接口 → 凭证交服务校验换商家号，再转 /console/platform；钥匙不对是同一个 401")
    void openApiVerifiesOnTheServiceThenForwards() {
        when(client.verifyOpenCredential("AK1", "SK1", "read"))
                .thenReturn(new InventoryHostApi.OpenCredentialOwner("M1", null));
        when(client.verifyOpenCredential("AK1", "SK1", "stock:sync"))
                .thenReturn(new InventoryHostApi.OpenCredentialOwner("M1", null));
        InventoryConsole console = mock(InventoryConsole.class);
        when(reservations.console(eq("M1"), any())).thenReturn(console);
        List<BalanceVO> rows = List.of(mock(BalanceVO.class));
        when(console.get(eq("/platform/balances"), anyMap(), any(tools.jackson.core.type.TypeReference.class)))
                .thenReturn(rows);
        var sync = new OpenInventoryController.SyncResult("R1", 1);
        when(console.post(eq("/platform/stock-sync"), any(), eq(OpenInventoryController.SyncResult.class)))
                .thenReturn(sync);
        var open = new OpenInventoryController(null, null, null, route);

        assertThat(open.items("AK1", "SK1", null, 100)).isSameAs(rows);
        verify(reservations).console("M1", "OPENAPI");
        assertThat(open.sync("AK1", "SK1", new OpenInventoryController.SyncReq("R1", "LC-1",
                List.of(new OpenInventoryController.SyncLine("IT-1", 3))))).isSameAs(sync);
        verify(reservations).console("M1", "OPENAPI:R1");

        when(client.verifyOpenCredential("AK1", "bad", "read"))
                .thenThrow(InventoryException.of(InventoryError.UNAUTHORIZED));
        assertThatThrownBy(() -> open.ledger("AK1", "bad", null, 100)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    @DisplayName("★★ AC-31.8：运营吊销凭证 → 服务系统级吊销（只吊本系统账本的）")
    void opsRevokeGoesToTheService() {
        new OpsOpenCredentialController(null, null, route).revoke("AK1");
        verify(client).revokeOpenCredential("AK1");
    }
}
