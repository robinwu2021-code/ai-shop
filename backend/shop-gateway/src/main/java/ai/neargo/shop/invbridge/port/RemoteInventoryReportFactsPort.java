package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.BalanceRow;
import ai.neargo.inventory.client.InventoryHostApi.LedgerRow;
import ai.neargo.inventory.client.InventoryHostApi.ReportFacts;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.report.ReportContracts.Attribution;
import ai.neargo.shop.spi.report.ReportContracts.Coverage;
import ai.neargo.shop.spi.report.ReportContracts.MetricFact;
import ai.neargo.shop.spi.report.ReportContracts.MetricValue;
import ai.neargo.shop.spi.report.ReportContracts.Owner;
import ai.neargo.shop.spi.report.ReportContracts.SourceKey;
import ai.neargo.shop.spi.report.ReportContracts.SourceQuery;
import ai.neargo.shop.spi.report.ReportContracts.SourceSnapshot;
import ai.neargo.shop.spi.report.ReportSourceFactsPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 远程形态的库存报表源（TDD-进销存独立服务与多业态 §2.33 AC-33.5）：与内嵌 {@code InventoryReportFactsPortAdapter}
 * 同一口径（实物数，不是成本），事实取自服务 {@code GET /report-facts}，按报表冻结的业务日边界 {@code [startsAt, endsAt)} 问。
 * 服务按自己的存储时区换算，所以不需要内嵌那个 {@code shop.inventory.report-source-zone}。
 */
@Component
@ConditionalOnInventoryService
public class RemoteInventoryReportFactsPort implements ReportSourceFactsPort {

    private final ObjectProvider<InventoryClient> client;

    public RemoteInventoryReportFactsPort(ObjectProvider<InventoryClient> client) {
        this.client = client;
    }

    @Override
    public SourceKey source() {
        return new SourceKey(Owner.INVENTORY, "STOCK");
    }

    @Override
    public SourceSnapshot readSnapshot(SourceQuery q) {
        var scope = q.partition().scope();
        if (!"MAIN".equals(scope.tenantNo())) throw new IllegalArgumentException("REPORT_SCOPE_UNSUPPORTED");
        Instant snapshotAt = Instant.now();
        ReportFacts f;
        try {
            f = client.getObject().owner(scope.entityNo(), null, "SYSTEM")
                    .reportFacts(scope.storeNo(), q.day().startsAt(), q.day().endsAt(), q.rowLimit());
        } catch (InventoryException e) {
            throw new IllegalStateException(e.error() == InventoryError.NOT_FOUND
                    ? "REPORT_INVENTORY_SCOPE_NOT_READY" : "REPORT_INVENTORY_EVIDENCE_UNAVAILABLE", e);
        }
        if (f.locationId() == null) throw new IllegalStateException("REPORT_INVENTORY_SCOPE_NOT_READY");
        if (f.truncated()) throw new IllegalStateException("REPORT_SOURCE_ROW_LIMIT");
        List<MetricFact> facts = new ArrayList<>();
        List<Object> evidence = new ArrayList<>();
        for (LedgerRow row : f.ledger()) {
            String unit = unit(f, row.itemId());
            if (row.qtyDelta() == null || row.balanceAfter() == null) unavailable();
            String code = switch (row.docKind()) {
                case "IN" -> "STOCK_RECEIPT_QTY";
                case "OUT" -> "STOCK_OUTBOUND_QTY";
                default -> throw new IllegalStateException("REPORT_INVENTORY_DIRECTION_UNSUPPORTED");
            };
            BigDecimal amount = "OUT".equals(row.docKind()) ? row.qtyDelta().negate() : row.qtyDelta();
            facts.add(quantity(code, "INVENTORY_MOVEMENT_DAY", dims(row.itemId(), f), amount, unit));
            evidence.add(List.of(row.id(), row.itemId(), row.docNo(), row.docKind(), row.occurredAt(),
                    row.qtyDelta(), row.balanceAfter(), unit));
        }
        int count = f.ledger().size();
        if (f.balances() != null) {
            count += f.balances().size();
            for (BalanceRow b : f.balances()) {
                String unit = unit(f, b.itemId());
                if (b.onHand() == null || b.reserved() == null) unavailable();
                var dims = dims(b.itemId(), f);
                facts.add(quantity("STOCK_ON_HAND_QTY", "INVENTORY_BALANCE_DAY", dims, b.onHand(), unit));
                facts.add(quantity("STOCK_RESERVED_QTY", "INVENTORY_BALANCE_DAY", dims, b.reserved(), unit));
                facts.add(quantity("STOCK_AVAILABLE_QTY", "INVENTORY_BALANCE_DAY", dims,
                        b.onHand().subtract(b.reserved()), unit));
                evidence.add(List.of(b.itemId(), b.onHand(), b.reserved(), Objects.toString(b.version(), ""), unit));
            }
        }
        String digest = PricingSnapshotHash.of(List.of(q.partition(), q.day(), f.ownerId(), f.locationId(), "SVC",
                evidence));
        return new SourceSnapshot(q.partition(), source(), digest, digest, snapshotAt, count, digest,
                count == 0 ? Coverage.EMPTY_VERIFIED : Coverage.COMPLETE, null, facts, List.of());
    }

    private static Map<String, String> dims(String itemId, ReportFacts f) {
        return Map.of("materialNo", itemId, "ownerId", f.ownerId(), "locationNo", f.locationId());
    }

    private static String unit(ReportFacts f, String itemId) {
        String unit = f.baseUom() == null ? null : f.baseUom().get(itemId);
        if (unit == null) unavailable();
        return unit;
    }

    private static MetricFact quantity(String code, String set, Map<String, String> dimensions, BigDecimal amount,
                                       String unit) {
        return new MetricFact(code, set, Attribution.OCCURRENCE, dimensions, Map.of(), MetricValue.quantity(amount, unit));
    }

    private static void unavailable() {
        throw new IllegalStateException("REPORT_INVENTORY_EVIDENCE_UNAVAILABLE");
    }
}
