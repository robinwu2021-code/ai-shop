package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.RetentionExpect;
import ai.neargo.shop.invbridge.port.RemoteInventoryExecutionStockRetentionPort;
import ai.neargo.shop.spi.product.ExecutionStockMirrorEvidencePort;
import ai.neargo.shop.spi.product.ExecutionStockRetentionContract;
import ai.neargo.shop.spi.product.ExecutionStockRetentionIntentPort;
import ai.neargo.shop.spi.product.ExecutionStockRetentionPort.Outcome;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionContract;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionPort.ComponentDescriptor;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionPort.ComponentLookup;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionPort.ComponentReceipt;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionPort.ComponentRetain;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort;
import ai.neargo.shop.spi.trade.ExecutionEvidenceContract;
import ai.neargo.shop.spi.trade.ExecutionReference;
import ai.neargo.shop.spi.trade.ServiceExecutionEvidencePort;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static ai.neargo.shop.invbridge.StockFactsTest.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 远程形态的美业执行留存库存组件（TDD-进销存独立服务与多业态 §2.33 AC-33.1～AC-33.4）：期望怎么带给服务、服务的观察怎么翻成回执。
 * 写留存与已出库观察的服务一侧在 {@code inventory-svc ExecutionRetentionFlowTest}；证明与回执哈希的计算与内嵌同一段规则。
 */
class RemoteExecutionRetentionPortTest {

    private static final String HASH = "a".repeat(64);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryClient.Session session = mock(InventoryClient.Session.class);

    {
        when(client.owner("ENTITY", null, "SYSTEM")).thenReturn(session);
    }

    private RemoteInventoryExecutionStockRetentionPort port(ServiceExecutionEvidencePort evidence) {
        return new RemoteInventoryExecutionStockRetentionPort(provider(client), provider(evidence),
                provider((ExecutionStockMirrorEvidencePort) null), provider((ExecutionStockRetentionIntentPort) null),
                JSON);
    }

    @Test
    @DisplayName("★★★ AC-33.4：现查带原单号、账本、门店、执行号与确认方式；服务上没有这个组件 → UNKNOWN，回执哈希自洽")
    void queryUnknown() {
        when(session.retentionObserve(any())).thenReturn(JSON.valueToTree(Map.of("installation", "INSTALLED",
                "conflict", "STOCK_ORIGINAL_MISSING", "links", List.of())));
        var component = component();

        ComponentReceipt r = port(null).queryOriginalComponent(new ComponentLookup(component));

        assertThat(r.outcome()).isEqualTo(Outcome.UNKNOWN);
        assertThat(r.receiptHash()).isEqualTo(ExecutionEvidenceContract.digest(r.schema(), r, "receiptHash"));
        var sent = ArgumentCaptor.forClass(RetentionExpect.class);
        verify(session).retentionObserve(sent.capture());
        assertThat(sent.getValue()).isEqualTo(new RetentionExpect("ORDER", component.componentNo(), "ENTITY", 2, true,
                component.original().confirmationOperationNo(), "STORE", "EXEC"));
    }

    @Test
    @DisplayName("★★ AC-33.4：现有链接不完整按原因码回 CONFLICT；表没装好回 UNAVAILABLE；服务不可用回 PENDING，不当成没有")
    void queryFailures() {
        var lookup = new ComponentLookup(component());
        when(session.retentionObserve(any())).thenReturn(JSON.valueToTree(Map.of("installation", "INSTALLED",
                "conflict", "ORPHAN_PERMANENT_LINK")));
        assertThat(port(null).queryOriginalComponent(lookup)).extracting(ComponentReceipt::outcome, ComponentReceipt::reason)
                .containsExactly(Outcome.CONFLICT, "ORPHAN_PERMANENT_LINK");

        when(session.retentionObserve(any())).thenReturn(JSON.valueToTree(Map.of("installation", "ABSENT")));
        assertThat(port(null).queryOriginalComponent(lookup)).extracting(ComponentReceipt::outcome, ComponentReceipt::reason)
                .containsExactly(Outcome.UNAVAILABLE, "INVENTORY_RETENTION_SCHEMA_UNAVAILABLE");

        when(session.retentionObserve(any())).thenThrow(InventoryException.of(InventoryError.UNAVAILABLE));
        assertThat(port(null).queryOriginalComponent(lookup)).extracting(ComponentReceipt::outcome, ComponentReceipt::reason)
                .containsExactly(Outcome.PENDING, "INVENTORY_SERVICE_UNAVAILABLE");
    }

    @Test
    @DisplayName("★★ AC-33.2：服务给的头清单哈希与原单对不上 → PER_HEAD_MANIFEST_CONFLICT（商城侧的契约核对）")
    void manifestCheckedOnHost() {
        var component = component();
        var head = Map.<String, Object>of("ownerId", "O1", "reservationId", "R1", "externalRef", "ORDER",
                "lifecycleVersion", 2, "sourceManifestHash", "b".repeat(64), "confirmationOperationNo",
                component.original().confirmationOperationNo(), "dispositionRevision", 1, "state", "ALLOCATED");
        var line = Map.<String, Object>ofEntries(Map.entry("originalLineId", 7), Map.entry("lineNo", 1),
                Map.entry("ownerId", "O1"), Map.entry("reservationId", "R1"), Map.entry("itemId", "I1"),
                Map.entry("locationId", "L1"), Map.entry("sourceSkuNo", "SKU"), Map.entry("sourceStoreNo", "STORE"),
                Map.entry("fulfillmentRef", "FULFILLMENT"), Map.entry("originalQty", 2), Map.entry("issuedQty", 0),
                Map.entry("releasedQty", 0));
        when(session.retentionObserve(any())).thenReturn(JSON.valueToTree(Map.of("installation", "INSTALLED",
                "facts", Map.of("heads", List.of(head), "lines", List.of(line), "outbounds", List.of(),
                        "disposition", "ALLOCATED"),
                "factsDigest", HASH, "claim", Map.of("componentNo", component.componentNo()), "links", List.of())));

        assertThat(port(null).queryOriginalComponent(new ComponentLookup(component)))
                .extracting(ComponentReceipt::outcome, ComponentReceipt::reason)
                .containsExactly(Outcome.CONFLICT, "PER_HEAD_MANIFEST_CONFLICT");
    }

    @Test
    @DisplayName("★★ 没有执行证据回 UNAVAILABLE、不碰服务")
    void unavailablePaths() {
        var component = component();
        assertThat(port(null).retainComponent(new ComponentRetain(component)).reason())
                .isEqualTo("EXECUTION_EVIDENCE_UNAVAILABLE");
        verifyNoInteractions(session);
    }

    private static ComponentDescriptor component() {
        var needs = List.of(new StockDispositionPort.Need("SKU", "STORE", "FULFILLMENT", 2));
        var original = new StockDispositionPort.Original("MAIN", "ENTITY", "ORDER", "INVENTORY", 2,
                StockDispositionContract.manifestHash(needs), needs);
        var reference = new ExecutionReference("SERVICE_EXECUTION_REFERENCE_V1", new ExecutionScope("MAIN", "ENTITY",
                "STORE"), ExecutionReference.SourceKind.STORE_ORDER, "MANUAL_EXECUTION_V1", "EXEC", "GRANT", "UNIT",
                "TASK", "WORK", 1, 1, HASH, HASH, HASH, HASH, HASH, "FENCE", 1, HASH, "BTRC", HASH, "PREPARE", HASH,
                HASH, null).signed();
        var lookup = ExecutionStockRetentionContract.request(reference, original,
                StockDispositionContract.operationNo(original)).lookup();
        return InventoryExecutionStockRetentionContract.nativeComponent(lookup, "CONFIRMATION");
    }
}
