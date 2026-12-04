package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvExecutionRetention;
import ai.neargo.inventory.domain.entity.InvExecutionRetentionClaim;
import ai.neargo.inventory.domain.entity.InvLedger;
import ai.neargo.inventory.domain.entity.InvOutboundLine;
import ai.neargo.inventory.domain.entity.InvOutboundOrder;
import ai.neargo.inventory.domain.entity.InvOwner;
import ai.neargo.inventory.domain.entity.InvReservation;
import ai.neargo.inventory.domain.entity.InvReservationLine;
import ai.neargo.inventory.domain.entity.InvStockBalance;
import ai.neargo.inventory.domain.mapper.InventoryMappers.BalanceMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ExecutionRetentionClaimMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ExecutionRetentionMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.LedgerMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundOrderMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.ReservationMapper;
import ai.neargo.inventory.domain.mapper.RefundRestoreMapper;
import ai.neargo.inventory.domain.mapper.ReturnReceiptMapper;
import ai.neargo.inventory.domain.policy.ExecutionStockRetentionSchemaVerifier;
import ai.neargo.inventory.domain.service.HostExecutionRetentionService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

@ConditionalOnInventory
@Service
public class HostExecutionRetentionServiceImpl implements HostExecutionRetentionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String FACTS_CHANGED = "FACTS_CHANGED";

    private final ReservationMapper heads;
    private final ReservationLineMapper lines;
    private final OwnerMapper owners;
    private final BalanceMapper balances;
    private final OutboundOrderMapper outbound;
    private final OutboundLineMapper outboundLines;
    private final LedgerMapper ledger;
    private final RefundRestoreMapper refunds;
    private final ReturnReceiptMapper returns;
    private final ExecutionRetentionMapper links;
    private final ExecutionRetentionClaimMapper claims;
    private final ExecutionStockRetentionSchemaVerifier schema;

    public HostExecutionRetentionServiceImpl(ReservationMapper heads, ReservationLineMapper lines, OwnerMapper owners,
            BalanceMapper balances, OutboundOrderMapper outbound, OutboundLineMapper outboundLines, LedgerMapper ledger,
            RefundRestoreMapper refunds, ReturnReceiptMapper returns, ExecutionRetentionMapper links,
            ExecutionRetentionClaimMapper claims,
            @Qualifier("inventoryExecutionStockRetentionSchemaVerifier") ExecutionStockRetentionSchemaVerifier schema) {
        this.heads = heads;
        this.lines = lines;
        this.owners = owners;
        this.balances = balances;
        this.outbound = outbound;
        this.outboundLines = outboundLines;
        this.ledger = ledger;
        this.refunds = refunds;
        this.returns = returns;
        this.links = links;
        this.claims = claims;
        this.schema = schema;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Observation observe(String ownerId, Expect expect) {
        return locked(ownerId, expect, (snapshot, claim, retained, facts) -> null);
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Observation retain(String ownerId, Expect expect, String factsDigest, InvExecutionRetentionClaim claim,
                              Map<Long, String> rowJson) {
        return locked(ownerId, expect, (snapshot, prior, existing, facts) -> {
            if (prior != null) {
                return null;
            }
            check(existing.isEmpty(), "ORPHAN_COMPONENT_LINKS");
            check(digest(facts).equals(factsDigest), FACTS_CHANGED);
            // 永久关联：同一预留不论终态与否，被别的执行号留存过就不再留存
            for (var head : snapshot.heads()) {
                for (var link : links.lockReservation(head.getOwnerId(), head.getReservationId())) {
                    check(!expect.executionNo().equals(link.getExecutionNo()), "PERMANENT_EXECUTION_ASSOCIATION");
                }
            }
            check(expect.componentNo().equals(claim.getComponentNo())
                    && expect.executionNo().equals(claim.getExecutionNo())
                    && expect.entityRef().equals(claim.getSourceEntityNo()), "CLAIM_IDENTITY_CONFLICT");
            check(Objects.equals(claim.getOwnerSetCount(), facts.lines().size()) && rowJson != null
                    && facts.lines().stream().allMatch(l -> rowJson.get(l.originalLineId()) != null),
                    "PERMANENT_COMPONENT_COVERAGE");
            // 证明里的哈希与 JSON（owner_set_*、各 *_json）由宿主按它的契约类型算好，服务照存
            claim.setId(null);
            claim.setState("RETAINED");
            claim.setClaimRevision(0L);
            claim.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            claim.setUpdatedAt(claim.getCreatedAt());
            claim.setUpdatedBy(claim.getCreatedBy());
            try {
                insert(claims.insert(claim));
                for (Line line : facts.lines()) {
                    Head head = facts.heads().stream().filter(h -> h.reservationId().equals(line.reservationId()))
                            .findFirst().orElseThrow();
                    insert(links.insert(link(claim, head, line, facts.disposition(), rowJson.get(line.originalLineId()))));
                }
            } catch (DuplicateKeyException collision) {
                throw InventoryException.of(InventoryError.CONFLICT, "PERMANENT_EXECUTION_ASSOCIATION");
            }
            return null;
        });
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Observation recordIssued(String ownerId, Expect expect, String factsDigest, String observationJson,
                                    String observationHash) {
        return locked(ownerId, expect, (snapshot, claim, retained, facts) -> {
            check(claim != null && "RETAINED".equals(claim.getState()), "COMPONENT_UNKNOWN");
            check("CONSUMED".equals(facts.disposition()), "ORIGINAL_NOT_CONSUMED");
            check(digest(facts).equals(factsDigest), FACTS_CHANGED);
            if (claim.getIssueObservationHash() == null && claim.getIssueObservationJson() == null) {
                insert(claims.recordIssued(claim, observationJson, observationHash));
            } else {
                check(observationHash.equals(claim.getIssueObservationHash())
                        && observationJson.equals(claim.getIssueObservationJson()), "ISSUE_OBSERVATION_CONFLICT");
            }
            for (var link : retained) {
                if (link.getIssueObservationHash() == null && link.getIssueObservationJson() == null) {
                    insert(links.recordIssued(link, observationJson, observationHash));
                } else {
                    check(observationHash.equals(link.getIssueObservationHash())
                            && observationJson.equals(link.getIssueObservationJson()), "ISSUE_OBSERVATION_CONFLICT");
                }
            }
            return null;
        });
    }

    // ── 锁、核对、事实 ────────────────────────────────────────────────

    private interface Step {
        /** 返回非空即作为结果；返回空则锁内重读一遍作为结果 */
        Observation apply(Snapshot snapshot, InvExecutionRetentionClaim claim, List<InvExecutionRetention> retained,
                          Facts facts);
    }

    private Observation locked(String ownerId, Expect expect, Step step) {
        var installation = schema.installation();
        if (installation != ExecutionStockRetentionSchemaVerifier.Installation.INSTALLED) {
            return new Observation(installation.name(), null, null, null, null, null);
        }
        Snapshot snapshot;
        try {
            snapshot = lock(ownerId, expect);
        } catch (Conflict c) {
            return new Observation("INSTALLED", c.getMessage(), null, null, null, null);
        }
        var claim = claims.lockComponent(expect.componentNo());
        var retained = links.lockComponent(expect.componentNo());
        Facts facts;
        try {
            facts = prove(ownerId, expect, snapshot);
        } catch (Conflict c) {
            return new Observation("INSTALLED", c.getMessage(), null, null, claim, retained);
        }
        try {
            Observation early = step.apply(snapshot, claim, retained, facts);
            if (early != null) {
                return early;
            }
        } catch (Conflict c) {
            return new Observation("INSTALLED", c.getMessage(), facts, digest(facts), claim, retained);
        }
        return new Observation("INSTALLED", null, facts, digest(facts), claims.lockComponent(expect.componentNo()),
                links.lockComponent(expect.componentNo()));
    }

    private Snapshot lock(String ownerId, Expect expect) {
        List<InvReservation> roots = heads.selectList(Wrappers.<InvReservation>lambdaQuery()
                .eq(InvReservation::getOwnerId, ownerId).eq(InvReservation::getExternalRef, expect.orderRef())
                .orderByAsc(InvReservation::getOwnerId, InvReservation::getReservationId).last("FOR UPDATE"));
        List<InvReservationLine> rows = new ArrayList<>();
        for (var head : roots) {
            rows.addAll(lines.lockOriginal(head.getReservationId()));
        }
        // 现有永久链接必须落在原单行上、头行一致（同内嵌 lock）
        for (var head : roots) {
            for (var link : links.lockReservation(head.getOwnerId(), head.getReservationId())) {
                check(rows.stream().anyMatch(line -> line.getId().equals(link.getOriginalLineId()))
                        && link.getRetentionRevision() != null && link.getRetentionRevision() >= 0
                        && List.of("RETAINED", "RELEASED_NO_EFFECT").contains(link.getState()),
                        "INVALID_PERMANENT_LINK");
                var header = claims.lockComponent(link.getComponentNo());
                check(header != null && Objects.equals(link.getRequestHash(), header.getRequestHash())
                        && Objects.equals(link.getReferenceHash(), header.getReferenceHash())
                        && Objects.equals(link.getComponentDescriptorHash(), header.getComponentDescriptorHash())
                        && Objects.equals(header.getState(), "RETAINED".equals(link.getState())
                                ? "RETAINED" : "SEALED_NO_EFFECT"), "ORPHAN_PERMANENT_LINK");
            }
        }
        return new Snapshot(roots, rows);
    }

    /** 同内嵌 prove 的库存一侧；按头的清单哈希、整单清单与组件期望的比对在宿主 */
    private Facts prove(String ownerId, Expect expect, Snapshot snapshot) {
        check(!snapshot.heads().isEmpty() && !snapshot.lines().isEmpty(), "STOCK_ORIGINAL_MISSING");
        boolean allocated = snapshot.heads().stream().allMatch(h -> "ALLOCATED".equals(h.getStatus()));
        boolean consumed = snapshot.heads().stream().allMatch(h -> "COMMITTED".equals(h.getStatus()));
        check(allocated && expect.lifecycleVersion() == 2 || consumed, "STOCK_NOT_WHOLE_START_READY");
        InvOwner owner = owners.selectOne(Wrappers.<InvOwner>lambdaQuery().eq(InvOwner::getOwnerId, ownerId)
                .last("FOR UPDATE"));
        List<Head> headFacts = new ArrayList<>();
        List<Line> lineFacts = new ArrayList<>();
        for (var head : snapshot.heads()) {
            check(owner != null && expect.entityRef().equals(owner.getExternalRef())
                    && Objects.equals(expect.lifecycleVersion(), head.getLifecycleVersion())
                    && (expect.nativeConfirmation()
                            ? expect.confirmationOperationNo().equals(head.getConfirmationOperationNo())
                            : head.getConfirmationOperationNo() == null
                                || expect.confirmationOperationNo().equals(head.getConfirmationOperationNo()))
                    && head.getDispositionRevision() != null && head.getDispositionRevision() > 0,
                    "NATIVE_HEAD_CONFIRMATION_CONFLICT");
            var own = snapshot.lines().stream().filter(l -> head.getReservationId().equals(l.getReservationId())).toList();
            check(!own.isEmpty(), "STOCK_LINE_COVERAGE");
            var seen = new HashSet<Integer>();
            for (var line : own) {
                check(line.getId() != null && line.getId() > 0 && line.getLineNo() != null && line.getLineNo() > 0
                        && seen.add(line.getLineNo()) && head.getOwnerId().equals(line.getOwnerId())
                        && line.getItemId() != null && line.getLocationId() != null && line.getSourceSkuNo() != null
                        && expect.storeRef().equals(line.getSourceStoreNo())
                        && line.getFulfillmentRef() != null && line.getQty() != null && line.getQty() > 0
                        && line.getIssuedQty() != null && line.getReleasedQty() != null
                        && line.getReleasedQty() == 0 && (allocated ? line.getIssuedQty() == 0
                                : expect.lifecycleVersion() == 1 ? line.getIssuedQty() == 0
                                        : line.getIssuedQty().equals(line.getQty())), "STOCK_LINE_CONFLICT");
                lineFacts.add(new Line(line.getId(), line.getLineNo(), line.getOwnerId(), line.getReservationId(),
                        line.getItemId(), line.getLocationId(), line.getSourceSkuNo(), line.getSourceStoreNo(),
                        line.getFulfillmentRef(), line.getQty(), line.getIssuedQty(), line.getReleasedQty(),
                        line.getOutboundNo()));
            }
            headFacts.add(new Head(head.getOwnerId(), head.getReservationId(), head.getExternalRef(),
                    head.getLifecycleVersion(), head.getSourceManifestHash(), head.getConfirmationOperationNo(),
                    head.getDispositionRevision(), head.getStatus(), head.getOutboundNo()));
        }
        var ids = snapshot.lines().stream().map(InvReservationLine::getId).toList();
        check(refunds.lockByOriginalLines(ids).isEmpty() && returns.lockByOriginalLines(ids).isEmpty(),
                "ORIGINAL_ALREADY_RETURNED");
        List<Outbound> outs = consumed ? consumedProof(snapshot) : List.of();
        if (allocated) {
            protectBalances(snapshot);
        }
        return new Facts(headFacts, lineFacts, outs, consumed ? "CONSUMED" : "ALLOCATED");
    }

    private void protectBalances(Snapshot snapshot) {
        var totals = new TreeMap<List<String>, Integer>(Comparator.comparing((List<String> k) -> String.join("\u0000", k)));
        for (var line : snapshot.lines()) {
            totals.merge(List.of(line.getOwnerId(), line.getItemId(), line.getLocationId()), line.getQty(),
                    Math::addExact);
        }
        for (var entry : totals.entrySet()) {
            var key = entry.getKey();
            var balance = balances.selectOne(Wrappers.<InvStockBalance>lambdaQuery()
                    .eq(InvStockBalance::getOwnerId, key.get(0)).eq(InvStockBalance::getItemId, key.get(1))
                    .eq(InvStockBalance::getLocationId, key.get(2)).last("FOR UPDATE"));
            check(balance != null && balance.getReserved() != null && balance.getOnHand() != null
                    && balance.getReserved() >= entry.getValue() && balance.getOnHand() >= balance.getReserved(),
                    "RESERVED_BALANCE_UNPROTECTED");
        }
    }

    private List<Outbound> consumedProof(Snapshot snapshot) {
        var expected = new TreeMap<String, List<InvReservationLine>>();
        for (var head : snapshot.heads()) {
            check(head.getOutboundNo() != null, "OUTBOUND_HEAD_MISSING");
            for (var line : snapshot.lines().stream().filter(v -> head.getReservationId().equals(v.getReservationId()))
                    .toList()) {
                String no = head.getLifecycleVersion() == 1 ? head.getOutboundNo() : line.getOutboundNo();
                check(no != null, "OUTBOUND_LINE_MISSING");
                expected.computeIfAbsent(no, ignored -> new ArrayList<>()).add(line);
            }
            check(expected.containsKey(head.getOutboundNo()), "OUTBOUND_HEAD_LINE_CONFLICT");
        }
        var actual = outbound.selectList(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOwnerId, snapshot.heads().getFirst().getOwnerId())
                .eq(InvOutboundOrder::getSourceRef, snapshot.heads().getFirst().getExternalRef())
                .orderByAsc(InvOutboundOrder::getOwnerId, InvOutboundOrder::getOutboundNo).last("FOR UPDATE"));
        check(actual.size() == expected.size() && actual.stream().allMatch(o -> expected.containsKey(o.getOutboundNo())),
                "OUTBOUND_WHOLE_COVERAGE");
        List<Outbound> proofs = new ArrayList<>();
        for (var out : actual) {
            var sourceLines = expected.get(out.getOutboundNo());
            check("POSTED".equals(out.getStatus()) && "SALE".equals(out.getPurpose()) && out.getTotalQty() != null
                    && sourceLines.stream().allMatch(l -> l.getOwnerId().equals(out.getOwnerId())
                            && l.getReservationId().equals(out.getReservationId())
                            && l.getLocationId().equals(out.getLocationId())), "OUTBOUND_SOURCE_CONFLICT");
            var posted = outboundLines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                    .eq(InvOutboundLine::getOutboundNo, out.getOutboundNo()).orderByAsc(InvOutboundLine::getLineNo)
                    .last("FOR UPDATE"));
            var needed = new TreeMap<String, Integer>();
            sourceLines.forEach(l -> needed.merge(l.getItemId(), l.getQty(), Math::addExact));
            var got = new TreeMap<String, Integer>();
            List<OutboundLine> outLines = new ArrayList<>();
            var nos = new HashSet<Integer>();
            for (var line : posted) {
                check(out.getOwnerId().equals(line.getOwnerId()) && line.getQty() != null && line.getQty() > 0
                        && line.getLineNo() != null && line.getLineNo() > 0 && nos.add(line.getLineNo()),
                        "OUTBOUND_LINE_CONFLICT");
                got.merge(line.getItemId(), line.getQty(), Math::addExact);
                outLines.add(new OutboundLine(line.getId(), line.getLineNo(), line.getOwnerId(), line.getItemId(),
                        line.getQty(), line.getUnitCostMinor()));
            }
            check(needed.equals(got) && needed.values().stream().reduce(0, Math::addExact).equals(out.getTotalQty()),
                    "OUTBOUND_QUANTITY_CONFLICT");
            var entries = ledgerRows(out.getOwnerId(), out.getOutboundNo());
            var reversals = ledgerRows(out.getOwnerId(), out.getOutboundNo() + "-R");
            check(reversals.isEmpty() && entries.size() == outLines.size(), "SALE_LEDGER_REVERSED_OR_INCOMPLETE");
            for (int i = 0; i < entries.size(); i++) {
                var entry = entries.get(i);
                var line = outLines.get(i);
                check(entry.lineNo() == line.lineNo() && entry.ownerId().equals(line.ownerId())
                        && entry.itemId().equals(line.itemId()) && entry.locationId().equals(out.getLocationId())
                        && "OUT".equals(entry.docKind()) && "SALE".equals(entry.reasonCode())
                        && entry.quantityDelta() == -line.quantity() && entry.balanceAfter() >= 0
                        && Objects.equals(entry.unitCostMinor(), line.unitCostMinor()), "SALE_LEDGER_CONFLICT");
            }
            proofs.add(new Outbound(out.getOutboundNo(), out.getOwnerId(), out.getLocationId(), out.getSourceRef(),
                    out.getReservationId(), out.getStatus(), out.getPurpose(), out.getTotalQty(), outLines, entries,
                    reversals));
        }
        return List.copyOf(proofs);
    }

    private List<Ledger> ledgerRows(String owner, String document) {
        return ledger.selectList(Wrappers.<InvLedger>lambdaQuery().eq(InvLedger::getOwnerId, owner)
                        .eq(InvLedger::getDocNo, document).orderByAsc(InvLedger::getLineNo).last("FOR UPDATE")).stream()
                .map(r -> new Ledger(r.getId(), r.getLineNo(), r.getOwnerId(), r.getItemId(), r.getLocationId(),
                        r.getDocKind(), r.getDocNo(), r.getReasonCode(), r.getQtyDelta(), r.getBalanceAfter(),
                        r.getUnitCostMinor())).toList();
    }

    private static InvExecutionRetention link(InvExecutionRetentionClaim claim, Head head, Line line,
                                              String disposition, String rowJson) {
        var link = new InvExecutionRetention();
        link.setRetentionNo(claim.getRetentionNo());
        link.setComponentNo(claim.getComponentNo());
        link.setComponentDescriptorHash(claim.getComponentDescriptorHash());
        link.setRequestHash(claim.getRequestHash());
        link.setReferenceHash(claim.getReferenceHash());
        link.setSourceTenantNo(claim.getSourceTenantNo());
        link.setSourceEntityNo(claim.getSourceEntityNo());
        link.setSourceStoreNo(claim.getSourceStoreNo());
        link.setExecutionNo(claim.getExecutionNo());
        link.setUnitNo(claim.getUnitNo());
        link.setGrantNo(claim.getGrantNo());
        link.setAttemptNo(claim.getAttemptNo());
        link.setPreparedGrantRevision(claim.getPreparedGrantRevision());
        link.setReferenceSchema(claim.getReferenceSchema());
        link.setReferenceJson(claim.getReferenceJson());
        link.setParentOriginalJson(claim.getParentOriginalJson());
        link.setParentOriginalHash(claim.getParentOriginalHash());
        link.setParentManifestHash(claim.getParentManifestHash());
        link.setComponentDescriptorJson(claim.getComponentDescriptorJson());
        link.setComponentManifestHash(claim.getComponentManifestHash());
        link.setProofMode(claim.getProofMode());
        link.setSourceConfirmationNo(claim.getSourceConfirmationNo());
        link.setExternalStockConfirmationOperationNo(claim.getExternalStockConfirmationOperationNo());
        link.setMirrorProofJson(claim.getMirrorProofJson());
        link.setMirrorProofHash(claim.getMirrorProofHash());
        link.setAcceptedEvidenceHash(claim.getAcceptedEvidenceHash());
        link.setAcceptedAuthorityJson(claim.getAcceptedAuthorityJson());
        link.setAcceptedAuthorityHash(claim.getAcceptedAuthorityHash());
        link.setResourceCommandNo(claim.getResourceCommandNo());
        link.setResourceCommandHash(claim.getResourceCommandHash());
        link.setPlanHash(claim.getPlanHash());
        link.setOwnerSetHash(claim.getOwnerSetHash());
        link.setOwnerSetCount(claim.getOwnerSetCount());
        link.setState(claim.getState());
        link.setCreatedAt(claim.getCreatedAt());
        link.setCreatedBy(claim.getCreatedBy());
        link.setUpdatedAt(claim.getUpdatedAt());
        link.setUpdatedBy(claim.getUpdatedBy());
        link.setRetentionRevision(0L);
        link.setOwnerId(line.ownerId());
        link.setReservationId(line.reservationId());
        link.setOriginalLineId(line.originalLineId());
        link.setOriginalLineNo(line.lineNo());
        link.setItemId(line.itemId());
        link.setLocationId(line.locationId());
        link.setSourceSkuNo(line.sourceSkuNo());
        link.setFulfillmentRef(line.fulfillmentRef());
        link.setLifecycleVersion(head.lifecycleVersion());
        link.setOriginalQty(line.originalQty());
        link.setNativeConfirmationOperationNo(head.confirmationOperationNo());
        link.setRetainedDispositionRevision(head.dispositionRevision());
        link.setRetainedDisposition(disposition);
        link.setOriginalRowJson(rowJson);
        return link;
    }

    /** 事实摘要：服务自己的规范 JSON 的 SHA-256；只用来判断「宿主看到的与锁内的是不是同一份」 */
    static String digest(Facts facts) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(JSON.writeValueAsString(facts).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void insert(int rows) {
        if (rows != 1) {
            throw InventoryException.of(InventoryError.CONFLICT, "retention");
        }
    }

    private static void check(boolean valid, String reason) {
        if (!valid) {
            throw new Conflict(reason);
        }
    }

    private static final class Conflict extends RuntimeException {
        private Conflict(String reason) {
            super(reason, null, false, false);
        }
    }

    private record Snapshot(List<InvReservation> heads, List<InvReservationLine> lines) {
    }
}
