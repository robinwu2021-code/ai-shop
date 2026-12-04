package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi;
import ai.neargo.inventory.client.InventoryHostApi.BalanceRow;
import ai.neargo.inventory.client.InventoryHostApi.LedgerRow;
import ai.neargo.inventory.client.InventoryHostApi.ReportFacts;
import ai.neargo.shop.invbridge.impl.RemoteInventoryHealthService;
import ai.neargo.shop.invbridge.impl.RemoteMerchantStockDigestService;
import ai.neargo.shop.invbridge.port.RemoteInventoryReportFactsPort;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.spi.report.ReportContracts.Coverage;
import ai.neargo.shop.spi.report.ReportContracts.DayEvidence;
import ai.neargo.shop.spi.report.ReportContracts.MetricFact;
import ai.neargo.shop.spi.report.ReportContracts.Partition;
import ai.neargo.shop.spi.report.ReportContracts.Scope;
import ai.neargo.shop.spi.report.ReportContracts.SourceQuery;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static ai.neargo.shop.invbridge.StockFactsTest.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 远程形态的报表源、健康扫描、单商家概况（TDD-进销存独立服务与多业态 §2.33 AC-33.5～AC-33.7）：只翻译服务的事实。 */
class RemoteInventoryOpsTest {

    private static final Instant START = Instant.parse("2026-12-03T16:00:00Z");
    private static final Instant END = Instant.parse("2026-12-04T16:00:00Z");

    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryClient.Session session = mock(InventoryClient.Session.class);

    {
        when(client.owner("E1", null, "SYSTEM")).thenReturn(session);
    }

    @Test
    @DisplayName("★★★ AC-33.5：按冻结的业务日边界问服务；流水成进 / 出量，当前余额成实存 / 预留 / 可用，口径同内嵌")
    void reportFactsTranslate() {
        when(session.reportFacts("S1", START, END, 100)).thenReturn(new ReportFacts("O1", "L1",
                List.of(new LedgerRow(1, "I1", "IN1", "IN", LocalDateTime.now(), BigDecimal.valueOf(5), BigDecimal.valueOf(5)),
                        new LedgerRow(2, "I1", "OUT1", "OUT", LocalDateTime.now(), BigDecimal.valueOf(-2), BigDecimal.valueOf(3))),
                List.of(new BalanceRow("I1", BigDecimal.valueOf(3), BigDecimal.ONE, 4L)), Map.of("I1", "PCS"), false));

        var snap = port().readSnapshot(query(100));

        assertThat(snap.coverage()).isEqualTo(Coverage.COMPLETE);
        assertThat(snap.rowCount()).isEqualTo(3);
        assertThat(snap.facts()).extracting(MetricFact::metricCode).containsExactly("STOCK_RECEIPT_QTY",
                "STOCK_OUTBOUND_QTY", "STOCK_ON_HAND_QTY", "STOCK_RESERVED_QTY", "STOCK_AVAILABLE_QTY");
        assertThat(snap.facts().get(1).value().quantityValue()).isEqualByComparingTo("2");
        assertThat(snap.facts().get(4).value().quantityValue()).isEqualByComparingTo("2");
        assertThat(snap.facts().get(0).dimensions()).containsEntry("materialNo", "I1").containsEntry("locationNo", "L1");
    }

    @Test
    @DisplayName("★★ AC-33.5：空区间 EMPTY_VERIFIED；门店没库位 / 账本没开 / 超上限 / 缺单位都明说，不给残缺快照")
    void reportFactsRefusesIncomplete() {
        when(session.reportFacts("S1", START, END, 100))
                .thenReturn(new ReportFacts("O1", "L1", List.of(), null, Map.of(), false));
        assertThat(port().readSnapshot(query(100)).coverage()).isEqualTo(Coverage.EMPTY_VERIFIED);

        when(session.reportFacts("S1", START, END, 100))
                .thenReturn(new ReportFacts("O1", null, List.of(), null, Map.of(), false));
        assertThatThrownBy(() -> port().readSnapshot(query(100))).hasMessage("REPORT_INVENTORY_SCOPE_NOT_READY");

        when(session.reportFacts("S1", START, END, 100)).thenReturn(new ReportFacts("O1", "L1", List.of(), null, Map.of(), true));
        assertThatThrownBy(() -> port().readSnapshot(query(100))).hasMessage("REPORT_SOURCE_ROW_LIMIT");

        when(session.reportFacts("S1", START, END, 100)).thenReturn(new ReportFacts("O1", "L1",
                List.of(new LedgerRow(1, "I1", "IN1", "IN", LocalDateTime.now(), BigDecimal.ONE, BigDecimal.ONE)),
                null, Map.of(), false));
        assertThatThrownBy(() -> port().readSnapshot(query(100))).hasMessage("REPORT_INVENTORY_EVIDENCE_UNAVAILABLE");

        when(session.reportFacts("S1", START, END, 100)).thenThrow(InventoryException.of(InventoryError.NOT_FOUND, "owner"));
        assertThatThrownBy(() -> port().readSnapshot(query(100))).hasMessage("REPORT_INVENTORY_SCOPE_NOT_READY");
    }

    @Test
    @DisplayName("★★ AC-33.7：健康扫描转服务系统级结果，按商家号补名")
    void healthAddsMerchantName() {
        MchEntityMapper merchants = mock(MchEntityMapper.class);
        MchEntity e = new MchEntity();
        e.setName("一号店");
        when(merchants.selectOne(any())).thenReturn(e);
        when(client.health("ZERO_ON_SALE", 50)).thenReturn(List.of(new InventoryHostApi.HealthRow("ZERO_ON_SALE",
                "ENTITY", "E1", "I1", "SKU1", "茶", "500g", 0, 0, 0, null)));

        var rows = new RemoteInventoryHealthService(provider(client), merchants).scan("ZERO_ON_SALE", 50);

        assertThat(rows).containsExactly(new InventoryHealthService.HealthRow("ZERO_ON_SALE", "E1", "一号店", null,
                "I1", "茶", "500g", 0, 0, 0, null));
    }

    @Test
    @DisplayName("★★ AC-33.6：单商家概况转服务；服务上没开账回 null（与「零笔」分开）")
    void digest() {
        LocalDateTime last = LocalDateTime.of(2026, 12, 3, 10, 0);
        when(session.digest()).thenReturn(new InventoryHostApi.Digest("O1", 3, 1, 0, 9, last, null));
        var service = new RemoteMerchantStockDigestService(provider(client));

        assertThat(service.of("E1")).isEqualTo(new MerchantStockDigestService.Digest("E1", "O1", 3, 1, 0, 9, last, null));

        when(session.digest()).thenThrow(InventoryException.of(InventoryError.NOT_FOUND, "owner"));
        assertThat(service.of("E1")).isNull();
    }

    private RemoteInventoryReportFactsPort port() {
        return new RemoteInventoryReportFactsPort(provider(client));
    }

    private static SourceQuery query(int limit) {
        return new SourceQuery(new Partition(new Scope("MAIN", "E1", "S1"), LocalDate.of(2026, 12, 4), 1),
                new DayEvidence("D1", "P1", 0, "UTC", 0, START, END), "SYSTEM", List.of(), limit);
    }
}
