package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.mapper.InventoryDemandPlanMapper;
import ai.neargo.inventory.domain.mapper.InventoryDemandPlanMapper.Head;
import ai.neargo.inventory.domain.mapper.InventoryDemandPlanMapper.Operation;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.service.HostDemandPlanService;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.service.StockPostingService;
import ai.neargo.inventory.domain.support.ExactFacts;
import ai.neargo.inventory.domain.support.InvEnums;
import ai.neargo.inventory.domain.support.InvKeys;
import ai.neargo.inventory.domain.support.MaterialRules;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 精确需求计划（§2.32）：照搬商城内嵌 {@code InventoryDemandPlanPortImpl} 的状态机、余额动作与幂等记录，
 * 只把「商家号 → 业主 / SKU → 物料 / 门店 → 库位」换成凭证业主与 {@link HostReferenceService}。
 */
@ConditionalOnInventory
@Service
@Transactional(transactionManager = "invTransactionManager")
public class HostDemandPlanServiceImpl implements HostDemandPlanService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final InventoryDemandPlanMapper mapper;
    private final OwnerMapper owners;
    private final HostReferenceService refs;
    private final HostMaterialCatalogService materials;
    private final StockPostingService posting;

    public HostDemandPlanServiceImpl(InventoryDemandPlanMapper mapper, OwnerMapper owners,
                                     HostReferenceService refs, HostMaterialCatalogService materials,
                                     StockPostingService posting) {
        this.mapper = mapper;
        this.owners = owners;
        this.refs = refs;
        this.materials = materials;
        this.posting = posting;
    }

    /** 只撤未受理的占用；原预留还没到时留墓碑，迟到的预留不再占货 */
    @Override
    public WithdrawalReceipt withdraw(String ownerId, Plan plan, String op, int lifecycle) {
        valid(plan);
        key(op);
        if (!Set.of(2, 3).contains(lifecycle)) throw bad();
        String owner = lock(ownerId, plan.scope());
        String request = ExactFacts.hash(List.of("DEMAND_WITHDRAWAL_V1", plan.scope(), plan.planNo(),
                plan.planHash(), lifecycle, op));
        var previous = operation(owner, op);
        if (previous != null) {
            if (!"WITHDRAWAL".equals(previous.kind()) || !request.equals(previous.requestHash())) throw conflict();
            return JSON.readValue(previous.receiptSnapshot(), WithdrawalReceipt.class);
        }
        expire(owner, plan.scope());
        var head = head(owner, plan.scope());
        WithdrawalStatus status;
        if (head == null) {
            if (!mapper.legacyReservations(owner, plan.scope().externalRef()).isEmpty()) throw conflict();
            mapper.insertPlan(owner, plan.scope().externalRef(), plan.planNo(), plan.planHash(),
                    JSON.writeValueAsString(plan), lifecycle, LocalDateTime.now());
            if (mapper.markWithdrawn(owner, plan.planNo()) != 1) throw conflict();
            status = WithdrawalStatus.WITHDRAWN_ABSENT;
        } else {
            if (!head.planNo().equals(plan.planNo()) || !head.planHash().equals(plan.planHash())
                    || head.lifecycleVersion() != lifecycle) throw conflict();
            if ("WITHDRAWN".equals(head.status())) {
                status = WithdrawalStatus.ALREADY_WITHDRAWN;
            } else if ("EXPIRED".equals(head.status())) {
                if (mapper.markWithdrawn(owner, plan.planNo()) != 1) throw conflict();
                status = WithdrawalStatus.ALREADY_EXPIRED;
            } else {
                if (!Set.of("HELD", "RELEASED").contains(head.status())) throw conflict();
                var leaves = mapper.leaves(owner, plan.planNo());
                if (leaves.stream().anyMatch(leaf -> leaf.issuedQty().signum() != 0)) throw conflict();
                if ("HELD".equals(head.status())) {
                    releaseTo(ownerId, plan.scope(), ExactFacts.hash(List.of("DEMAND_WITHDRAWAL_RELEASE_V1", op)),
                            plan.planHash(),
                            leaves.stream().map(leaf -> new Target(leaf.leafRef(), leaf.qty())).toList());
                }
                if (mapper.markWithdrawn(owner, plan.planNo()) != 1) throw conflict();
                status = WithdrawalStatus.WITHDRAWN_RESERVED;
            }
        }
        var receipt = new WithdrawalReceipt(plan.scope(), plan.planNo(), plan.planHash(), op, status,
                "INV_WITHDRAWAL:" + request);
        mapper.insertOperation(owner, plan.planNo(), op, request, "WITHDRAWAL", JSON.writeValueAsString(receipt),
                "[]");
        return receipt;
    }

    @Override
    public Receipt reserve(String ownerId, Plan p, long ttl, int lifecycle) {
        valid(p);
        if (ttl < 1 || ttl > 86400 || !Set.of(2, 3).contains(lifecycle)) throw bad();
        String owner = lock(ownerId, p.scope());
        var prior = head(owner, p.scope());
        if (prior != null) {
            if (!p.planHash().equals(prior.planHash()) || lifecycle != prior.lifecycleVersion()) throw conflict();
            return receipt(owner, p.scope());
        }
        if (!mapper.legacyReservations(owner, p.scope().externalRef()).isEmpty()) throw conflict();
        mapper.insertPlan(owner, p.scope().externalRef(), p.planNo(), p.planHash(), JSON.writeValueAsString(p),
                lifecycle, LocalDateTime.now().plusSeconds(ttl));
        String entity = p.scope().entityNo();
        for (var branch : p.branches()) {
            for (var leaf : branch.leaves()) {
                String sourceKind = ExactFacts.sourceKind(branch, leaf);
                // 成品叶子给的是宿主 SKU 号；配方叶子给的是本服务的物料号
                String item = "FINISHED_SKU".equals(sourceKind) ? refs.itemIdOf(owner, leaf.itemRef()) : leaf.itemRef();
                // 门店随每个履约分支走，不从任意仓推断；没有库位的门店不建
                String location = refs.stockLocationOf(owner, branch.storeNo());
                if (item == null || location == null) throw missing();
                var definitions = materials.materials(owner, entity, List.of(item));
                if (definitions.size() != 1
                        || !leaf.unit().equals(definitions.getFirst().baseUom())
                        || !leaf.definitionHash().equals(definitions.getFirst().definitionHash())) throw conflict();
                if ("FINISHED_SKU".equals(sourceKind)
                        && (!branch.unit().equals(definitions.getFirst().baseUom())
                        || branch.quantity().compareTo(leaf.quantity()) != 0
                        || branch.quantity().stripTrailingZeros().scale() > 0
                        && !Integer.valueOf(1).equals(definitions.getFirst().weighed()))) throw conflict();
                if (mapper.reserveBalance(leaf.quantity(), owner, item, location, leaf.quantity()) != 1) {
                    throw InventoryException.of(InventoryError.STOCK_SHORT, item);
                }
                mapper.insertLeaf(owner, p.planNo(), leaf.leafRef(), branch.sourceComponentRef(),
                        branch.fulfillmentRef(), sourceKind, item, location, leaf.quantity(), leaf.unit(),
                        leaf.definitionHash());
            }
        }
        return receipt(owner, p.scope());
    }

    @Override
    public Receipt query(String ownerId, Scope scope) {
        String owner = lock(ownerId, scope);
        expire(owner, scope);
        return receipt(owner, scope);
    }

    @Override
    public Receipt acceptUnpaid(String ownerId, Scope scope) {
        String owner = lock(ownerId, scope);
        expire(owner, scope);
        var h = required(owner, scope);
        if (h.lifecycleVersion() != 3 || !Set.of("HELD", "ACCEPTED_UNPAID").contains(h.status())) throw conflict();
        mapper.acceptUnpaid(owner, h.planNo());
        return receipt(owner, scope);
    }

    @Override
    public Receipt allocatePaid(String ownerId, Scope scope) {
        String owner = lock(ownerId, scope);
        expire(owner, scope);
        var h = required(owner, scope);
        if (!Set.of("HELD", "ACCEPTED_UNPAID", "ALLOCATED").contains(h.status())) throw conflict();
        mapper.allocatePaid(owner, h.planNo());
        return receipt(owner, scope);
    }

    @Override
    public Receipt issue(String ownerId, Scope scope, String op, String hash, String phase, List<Target> quantities) {
        return change(ownerId, scope, op, hash, phase, quantities, false, true);
    }

    @Override
    public Receipt issueTo(String ownerId, Scope scope, String op, String hash, String phase, List<Target> targets) {
        return change(ownerId, scope, op, hash, phase, targets, false, false);
    }

    @Override
    public Receipt releaseTo(String ownerId, Scope scope, String op, String hash, List<Target> targets) {
        return change(ownerId, scope, op, hash, "RELEASE", targets, true, false);
    }

    private Receipt change(String ownerId, Scope scope, String op, String hash, String phase, List<Target> targets,
                           boolean release, boolean increments) {
        key(op);
        if (hash == null || targets == null || targets.isEmpty() || targets.size() > 5000
                || !Set.of("PRODUCTION", "HANDOVER", "RELEASE").contains(phase)) throw bad();
        String owner = lock(ownerId, scope);
        expire(owner, scope);
        var h = required(owner, scope);
        String no = h.planNo();
        if (!hash.equals(h.planHash())) throw conflict();
        var canonical = targets.stream().sorted(Comparator.comparing(Target::leafRef))
                .map(t -> new Target(t.leafRef(), quantity(t.cumulativeQty(), true))).toList();
        if (canonical.stream().map(Target::leafRef).distinct().count() != canonical.size()) throw bad();
        String request = ExactFacts.hash(List.of(scope, op, hash, phase, increments, canonical));
        var prior = operation(owner, op);
        if (prior != null) return replay(prior, request);
        if (!release && !Set.of("ACCEPTED_UNPAID", "ALLOCATED").contains(h.status())) throw conflict();
        var deltas = new ArrayList<Delta>();
        String doc = InvKeys.next("IOUT");
        int n = 0;
        for (var target : canonical) {
            var row = leaf(owner, no, target.leafRef());
            if (!release && !("PRODUCTION".equals(phase) ? "RECIPE_MATERIAL" : "FINISHED_SKU")
                    .equals(row.branchKind())) throw conflict();
            var priorQty = release ? row.releasedQty() : row.issuedQty();
            var cumulative = increments ? priorQty.add(target.cumulativeQty()) : target.cumulativeQty();
            var delta = cumulative.subtract(priorQty);
            if (delta.signum() < 0
                    || cumulative.add(release ? row.issuedQty() : row.releasedQty()).compareTo(row.qty()) > 0) {
                throw conflict();
            }
            if (delta.signum() == 0) continue;
            String item = row.itemId();
            String location = row.locationId();
            if (mapper.unreserveBalance(delta, owner, item, location, delta) != 1) throw conflict();
            Long cost = 0L;
            String currency = null;
            String ledger = null;
            if (!release) {
                var valuation = mapper.valuation(owner, item);
                var parts = new ArrayList<BatchPosting>();
                if (valuation.trackBatch() == 1) {
                    var remaining = delta;
                    for (var lot : mapper.availableLots(owner, item, location)) {
                        if (remaining.signum() == 0) break;
                        var taking = remaining.min(lot.qty());
                        parts.add(new BatchPosting(taking, lot.unitCostMinor(), lot.currency(), lot.batchNo(),
                                lot.lotRef()));
                        remaining = remaining.subtract(taking);
                    }
                    if (remaining.signum() != 0) throw InventoryException.of(InventoryError.STOCK_SHORT, item);
                } else {
                    parts.add(new BatchPosting(delta, valuation.defaultCostMinor(), valuation.costCurrency(), null,
                            null));
                }
                for (var part : parts) {
                    Long partCost = null;
                    if (part.cost() != null && part.currency() != null) {
                        try {
                            partCost = part.qty().multiply(BigDecimal.valueOf(part.cost())).longValueExact();
                        } catch (ArithmeticException unknown) {
                            partCost = null;
                        }
                    }
                    if (partCost == null || currency != null && !currency.equals(part.currency())) cost = null;
                    if (cost != null) cost = Math.addExact(cost, partCost);
                    if (currency == null) currency = part.currency();
                    ledger = posting.postExact(new StockPostingService.ExactPostingDoc(owner, "OUT", doc, phase,
                            LocalDateTime.now(), "SYSTEM", List.of(new StockPostingService.ExactLine(++n, item,
                            location, part.qty(), part.cost(), part.currency(), part.batchNo(), part.lotRef(),
                            null)))).getFirst().toString();
                    mapper.insertOutboundLine(owner, doc, n, item, part.qty(), row.unit(), part.cost(),
                            part.batchNo());
                    deltas.add(new Delta(target.leafRef(), part.qty(), item, location, part.cost(), part.currency(),
                            part.batchNo(), part.lotRef(), ledger));
                }
                if (cost == null) currency = null;
            }
            Long aggregateCost = release ? row.costMinor()
                    : row.issuedQty().signum() == 0 ? cost
                    : row.costMinor() == null || cost == null ? null : Math.addExact(row.costMinor(), cost);
            mapper.updateProgress(release, cumulative, release ? null : doc, ledger, aggregateCost, currency, owner,
                    no, target.leafRef());
        }
        if (deltas.stream().map(Delta::location).distinct().count() > 1) throw conflict();
        if (!release && !deltas.isEmpty()) {
            mapper.insertOutbound(doc, owner, deltas.getFirst().location(), phase, op,
                    deltas.stream().map(Delta::qty).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        if (release) mapper.releaseCompletedHold(owner, no);
        var result = receipt(owner, scope);
        mapper.insertOperation(owner, no, op, request, phase, JSON.writeValueAsString(result),
                JSON.writeValueAsString(deltas));
        return result;
    }

    private record BatchPosting(BigDecimal qty, Long cost, String currency, String batchNo, String lotRef) {
    }

    @Override
    public Receipt supplement(String ownerId, Scope scope, String op, String hash, List<Target> quantities) {
        key(op);
        String owner = lock(ownerId, scope);
        var h = required(owner, scope);
        if (!h.planHash().equals(hash) || !Set.of("ACCEPTED_UNPAID", "ALLOCATED").contains(h.status())
                || quantities == null || quantities.isEmpty() || quantities.size() > 5000) throw conflict();
        var normalized = quantities.stream().sorted(Comparator.comparing(Target::leafRef))
                .map(t -> new Target(t.leafRef(), quantity(t.cumulativeQty(), false))).toList();
        if (normalized.stream().map(Target::leafRef).distinct().count() != normalized.size()) throw bad();
        String request = ExactFacts.hash(List.of(scope, op, hash, "SUPPLEMENT", normalized));
        var prior = operation(owner, op);
        if (prior != null) return replay(prior, request);
        for (var target : normalized) {
            var l = leaf(owner, h.planNo(), target.leafRef());
            if (!"RECIPE_MATERIAL".equals(l.branchKind())) throw conflict();
            if (mapper.reserveSupplement(target.cumulativeQty(), owner, l.itemId(), l.locationId(),
                    target.cumulativeQty()) != 1) {
                throw InventoryException.of(InventoryError.STOCK_SHORT, l.itemId());
            }
            mapper.supplementLeaf(target.cumulativeQty(), l.id());
        }
        var receipt = receipt(owner, scope);
        mapper.insertSupplement(owner, h.planNo(), op, request, JSON.writeValueAsString(receipt),
                JSON.writeValueAsString(normalized));
        return receipt;
    }

    @Override
    public Receipt reverse(String ownerId, Scope scope, String op, String original, String hash, Loss loss) {
        key(op);
        key(original);
        String owner = lock(ownerId, scope);
        var h = required(owner, scope);
        if (!h.planHash().equals(hash)) throw conflict();
        String request = ExactFacts.hash(loss == null ? List.of(scope, op, original, hash)
                : List.of(scope, op, original, hash, loss));
        var repeat = operation(owner, op);
        if (repeat != null) return replay(repeat, request);
        var source = operation(owner, original);
        if (source == null || !h.planNo().equals(source.planNo())
                || !Set.of("PRODUCTION", "HANDOVER").contains(source.kind()) || source.reversed() != 0) {
            throw conflict();
        }
        var deltas = JSON.readValue(source.deltaSnapshot(), Delta[].class);
        if (loss != null) {
            return reverseAsLoss(owner, scope, h.planNo(), op, request, original, deltas, loss);
        }
        String doc = InvKeys.next("IREV");
        int n = 0;
        for (var d : deltas) {
            var ledger = posting.postExact(new StockPostingService.ExactPostingDoc(owner, "IN", doc,
                    "PRODUCTION_REVERSE", LocalDateTime.now(), "SYSTEM", List.of(new StockPostingService.ExactLine(
                    ++n, d.item(), d.location(), d.qty(), d.unitCost(), d.currency(), d.batchNo(), d.lotRef(),
                    null)))).getFirst();
            var leaf = leaf(owner, h.planNo(), d.leafRef());
            mapper.insertInboundLine(owner, doc, n, d.item(), d.qty(), leaf.unit(), d.unitCost(), d.batchNo());
            mapper.markLeafDocument(doc, ledger.toString(), leaf.id());
            mapper.restoreReservation(d.qty(), owner, d.item(), d.location());
            if (mapper.reverseLeaf(d.qty(), owner, h.planNo(), d.leafRef(), d.qty()) != 1) throw conflict();
        }
        if (deltas.length > 0) {
            mapper.insertInbound(doc, owner, deltas[0].location(), original,
                    Arrays.stream(deltas).map(Delta::qty).reduce(BigDecimal.ZERO, BigDecimal::add));
        }
        mapper.markReversed(owner, original);
        var r = receipt(owner, scope);
        mapper.insertReversal(owner, h.planNo(), op, request, original, JSON.writeValueAsString(r),
                JSON.writeValueAsString(deltas));
        return r;
    }

    /**
     * 报损冲回：原料已经报废，不回库存、不回计划 —— 账上把这次生产出库改记成报损。
     * 每个分批先按原批次冲回（{@code PRODUCTION_REVERSE} 入），再同批同量报损出（{@code SCRAP}），
     * 在手与可用净变动为零；报表上这部分从生产耗用挪到报损，带原因码与操作人。
     */
    private Receipt reverseAsLoss(String owner, Scope scope, String planNo, String op, String request,
                                  String original, Delta[] deltas, Loss loss) {
        String in = InvKeys.next("IREV");
        String out = InvKeys.next("ILOS");
        String actor = loss.actorNo();
        int n = 0;
        for (var d : deltas) {
            n++;
            posting.postExact(new StockPostingService.ExactPostingDoc(owner, "IN", in, "PRODUCTION_REVERSE",
                    LocalDateTime.now(), actor, List.of(new StockPostingService.ExactLine(n, d.item(), d.location(),
                    d.qty(), d.unitCost(), d.currency(), d.batchNo(), d.lotRef(), null))));
            mapper.insertInboundLine(owner, in, n, d.item(), d.qty(), leaf(owner, planNo, d.leafRef()).unit(),
                    d.unitCost(), d.batchNo());
            posting.postExact(new StockPostingService.ExactPostingDoc(owner, "OUT", out, InvEnums.OutboundPurpose.SCRAP,
                    LocalDateTime.now(), actor, List.of(new StockPostingService.ExactLine(n, d.item(), d.location(),
                    d.qty(), d.unitCost(), d.currency(), d.batchNo(), d.lotRef(), null))));
            mapper.insertOutboundLine(owner, out, n, d.item(), d.qty(), leaf(owner, planNo, d.leafRef()).unit(),
                    d.unitCost(), d.batchNo());
        }
        if (deltas.length > 0) {
            BigDecimal total = Arrays.stream(deltas).map(Delta::qty).reduce(BigDecimal.ZERO, BigDecimal::add);
            mapper.insertInbound(in, owner, deltas[0].location(), original, total);
            mapper.insertLossOutbound(out, owner, deltas[0].location(), original, total, loss.reasonCode(), actor);
        }
        mapper.markReversed(owner, original);
        var r = receipt(owner, scope);
        mapper.insertReversal(owner, planNo, op, request, original, JSON.writeValueAsString(r),
                JSON.writeValueAsString(deltas));
        return r;
    }

    private Receipt replay(Operation row, String hash) {
        if (!hash.equals(row.requestHash()) || row.reversed() != 0) throw conflict();
        return JSON.readValue(row.receiptSnapshot(), Receipt.class);
    }

    private void expire(String owner, Scope scope) {
        var h = head(owner, scope);
        if (h == null || !"HELD".equals(h.status()) || h.expiresAt().isAfter(LocalDateTime.now())) return;
        for (var row : mapper.leaves(owner, h.planNo())) {
            var remaining = row.qty().subtract(row.issuedQty()).subtract(row.releasedQty());
            if (remaining.signum() < 0) throw conflict();
            if (remaining.signum() > 0) {
                if (mapper.expireUnreserve(remaining, owner, row.itemId(), row.locationId(), remaining) != 1) {
                    throw conflict();
                }
                if (mapper.expireLeaf(row.id()) != 1) throw conflict();
            }
        }
        if (mapper.expirePlan(h.id()) != 1) throw conflict();
    }

    private String lock(String ownerId, Scope scope) {
        if (scope == null || !"MAIN".equals(scope.tenantNo()) || !MaterialRules.validKey(scope.externalRef(), 64)) {
            throw bad();
        }
        ExactOwner.require(owners, ownerId, scope.entityNo());
        if (mapper.lockOwner(ownerId).size() != 1) throw missing();
        return ownerId;
    }

    private Head head(String owner, Scope scope) {
        var rows = mapper.heads(owner, scope.externalRef());
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private Head required(String owner, Scope scope) {
        var h = head(owner, scope);
        if (h == null) throw missing();
        return h;
    }

    private Operation operation(String owner, String op) {
        var rows = mapper.operations(owner, op);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private InventoryDemandPlanMapper.Leaf leaf(String owner, String no, String leaf) {
        var rows = mapper.findLeaves(owner, no, leaf);
        if (rows.size() != 1) throw conflict();
        return rows.getFirst();
    }

    private Receipt receipt(String owner, Scope scope) {
        var h = head(owner, scope);
        if (h == null) return new Receipt(scope, null, null, "ABSENT", 0, null, List.of());
        var lines = mapper.orderedLeaves(owner, h.planNo()).stream()
                .map(r -> new Progress(r.leafRef(), r.componentRef(), r.fulfillmentRef(), r.branchKind(),
                        r.itemId(), r.qty(), r.issuedQty(), r.releasedQty(), r.unit(), r.definitionHash(),
                        r.documentNo(), r.ledgerRef(), r.costMinor(), r.currency(),
                        r.costMinor() == null ? "UNKNOWN" : "KNOWN"))
                .toList();
        return new Receipt(scope, h.planNo(), h.planHash(), h.status(), h.lifecycleVersion(),
                h.expiresAt().atZone(ZoneId.systemDefault()).toInstant(), lines);
    }

    private static void valid(Plan plan) {
        try {
            ExactFacts.validate(plan);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw bad();
        }
    }

    private static BigDecimal quantity(BigDecimal value, boolean zero) {
        try {
            return ExactFacts.quantity(value, zero);
        } catch (IllegalArgumentException invalid) {
            throw bad();
        }
    }

    private static void key(String v) {
        if (!MaterialRules.validKey(v, 64)) throw bad();
    }

    private static InventoryException bad() {
        return InventoryException.of(InventoryError.BAD_REQUEST);
    }

    private static InventoryException missing() {
        return InventoryException.of(InventoryError.NOT_FOUND);
    }

    private static InventoryException conflict() {
        return InventoryException.of(InventoryError.CONFLICT);
    }
}
