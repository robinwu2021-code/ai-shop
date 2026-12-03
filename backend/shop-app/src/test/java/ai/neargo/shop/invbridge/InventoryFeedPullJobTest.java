package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.job.JobSupport;
import ai.neargo.shop.product.legacy.LegacyStockMappers.StoreStockSyncMapper;
import ai.neargo.shop.product.legacy.PrdStoreStockSync;
import ai.neargo.shop.product.service.InvManagedService;
import ai.neargo.shop.product.service.StockSyncService;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** 远程形态拉事件流回写线上额度（TDD-进销存独立服务与多业态 §2.29 AC-71）。 */
class InventoryFeedPullJobTest {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryClient.Session session = mock(InventoryClient.Session.class);
    private final StockSyncService stockSync = mock(StockSyncService.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final StockReconcileService reconcile = mock(StockReconcileService.class);
    private final StoreStockSyncMapper syncMapper = mock(StoreStockSyncMapper.class);
    private final InventoryWritebackService writeback = new InventoryWritebackService(stockSync,
            mock(InvManagedService.class), mock(InventoryProductPort.class), mock(StockFacts.class), merchants,
            StockFactsTest.provider(null), reconcile);
    private final InventoryFeedPullJob job = new InventoryFeedPullJob(client, writeback, syncMapper, json,
            mock(JobSupport.class));

    @BeforeEach
    void setUp() {
        PrdStoreStockSync a = new PrdStoreStockSync();
        a.setEntityNo("E");
        a.setStoreNo("A");
        a.setEnabled(1);
        when(syncMapper.selectList(any())).thenReturn(List.of(a));
        when(client.owner("E", null, "SYSTEM")).thenReturn(session);
        // 三家店：A、B 开了同步，C 没开
        when(merchants.storeNos("E")).thenReturn(List.of("A", "B", "C"));
        when(stockSync.enabled("A")).thenReturn(true);
        when(stockSync.enabled("B")).thenReturn(true);
        when(stockSync.enabled("C")).thenReturn(false);
    }

    private JsonNode page(String events) {
        return json.readTree("{\"events\":[" + events + "],\"lastSeq\":0,\"ackedSeq\":0}");
    }

    private static String posted(long seq, String eventId, String... skus) {
        String refs = String.join(",", java.util.Arrays.stream(skus).map(s -> "\\\"" + s + "\\\"").toList());
        return "{\"seq\":" + seq + ",\"eventId\":\"" + eventId + "\",\"type\":\"DocumentPosted\",\"resourceId\":\"D"
                + seq + "\",\"payload\":\"{\\\"docNo\\\":\\\"D" + seq + "\\\",\\\"docKind\\\":\\\"OUT\\\",\\\"itemRefs\\\":["
                + refs + "]}\"}";
    }

    @Test
    @DisplayName("★★★ 两条过账：开了同步的每家店 × 每个 SKU 各写一次，来源 = 事件号；整页处理完确认最后序号")
    void processesPageThenAcks() {
        when(session.events(null, InventoryFeedPullJob.PAGE)).thenReturn(page(
                posted(11, "EV11", "K1", "K2") + ","
                        + "{\"seq\":12,\"eventId\":\"EV12\",\"type\":\"ReservationExpired\",\"payload\":\"{}\"},"
                        + posted(13, "EV13", "K3")));

        var result = job.run(null);

        assertThat(result.status()).isEqualTo(JobStatus.SUCCESS);
        for (String store : List.of("A", "B")) {
            verify(reconcile).sync("E", store, "K1", "EV11", true, "AUTO_SYNC");
            verify(reconcile).sync("E", store, "K2", "EV11", true, "AUTO_SYNC");
            verify(reconcile).sync("E", store, "K3", "EV13", true, "AUTO_SYNC");
        }
        verifyNoMoreInteractions(reconcile);
        verify(session).ackEvents(13L);
    }

    @Test
    @DisplayName("★★★ 服务不可用：这个主体停下、不确认，作业记失败")
    void unavailableDoesNotAck() {
        when(session.events(null, InventoryFeedPullJob.PAGE)).thenReturn(page(posted(21, "EV21", "K1")));
        when(reconcile.sync(anyString(), anyString(), anyString(), anyString(), anyBoolean(), anyString()))
                .thenThrow(new InventoryException(InventoryError.UNAVAILABLE));

        var result = job.run(null);

        assertThat(result.status()).isEqualTo(JobStatus.FAILED);
        verify(session, never()).ackEvents(anyLong());
    }

    @Test
    @DisplayName("★★ 拉取本身失败（熔断 / 超时）：不确认")
    void pullFailureDoesNotAck() {
        when(session.events(null, InventoryFeedPullJob.PAGE)).thenThrow(new InventoryException(InventoryError.UNAVAILABLE));

        assertThat(job.run(null).status()).isEqualTo(JobStatus.FAILED);
        verify(session, never()).ackEvents(anyLong());
        verify(reconcile, never()).sync(any(), any(), any(), any(), anyBoolean(), any());
    }

    @Test
    @DisplayName("★ 没有新事件：不确认、不写")
    void emptyFeed() {
        when(session.events(null, InventoryFeedPullJob.PAGE)).thenReturn(page(""));
        assertThat(job.run(null).status()).isEqualTo(JobStatus.SUCCESS);
        verify(session, never()).ackEvents(anyLong());
        verify(reconcile, never()).sync(any(), any(), any(), any(), anyBoolean(), any());
        verify(stockSync, never()).enabled(eq("C"));
    }
}
