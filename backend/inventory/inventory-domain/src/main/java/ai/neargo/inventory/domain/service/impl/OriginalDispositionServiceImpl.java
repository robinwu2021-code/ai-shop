package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvOutboundLine;
import ai.neargo.inventory.domain.entity.InvOutboundOrder;
import ai.neargo.inventory.domain.entity.InvReservation;
import ai.neargo.inventory.domain.entity.InvReservationLine;
import ai.neargo.inventory.domain.entity.InvStockBalance;
import ai.neargo.inventory.domain.mapper.InventoryMappers.BalanceMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundOrderMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationMapper;
import ai.neargo.inventory.domain.policy.ExecutionStockRetentionGuard;
import ai.neargo.inventory.domain.service.OriginalDispositionService;
import ai.neargo.inventory.domain.service.ReservationService;
import ai.neargo.inventory.domain.support.SourceStock;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 原单处置，照搬商城内嵌 {@code ReservationDispositionServiceImpl}（§2.30）：原单的预留行、护住它的余额、
 * 实际过账的出库单三样一起证明处置到了哪一步。差别只在业主由调用方给定。
 */
@Service
@ConditionalOnInventory
public class OriginalDispositionServiceImpl implements OriginalDispositionService {

    private static final String RESERVED = "RESERVED";
    private static final String ALLOCATED = "ALLOCATED";
    private static final String CONSUMED = "CONSUMED";
    private static final String RELEASED = "RELEASED";
    private static final String EXPIRED = "EXPIRED";
    private static final String MISSING = "MISSING";
    private static final String INCONSISTENT = "INCONSISTENT";

    private final ReservationMapper heads;
    private final ReservationLineMapper lines;
    private final BalanceMapper balances;
    private final OutboundOrderMapper outbound;
    private final OutboundLineMapper outboundLines;
    private final ReservationService reservations;
    private final ExecutionStockRetentionGuard retention;

    public OriginalDispositionServiceImpl(ReservationMapper heads, ReservationLineMapper lines, BalanceMapper balances,
                                          OutboundOrderMapper outbound, OutboundLineMapper outboundLines,
                                          ReservationService reservations, ExecutionStockRetentionGuard retention) {
        this.heads = heads;
        this.lines = lines;
        this.balances = balances;
        this.outbound = outbound;
        this.outboundLines = outboundLines;
        this.reservations = reservations;
        this.retention = retention;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Verdict releaseOriginal(String ownerId, Original original) {
        Snapshot snapshot = load(original);
        retention.requireUnretained(snapshot.heads());
        String invalid = invalid(ownerId, original, snapshot);
        Snapshot before = snapshot;
        boolean held = invalid == null
                && before.heads().stream().allMatch(head -> "HELD".equals(head.getStatus())
                        && head.getConfirmationOperationNo() == null
                        && protectedOriginal(head, before.lines().get(head.getReservationId())))
                && before.rows().allMatch(row -> nz(row.getIssuedQty()) == 0 && nz(row.getReleasedQty()) == 0);
        if (held) {
            for (InvReservation head : snapshot.heads()) {
                reservations.cancelByRef(head.getOwnerId(), head.getExternalRef());
            }
            snapshot = load(original);
        }
        Snapshot terminal = snapshot;
        boolean released = invalid(ownerId, original, terminal) == null
                && terminal.heads().stream().allMatch(head -> (RELEASED.equals(head.getStatus())
                        || EXPIRED.equals(head.getStatus())) && head.getConfirmationOperationNo() == null)
                && terminal.rows().allMatch(row -> nz(row.getIssuedQty()) == 0
                        && nz(row.getReleasedQty()) == row.getQty());
        String outcome = released ? RELEASED : snapshot.heads().isEmpty() ? "UNKNOWN" : "REJECTED";
        String reason = released ? null : invalid == null ? "STOCK_NOT_RELEASABLE" : invalid;
        return new Verdict(outcome, released ? RELEASED : INCONSISTENT, reason, evidence(snapshot));
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Verdict observeReservation(String ownerId, Original original) {
        Snapshot snapshot = load(original);
        String invalid = invalid(ownerId, original, snapshot);
        boolean held = invalid == null
                && snapshot.heads().stream().allMatch(head -> "HELD".equals(head.getStatus())
                        && head.getConfirmationOperationNo() == null
                        && head.getExpiresAt() != null && head.getExpiresAt().isAfter(LocalDateTime.now())
                        && protectedOriginal(head, snapshot.lines().get(head.getReservationId())))
                && snapshot.rows().allMatch(row -> nz(row.getIssuedQty()) == 0 && nz(row.getReleasedQty()) == 0);
        String outcome = held ? RESERVED : snapshot.heads().isEmpty() ? "UNKNOWN" : "REJECTED";
        String reason = held ? null : invalid == null ? "STOCK_NOT_HELD" : invalid;
        return new Verdict(outcome, held ? RESERVED : INCONSISTENT, reason, evidence(snapshot));
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Verdict confirmOriginal(String ownerId, Original original, String operationNo) {
        Snapshot snapshot = load(original);
        Verdict before = inspect(ownerId, original, operationNo, snapshot);
        if (!"PENDING".equals(before.outcome())) {
            return before;
        }
        retention.requireUnretained(snapshot.heads());
        for (InvReservation head : snapshot.heads()) {
            if (head.getConfirmationOperationNo() == null) {
                if (!"HELD".equals(head.getStatus())) {
                    return new Verdict("REJECTED", INCONSISTENT, "UNTRACKED_COMPLETED_ORIGINAL", evidence(snapshot));
                }
                head.setConfirmationOperationNo(operationNo);
                head.setDispositionRevision(Math.addExact(head.getDispositionRevision(), 1));
                if (heads.updateById(head) != 1) {
                    throw InventoryException.of(InventoryError.CONFLICT, "disposition");
                }
            }
        }
        // v2 只认领：分配由宿主付款后的分配命令完成，认领本身一件都不分配
        if (original.lifecycleVersion() == 1) {
            reservations.commit(ownerId, original.orderNo(), "MANUAL_SERVICE");
        }
        return inspect(ownerId, original, operationNo, load(original));
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Verdict observeOriginal(String ownerId, Original original, String operationNo) {
        return inspect(ownerId, original, operationNo, load(original));
    }

    private Snapshot load(Original original) {
        List<InvReservation> found = heads.lockOriginal(original.orderNo());
        Map<String, List<InvReservationLine>> all = new LinkedHashMap<>();
        for (InvReservation head : found) {
            all.put(head.getReservationId(), lines.lockOriginal(head.getReservationId()));
        }
        return new Snapshot(found, all);
    }

    private Verdict inspect(String ownerId, Original original, String operation, Snapshot snapshot) {
        String invalid = invalid(ownerId, original, snapshot);
        if (invalid != null) {
            return rejected(snapshot, snapshot.heads().isEmpty() ? MISSING : INCONSISTENT, invalid);
        }
        if (snapshot.heads().stream().anyMatch(head -> EXPIRED.equals(head.getStatus()))) {
            return rejected(snapshot, EXPIRED, "STOCK_EXPIRED");
        }
        if (snapshot.heads().stream().anyMatch(head -> RELEASED.equals(head.getStatus()))
                || snapshot.rows().anyMatch(row -> nz(row.getReleasedQty()) > 0)) {
            return rejected(snapshot, RELEASED, "STOCK_RELEASED");
        }
        if (snapshot.heads().stream().anyMatch(head -> head.getConfirmationOperationNo() != null
                && !operation.equals(head.getConfirmationOperationNo()))) {
            return rejected(snapshot, INCONSISTENT, "STOCK_OPERATION_CONFLICT");
        }
        boolean held = snapshot.heads().stream().allMatch(head -> "HELD".equals(head.getStatus()));
        boolean allocated = original.lifecycleVersion() == 2
                && snapshot.heads().stream().allMatch(head -> ALLOCATED.equals(head.getStatus()));
        boolean consumed = snapshot.heads().stream().allMatch(head -> "COMMITTED".equals(head.getStatus()));
        if (held || allocated) {
            for (InvReservation head : snapshot.heads()) {
                List<InvReservationLine> rows = snapshot.lines().get(head.getReservationId());
                if (rows.stream().anyMatch(row -> nz(row.getIssuedQty()) != 0) || !protectedOriginal(head, rows)) {
                    return rejected(snapshot, INCONSISTENT, "STOCK_PROTECTION_MISSING");
                }
            }
        }
        boolean marked = snapshot.heads().stream()
                .allMatch(head -> operation.equals(head.getConfirmationOperationNo()));
        if (consumed) {
            if (!marked || !consumedEvidence(snapshot, original.lifecycleVersion())) {
                return rejected(snapshot, INCONSISTENT, "STOCK_OUTBOUND_UNPROVEN");
            }
            return new Verdict("APPLIED", CONSUMED, null, evidence(snapshot));
        }
        if (allocated && marked) {
            return new Verdict("APPLIED", ALLOCATED, null, evidence(snapshot));
        }
        if (held) {
            return new Verdict("PENDING", RESERVED, "STOCK_RESERVED", evidence(snapshot));
        }
        return rejected(snapshot, INCONSISTENT, "STOCK_MIXED_DISPOSITION");
    }

    /** 原单对不上的原因；对得上为空。业主必须是调用方，清单哈希按实际预留行重算 */
    private String invalid(String ownerId, Original original, Snapshot snapshot) {
        if (snapshot.heads().isEmpty()) {
            return "STOCK_ORIGINAL_MISSING";
        }
        List<SourceStock.Qty> needs = new ArrayList<>();
        for (InvReservation head : snapshot.heads()) {
            if (!Objects.equals(ownerId, head.getOwnerId())
                    || !Objects.equals(original.lifecycleVersion(), head.getLifecycleVersion())
                    || !Objects.equals(original.manifestHash(), head.getSourceManifestHash())
                    || head.getDispositionRevision() == null || head.getDispositionRevision() < 1) {
                return "STOCK_OWNER_MANIFEST_CONFLICT";
            }
            List<InvReservationLine> rows = snapshot.lines().get(head.getReservationId());
            if (rows.isEmpty()) {
                return "STOCK_MANIFEST_COVERAGE";
            }
            for (InvReservationLine row : rows) {
                if (!head.getOwnerId().equals(row.getOwnerId()) || row.getSourceSkuNo() == null
                        || row.getFulfillmentRef() == null || row.getQty() == null || row.getQty() <= 0
                        || row.getItemId() == null || row.getLocationId() == null
                        || nz(row.getIssuedQty()) < 0 || nz(row.getReleasedQty()) < 0
                        || nz(row.getIssuedQty()) + nz(row.getReleasedQty()) > row.getQty()) {
                    return "STOCK_LINE_CONFLICT";
                }
                needs.add(new SourceStock.Qty(row.getSourceSkuNo(), row.getQty(), row.getSourceStoreNo(),
                        row.getFulfillmentRef(), head.getLifecycleVersion()));
            }
        }
        return SourceStock.manifestHash(SourceStock.needs(needs)).equals(original.manifestHash())
                ? null : "STOCK_MANIFEST_COVERAGE";
    }

    /** 余额里还护着这几行（占用与实存都不少于原单量） */
    private boolean protectedOriginal(InvReservation head, List<InvReservationLine> rows) {
        Map<String, Integer> totals = new TreeMap<>();
        for (InvReservationLine row : rows) {
            totals.merge(row.getItemId() + ":" + row.getLocationId(), row.getQty(), Math::addExact);
        }
        for (InvReservationLine row : rows) {
            InvStockBalance balance = balances.selectOne(Wrappers.<InvStockBalance>lambdaQuery()
                    .eq(InvStockBalance::getOwnerId, head.getOwnerId())
                    .eq(InvStockBalance::getItemId, row.getItemId())
                    .eq(InvStockBalance::getLocationId, row.getLocationId())
                    .last("FOR UPDATE"));
            int need = totals.get(row.getItemId() + ":" + row.getLocationId());
            if (balance == null || balance.getReserved() == null || balance.getOnHand() == null
                    || balance.getReserved() < need || balance.getOnHand() < need) {
                return false;
            }
        }
        return true;
    }

    private boolean consumedEvidence(Snapshot snapshot, int lifecycle) {
        for (InvReservation head : snapshot.heads()) {
            List<InvReservationLine> rows = snapshot.lines().get(head.getReservationId());
            if (lifecycle == 1) {
                if (!outboundMatches(head, head.getOutboundNo(), rows)) {
                    return false;
                }
                continue;
            }
            if (rows.stream().anyMatch(row -> nz(row.getIssuedQty()) != row.getQty() || row.getOutboundNo() == null)) {
                return false;
            }
            Map<String, List<InvReservationLine>> groups = new LinkedHashMap<>();
            for (InvReservationLine row : rows) {
                groups.computeIfAbsent(row.getOutboundNo(), key -> new ArrayList<>()).add(row);
            }
            for (var entry : groups.entrySet()) {
                if (!outboundMatches(head, entry.getKey(), entry.getValue())) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean outboundMatches(InvReservation head, String no, List<InvReservationLine> expected) {
        if (no == null) {
            return false;
        }
        InvOutboundOrder record = outbound.selectOne(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOutboundNo, no));
        if (record == null || !"POSTED".equals(record.getStatus()) || !"SALE".equals(record.getPurpose())
                || !head.getOwnerId().equals(record.getOwnerId())
                || !head.getExternalRef().equals(record.getSourceRef())
                || !head.getReservationId().equals(record.getReservationId())
                || expected.stream().anyMatch(row -> !record.getLocationId().equals(row.getLocationId()))) {
            return false;
        }
        Map<String, Integer> wanted = new TreeMap<>();
        for (InvReservationLine row : expected) {
            wanted.merge(row.getItemId(), row.getQty(), Math::addExact);
        }
        Map<String, Integer> actual = new TreeMap<>();
        for (InvOutboundLine row : outboundLines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                .eq(InvOutboundLine::getOutboundNo, no))) {
            if (!head.getOwnerId().equals(row.getOwnerId()) || row.getQty() == null || row.getQty() <= 0) {
                return false;
            }
            actual.merge(row.getItemId(), row.getQty(), Math::addExact);
        }
        return wanted.equals(actual)
                && Objects.equals(record.getTotalQty(), wanted.values().stream().mapToInt(Integer::intValue).sum());
    }

    private Verdict rejected(Snapshot snapshot, String state, String reason) {
        return new Verdict("REJECTED", state, reason, evidence(snapshot));
    }

    private static List<Line> evidence(Snapshot snapshot) {
        List<Line> result = new ArrayList<>();
        for (InvReservation head : snapshot.heads()) {
            boolean consumed = "COMMITTED".equals(head.getStatus());
            String lineState = consumed ? CONSUMED
                    : ALLOCATED.equals(head.getStatus()) ? ALLOCATED
                    : "HELD".equals(head.getStatus()) ? RESERVED
                    : EXPIRED.equals(head.getStatus()) ? EXPIRED
                    : RELEASED.equals(head.getStatus()) ? RELEASED : INCONSISTENT;
            for (InvReservationLine row : snapshot.lines().get(head.getReservationId())) {
                int qty = nz(row.getQty());
                result.add(new Line(head.getReservationId() + ":" + row.getLineNo(), row.getSourceSkuNo(),
                        row.getSourceStoreNo(), row.getFulfillmentRef(), head.getOwnerId(), row.getItemId(),
                        row.getLocationId(), qty, ALLOCATED.equals(lineState) ? qty : 0,
                        consumed ? qty : nz(row.getIssuedQty()), nz(row.getReleasedQty()),
                        head.getDispositionRevision() == null ? 0 : head.getDispositionRevision(), lineState));
            }
        }
        return result;
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    private record Snapshot(List<InvReservation> heads, Map<String, List<InvReservationLine>> lines) {
        java.util.stream.Stream<InvReservationLine> rows() {
            return lines.values().stream().flatMap(List::stream);
        }
    }
}
