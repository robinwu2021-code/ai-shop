package ai.neargo.inventory.domain.service.impl;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.config.ConditionalOnInventory;
import ai.neargo.inventory.domain.entity.InvOutboundLine;
import ai.neargo.inventory.domain.entity.InvOutboundOrder;
import ai.neargo.inventory.domain.entity.InvOwner;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundLineMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OutboundOrderMapper;
import ai.neargo.inventory.domain.mapper.InventoryMappers.OwnerMapper;
import ai.neargo.inventory.domain.mapper.InventoryProductionMapper;
import ai.neargo.inventory.domain.service.HostDemandPlanService;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService;
import ai.neargo.inventory.domain.service.HostProductionService;
import ai.neargo.inventory.domain.service.HostReferenceService;
import ai.neargo.inventory.domain.service.OutboundService;
import ai.neargo.inventory.domain.support.ExactFacts;
import ai.neargo.inventory.domain.support.InvEnums;
import ai.neargo.inventory.domain.support.MaterialRules;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;

/**
 * 生产扣料（§2.32）：照搬商城内嵌 {@code InventoryProductionPortImpl}。不带计划凭证 → 门店库位直接过一张
 * 生产 / 报损出库单（来源号由门店号 + 事件号摘要而来，天然幂等）；带计划凭证 → 从精确计划的配方叶子出库，
 * 回执存 {@code inv_production_operation}。不建第二本成本账。
 */
@ConditionalOnInventory
@Service
public class HostProductionServiceImpl implements HostProductionService {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final OwnerMapper owners;
    private final HostReferenceService refs;
    private final HostMaterialCatalogService materials;
    private final OutboundOrderMapper documents;
    private final OutboundLineMapper documentLines;
    private final OutboundService outbound;
    private final HostDemandPlanService plans;
    private final InventoryProductionMapper persistence;

    public HostProductionServiceImpl(OwnerMapper owners, HostReferenceService refs,
                                     HostMaterialCatalogService materials, OutboundOrderMapper documents,
                                     OutboundLineMapper documentLines, OutboundService outbound,
                                     HostDemandPlanService plans, InventoryProductionMapper persistence) {
        this.owners = owners;
        this.refs = refs;
        this.materials = materials;
        this.documents = documents;
        this.documentLines = documentLines;
        this.outbound = outbound;
        this.plans = plans;
        this.persistence = persistence;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Receipt consume(String ownerId, Command input) {
        var command = normalized(input);
        ExactOwner.require(owners, ownerId, command.entityNo());
        if (command.planProof() != null) return exact(ownerId, command, false);
        var locked = owners.selectOne(Wrappers.<InvOwner>lambdaQuery().eq(InvOwner::getOwnerId, ownerId)
                .last("FOR UPDATE"));
        if (locked == null || !InvEnums.MasterStatus.ACTIVE.equals(locked.getStatus())) throw failure(InventoryError.FORBIDDEN);
        var prior = existing(ownerId, command);
        if (prior != null) return receipt(prior, command);
        String location = refs.stockLocationOf(ownerId, command.storeNo());
        if (location == null) throw failure(InventoryError.NOT_FOUND);
        try {
            ExactFacts.integerTotal(command);
        } catch (ArithmeticException unsupported) {
            // 内嵌回「功能不可用」：现有单据只记整数；服务侧没有那个码，按「本业主没开这个能力」回
            throw failure(InventoryError.CAPABILITY_DISABLED);
        }
        var facts = materials.materials(ownerId, command.entityNo(),
                command.lines().stream().map(Line::itemRef).toList());
        for (Line line : command.lines()) {
            var fact = facts.stream().filter(f -> f.itemId().equals(line.itemRef())).findFirst()
                    .orElseThrow(() -> failure(InventoryError.NOT_FOUND));
            if (!fact.baseUom().equals(line.unit()) || !fact.definitionHash().equals(line.definitionHash())) {
                throw failure(InventoryError.CONFLICT);
            }
        }
        boolean waste = "MATERIAL_WASTE".equals(command.purpose());
        var draft = new OutboundService.Draft(ownerId, location, waste ? "SCRAP" : "PRODUCTION", source(command),
                null, waste ? "OTHER" : null, LocalDateTime.ofInstant(command.occurredAt(), ZoneOffset.UTC),
                fingerprint(command), null, null,
                command.lines().stream()
                        .map(l -> new OutboundService.Line(l.itemRef(), l.quantity().intValueExact(), l.unit()))
                        .toList());
        String documentNo = outbound.postDirectly(draft, "FOOD_PRODUCTION");
        var posted = existing(ownerId, command);
        if (posted == null || !documentNo.equals(posted.getOutboundNo())) throw failure(InventoryError.CONFLICT);
        return receipt(posted, command);
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager", readOnly = true)
    public Receipt query(String ownerId, Command input) {
        var command = normalized(input);
        ExactOwner.require(owners, ownerId, command.entityNo());
        if (command.planProof() != null) return exact(ownerId, command, true);
        var existing = existing(ownerId, command);
        return existing == null
                ? new Receipt(command.eventNo(), fingerprint(command), "ABSENT", null, List.of(), null, null,
                List.of())
                : receipt(existing, command);
    }

    private Receipt exact(String owner, Command command, boolean queryOnly) {
        var proof = command.planProof();
        if (proof.scope() == null || !command.entityNo().equals(proof.scope().entityNo())
                || proof.planHash() == null || !proof.planHash().matches("[0-9a-f]{64}")
                || proof.sourceComponentRef() == null
                || proof.leaves() == null || proof.leaves().isEmpty()) throw failure(InventoryError.BAD_REQUEST);
        if (persistence.activeOwners(queryOnly, owner).size() != 1) throw failure(InventoryError.FORBIDDEN);
        var prior = persistence.operations(owner, command.storeNo(), command.eventNo());
        if (!prior.isEmpty()) {
            var row = prior.getFirst();
            if (!fingerprint(command).equals(row.requestHash())) throw failure(InventoryError.CONFLICT);
            return JSON.readValue(row.receiptSnapshot(), Receipt.class);
        }
        if (queryOnly) {
            return new Receipt(command.eventNo(), fingerprint(command), "ABSENT", null, List.of(), null, null,
                    List.of());
        }
        var plan = plans.query(owner, proof.scope());
        if (!proof.planHash().equals(plan.planHash())) throw failure(InventoryError.CONFLICT);
        var targets = new ArrayList<HostDemandPlanService.Target>();
        var aggregate = new TreeMap<String, BigDecimal>();
        var seen = new HashSet<String>();
        for (var selected : proof.leaves()) {
            if (!seen.add(selected.leafRef())) throw failure(InventoryError.BAD_REQUEST);
            var matches = plan.lines().stream().filter(l -> selected.leafRef().equals(l.leafRef())).toList();
            if (matches.size() != 1) throw failure(InventoryError.CONFLICT);
            var leaf = matches.getFirst();
            if (!"RECIPE_MATERIAL".equals(leaf.kind()) || !proof.sourceComponentRef().equals(leaf.sourceComponentRef())) {
                throw failure(InventoryError.CONFLICT);
            }
            try {
                ExactFacts.quantity(selected.quantity(), false);
            } catch (IllegalArgumentException invalid) {
                throw failure(InventoryError.BAD_REQUEST);
            }
            var original = command.lines().stream().filter(l -> l.itemRef().equals(leaf.itemRef())).findFirst()
                    .orElseThrow(() -> failure(InventoryError.CONFLICT));
            if (!original.unit().equals(leaf.unit()) || !original.definitionHash().equals(leaf.definitionHash())) {
                throw failure(InventoryError.CONFLICT);
            }
            aggregate.merge(leaf.itemRef(), selected.quantity(), BigDecimal::add);
            targets.add(new HostDemandPlanService.Target(leaf.leafRef(), selected.quantity()));
        }
        if (aggregate.size() != command.lines().size() || command.lines().stream().anyMatch(l ->
                aggregate.get(l.itemRef()) == null || aggregate.get(l.itemRef()).compareTo(l.quantity()) != 0)) {
            throw failure(InventoryError.CONFLICT);
        }
        String eventDigest = ExactFacts.hash(List.of(command.storeNo(), command.eventNo())).substring(0, 62);
        String operation = "FP" + eventDigest;
        if (List.of("REMAKE", "MATERIAL_SUPPLEMENT", "MATERIAL_WASTE").contains(command.purpose())) {
            plans.supplement(owner, proof.scope(), "FS" + eventDigest, proof.planHash(), targets);
        }
        var posted = plans.issue(owner, proof.scope(), operation, proof.planHash(), "PRODUCTION", targets);
        var actual = new ArrayList<IssuedLine>();
        Long total = 0L;
        String currency = null;
        String document = null;
        var deltas = JSON.readValue(persistence.demandDelta(owner, operation).deltaSnapshot(),
                HostDemandPlanService.Delta[].class);
        for (var delta : deltas) {
            proof.leaves().stream().filter(l -> l.leafRef().equals(delta.leafRef())).findFirst()
                    .orElseThrow(() -> failure(InventoryError.CONFLICT));
            var leaf = posted.lines().stream().filter(l -> delta.leafRef().equals(l.leafRef())).findFirst()
                    .orElseThrow();
            var history = persistence.ledger(owner, Long.valueOf(delta.ledgerRef()));
            if (history.qtyDelta().negate().compareTo(delta.qty()) != 0) throw failure(InventoryError.CONFLICT);
            Long cost = null;
            String cc = history.costCurrency();
            if (history.unitCostMinor() != null && cc != null) {
                try {
                    cost = delta.qty().multiply(BigDecimal.valueOf(history.unitCostMinor())).longValueExact();
                } catch (ArithmeticException unknown) {
                    cost = null;
                }
            }
            if (cost == null || currency != null && !currency.equals(cc)) total = null;
            if (total != null) total = Math.addExact(total, cost);
            if (currency == null) currency = cc;
            document = history.docNo();
            actual.add(new IssuedLine(leaf.leafRef(), leaf.itemRef(), delta.qty(), leaf.unit(), document,
                    delta.ledgerRef(), cost, cost == null ? null : cc, history.batchNo(),
                    cost == null ? "UNKNOWN" : "KNOWN"));
        }
        for (var selected : proof.leaves()) {
            if (actual.stream().filter(l -> l.leafRef().equals(selected.leafRef())).map(IssuedLine::quantity)
                    .reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(selected.quantity()) != 0) {
                throw failure(InventoryError.CONFLICT);
            }
        }
        if (total == null) currency = null;
        var receipt = new Receipt(command.eventNo(), fingerprint(command), "CONFIRMED", document, command.lines(),
                total, currency, actual);
        persistence.insertOperation(owner, command.storeNo(), command.eventNo(), fingerprint(command),
                posted.planNo(), operation, JSON.writeValueAsString(receipt));
        return receipt;
    }

    @Override
    @Transactional(transactionManager = "invTransactionManager")
    public Receipt reverse(String owner, Reverse reversal) {
        if (reversal == null || reversal.original() == null
                || !MaterialRules.validKey(reversal.reverseEventNo(), 32)
                || reversal.reason() == null || reversal.reason().isBlank() || reversal.reason().length() > 255) {
            throw failure(InventoryError.BAD_REQUEST);
        }
        // 处置（TDD §2.35）：空 / RESALE = 原料回库存；LOSS = 改记报损，必须说出原因码与操作人
        boolean loss = "LOSS".equals(reversal.disposition());
        if (reversal.disposition() != null && !loss && !"RESALE".equals(reversal.disposition())
                || loss && (!MaterialRules.validKey(reversal.reasonCode(), 32)
                        || !MaterialRules.validKey(reversal.actorNo(), 64))) {
            throw failure(InventoryError.BAD_REQUEST);
        }
        var command = normalized(reversal.original());
        ExactOwner.require(owners, owner, command.entityNo());
        if (command.planProof() == null) throw failure(InventoryError.CONFLICT);
        persistence.lockOwner(owner);
        var rows = persistence.originalOperations(owner, command.storeNo(), command.eventNo());
        if (rows.size() != 1) throw failure(InventoryError.NOT_FOUND);
        var original = rows.getFirst();
        if (!fingerprint(command).equals(original.requestHash())) throw failure(InventoryError.CONFLICT);
        String reverseHash = ExactFacts.hash(reversal);
        if (original.reverseEventNo() != null) {
            if (!reversal.reverseEventNo().equals(original.reverseEventNo())
                    || !reverseHash.equals(original.reverseHash())) throw failure(InventoryError.CONFLICT);
            return JSON.readValue(original.receiptSnapshot(), Receipt.class);
        }
        String operation = "FR" + ExactFacts.hash(List.of(command.storeNo(), reversal.reverseEventNo()))
                .substring(0, 62);
        var reversed = plans.reverse(owner, command.planProof().scope(), operation, original.operationRef(),
                command.planProof().planHash(),
                loss ? new HostDemandPlanService.Loss(reversal.reasonCode(), reversal.actorNo()) : null);
        var previous = JSON.readValue(original.receiptSnapshot(), Receipt.class);
        var receipt = new Receipt(command.eventNo(), fingerprint(command), "REVERSED",
                reversed.lines().stream()
                        .filter(l -> command.planProof().leaves().stream().anyMatch(s -> s.leafRef().equals(l.leafRef())))
                        .findFirst().orElseThrow().documentNo(),
                previous.lines(), previous.costMinor(), previous.currency(), previous.issuedLines());
        persistence.confirmReverse(reversal.reverseEventNo(), reverseHash, JSON.writeValueAsString(receipt),
                original.id());
        return receipt;
    }

    private InvOutboundOrder existing(String owner, Command command) {
        return documents.selectOne(Wrappers.<InvOutboundOrder>lambdaQuery()
                .eq(InvOutboundOrder::getOwnerId, owner).eq(InvOutboundOrder::getSourceRef, source(command)));
    }

    private Receipt receipt(InvOutboundOrder original, Command command) {
        if (!fingerprint(command).equals(original.getRemark())) throw failure(InventoryError.CONFLICT);
        var lines = documentLines.selectList(Wrappers.<InvOutboundLine>lambdaQuery()
                .eq(InvOutboundLine::getOwnerId, original.getOwnerId())
                .eq(InvOutboundLine::getOutboundNo, original.getOutboundNo())
                .orderByAsc(InvOutboundLine::getItemId));
        if (lines.size() != command.lines().size()) throw failure(InventoryError.CONFLICT);
        for (int i = 0; i < lines.size(); i++) {
            var row = lines.get(i);
            var wanted = command.lines().get(i);
            if (!row.getItemId().equals(wanted.itemRef()) || !row.getUom().equals(wanted.unit())
                    || wanted.quantity().compareTo(BigDecimal.valueOf(row.getQty())) != 0) {
                throw failure(InventoryError.CONFLICT);
            }
        }
        String state = "POSTED".equals(original.getStatus()) ? "CONFIRMED"
                : "VOIDED".equals(original.getStatus()) ? "REVERSED" : "UNKNOWN";
        // 历史成本没有币种权威：不贴输入或编出来的币种
        return new Receipt(command.eventNo(), fingerprint(command), state, original.getOutboundNo(), command.lines(),
                null, null, List.of());
    }

    private static Command normalized(Command c) {
        try {
            return ExactFacts.normalize(c);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            throw failure(InventoryError.BAD_REQUEST);
        }
    }

    private static String fingerprint(Command c) {
        return ExactFacts.productionHash(c);
    }

    private static String source(Command c) {
        return "FP" + ExactFacts.hash(List.of(c.storeNo(), c.eventNo())).substring(0, 62);
    }

    private static InventoryException failure(InventoryError error) {
        return InventoryException.of(error);
    }
}
