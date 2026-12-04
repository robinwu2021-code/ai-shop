package ai.neargo.shop.invbridge.port;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.RetentionExpect;
import ai.neargo.inventory.client.InventoryHostApi.RetentionIssued;
import ai.neargo.inventory.client.InventoryHostApi.RetentionRetain;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import ai.neargo.shop.spi.product.ExecutionStockMirrorEvidencePort;
import ai.neargo.shop.spi.product.ExecutionStockMirrorEvidencePort.MirrorOriginalProof;
import ai.neargo.shop.spi.product.ExecutionStockRetentionAggregateContract.ComponentKind;
import ai.neargo.shop.spi.product.ExecutionStockRetentionContract;
import ai.neargo.shop.spi.product.ExecutionStockRetentionIntentPort;
import ai.neargo.shop.spi.product.ExecutionStockRetentionIntentPort.AcceptedComponentAuthority;
import ai.neargo.shop.spi.product.ExecutionStockRetentionIntentPort.AcceptedComponentLookup;
import ai.neargo.shop.spi.product.ExecutionStockRetentionPort.Outcome;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionContract;
import ai.neargo.shop.spi.product.InventoryExecutionStockRetentionPort;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.ExecutionEvidenceContract;
import ai.neargo.shop.spi.trade.ExecutionEvidenceLookup;
import ai.neargo.shop.spi.trade.ExecutionOriginalEvidence;
import ai.neargo.shop.spi.trade.ExecutionOriginalEvidence.ContinuityState;
import ai.neargo.shop.spi.trade.ExecutionOriginalEvidence.EvidenceOutcome;
import ai.neargo.shop.spi.trade.ExecutionOriginalEvidence.UnitState;
import ai.neargo.shop.spi.trade.ServiceExecutionEvidencePort;
import ai.neargo.shop.spi.trade.ServiceExecutionEvidencePort.CurrentActor;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.GrantState;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 远程形态的美业执行留存库存组件（TDD-进销存独立服务与多业态 §2.33 AC-33.1～AC-33.4）：语义同内嵌
 * {@code ReservationExecutionRetentionServiceImpl}，库存一侧（锁原单、核对结构、写留存头与链接、记已出库观察）交给服务
 * {@code /execution-retentions/*}；执行证据、当前操作人、镜像、清单哈希与证明 / 回执哈希仍在这里按商城的契约类型算。
 *
 * <p>服务给事实与事实摘要，这里核对后带着摘要去写；锁内事实变了服务回 {@code FACTS_CHANGED}（这里回 PENDING，下一轮重来）。
 * 服务不可用一律 PENDING，不当成没有。
 */
@Component
@ConditionalOnInventoryService
public final class RemoteInventoryExecutionStockRetentionPort implements InventoryExecutionStockRetentionPort {

    private static final TypeReference<List<HeadProof>> HEADS = new TypeReference<>() { };
    private static final TypeReference<List<LineProof>> LINES = new TypeReference<>() { };
    private static final TypeReference<List<OutboundProof>> OUTBOUNDS = new TypeReference<>() { };
    private static final TypeReference<List<ExecutionRetentionWire.RetentionLink>> LINKS = new TypeReference<>() { };

    private final ObjectProvider<InventoryClient> client;
    private final ObjectProvider<ServiceExecutionEvidencePort> evidence;
    private final ObjectProvider<ExecutionStockMirrorEvidencePort> mirrors;
    private final ObjectProvider<ExecutionStockRetentionIntentPort> intents;
    private final ObjectMapper json;

    public RemoteInventoryExecutionStockRetentionPort(ObjectProvider<InventoryClient> client,
            ObjectProvider<ServiceExecutionEvidencePort> evidence, ObjectProvider<ExecutionStockMirrorEvidencePort> mirrors,
            ObjectProvider<ExecutionStockRetentionIntentPort> intents, ObjectMapper json) {
        this.client = client;
        this.evidence = evidence;
        this.mirrors = mirrors;
        this.intents = intents;
        this.json = json;
    }

    private record Provenance(String json, String hash, String actorNo) { }

    /** 与内嵌 Facts 同形：owner_set_json 就是它的 JSON */
    private record Facts(List<HeadProof> heads, List<LineProof> lines, List<OutboundProof> outbounds,
            String disposition) { }

    private record Observed(String installation, String conflict, Facts facts, String digest,
            ExecutionRetentionWire.RetentionClaim claim, List<ExecutionRetentionWire.RetentionLink> links) { }

    @Override
    public ComponentReceipt retainComponent(ComponentRetain request) {
        outside();
        var component = request.component();
        component.validate();
        var provider = evidence.getIfAvailable();
        if (provider == null) return receipt(component, Outcome.UNAVAILABLE, "EXECUTION_EVIDENCE_UNAVAILABLE", null);
        MirrorOriginalProof mirror;
        try {
            mirror = mirror(component);
        } catch (MirrorUnavailable failure) {
            return receipt(component, Outcome.PENDING, "MIRROR_AUTHORITY_PROVIDER_UNAVAILABLE", null);
        } catch (OriginalConflict failure) {
            return receipt(component, Outcome.PENDING, failure.getMessage(), null);
        }
        var lookup = new ExecutionEvidenceLookup(component.original().reference());
        var original = provider.queryOriginalEvidence(lookup);
        if (original == null || original.outcome() != EvidenceOutcome.PROVEN) {
            return receipt(component, Outcome.PENDING, "EXECUTION_ORIGINAL_UNPROVEN", null);
        }
        original.validate();
        if (!compatible(component, original)) {
            return receipt(component, Outcome.CONFLICT, "EXECUTION_ORIGINAL_CONFLICT", null);
        }
        // 当前 HUMAN SELF 在源与人员 IO 之后现查，不回放保存过的授权
        CurrentActor actor = provider.authorizeCurrent(lookup);
        actor.validate(component.original().reference());
        var current = DelegatedIdentityContext.current();
        ExecutionEvidenceContract.require(current.actorNo().equals(actor.actorNo())
                && current.tenantNo().equals(actor.scope().tenantNo()));
        return retain(component, original, new Provenance(json.writeValueAsString(actor), actor.authorityHash(),
                actor.actorNo()), mirror);
    }

    @Override
    public ComponentReceipt queryOriginalComponent(ComponentLookup request) {
        outside();
        var component = request.component();
        component.validate();
        try {
            var mirror = mirror(component);
            var observed = observe(component);
            var unavailable = unavailable(component, observed);
            if (unavailable != null) return unavailable;
            if (observed.links() == null) return failure(component, observed.conflict());
            if (observed.claim() == null && observed.links().isEmpty()) {
                return receipt(component, Outcome.UNKNOWN, "COMPONENT_UNKNOWN", null);
            }
            if (observed.conflict() != null) return failure(component, observed.conflict());
            return ownerReceipt(component, prove(component, observed.facts()), observed.claim(), observed.links(),
                    mirror);
        } catch (MirrorUnavailable failure) {
            return receipt(component, Outcome.PENDING, "MIRROR_AUTHORITY_PROVIDER_UNAVAILABLE", null);
        } catch (OriginalConflict failure) {
            return failure(component, failure.getMessage());
        } catch (InventoryException failure) {
            return receipt(component, Outcome.PENDING, "INVENTORY_SERVICE_UNAVAILABLE", null);
        }
    }

    @Override
    public ComponentReceipt releaseAfterNoEffect(ComponentRelease request) {
        outside();
        // 同内嵌：还没有真正的资源封存生产方，不动留存头、链接与数量
        return receipt(request.lookup().component(), Outcome.UNAVAILABLE, "RESOURCE_SEAL_PROVIDER_UNAVAILABLE", null);
    }

    @Override
    public ComponentReceipt acknowledgeIssued(ComponentIssued request) {
        outside();
        var component = request.lookup().component();
        component.validate();
        try {
            var current = queryOriginalComponent(request.lookup());
            if (current.outcome() != Outcome.RETAINED) return current;
            var proof = current.proof();
            if (!"CONSUMED".equals(proof.disposition())) {
                return receipt(component, Outcome.PENDING, "ORIGINAL_NOT_CONSUMED", null);
            }
            String hash = InventoryExecutionStockRetentionContract.issueObservationHash(component, proof.heads(),
                    proof.lines(), proof.outbounds());
            check(hash.equals(request.expectedIssueObservationHash()), "ISSUE_OBSERVATION_CONFLICT");
            String observation = json.writeValueAsString(List.of(component, proof.heads(), proof.lines(),
                    proof.outbounds()));
            var observed = observe(component);
            if (observed.conflict() != null) return failure(component, observed.conflict());
            var recorded = parse(session(component, "SYSTEM").retentionIssued(key("RI", component.componentNo(), hash),
                    new RetentionIssued(expect(component), observed.digest(), observation, hash)));
            if (recorded.conflict() != null) return failure(component, recorded.conflict());
            return queryOriginalComponent(request.lookup());
        } catch (OriginalConflict failure) {
            return failure(component, failure.getMessage());
        } catch (InventoryException failure) {
            return receipt(component, Outcome.PENDING, "INVENTORY_SERVICE_UNAVAILABLE", null);
        }
    }

    @Override
    public ComponentReceipt continueAcceptedRetention(AcceptedRetention request) {
        outside();
        var component = request.lookup().component();
        component.validate();
        var authorityProvider = intents.getIfAvailable();
        var sourceProvider = evidence.getIfAvailable();
        if (authorityProvider == null || sourceProvider == null) {
            return receipt(component, Outcome.UNAVAILABLE, "HOST_ACCEPTED_INTENT_UNAVAILABLE", null);
        }
        var target = new AcceptedComponentLookup(component.original(), request.acceptedIntentNo(),
                request.acceptedIntentHash(), ComponentKind.INVENTORY, component.componentNo(), component.componentHash());
        var authority = authorityProvider.queryAcceptedComponent(target);
        if (authority == null) return receipt(component, Outcome.UNAVAILABLE, "HOST_ACCEPTED_INTENT_UNAVAILABLE", null);
        if (authority.outcome() != Outcome.RETAINED) return receipt(component, authority.outcome(), authority.reason(), null);
        authority.validate(target);
        try {
            var mirror = mirror(component);
            var original = sourceProvider.queryOriginalEvidence(new ExecutionEvidenceLookup(
                    component.original().reference()));
            if (original == null || original.outcome() != EvidenceOutcome.PROVEN || !compatible(component, original)) {
                return receipt(component, Outcome.PENDING, "EXECUTION_ORIGINAL_UNPROVEN", null);
            }
            original.validate();
            return retain(component, original, new Provenance(json.writeValueAsString(authority),
                    authority.authorityHash(), "SYSTEM:RETENTION"), mirror);
        } catch (MirrorUnavailable failure) {
            return receipt(component, Outcome.PENDING, "MIRROR_AUTHORITY_PROVIDER_UNAVAILABLE", null);
        } catch (OriginalConflict failure) {
            return failure(component, failure.getMessage());
        }
    }

    // ── 留存：观察 → 核对 → 带摘要写 ─────────────────────────────────────

    private ComponentReceipt retain(ComponentDescriptor component, ExecutionOriginalEvidence original,
            Provenance actor, MirrorOriginalProof mirror) {
        try {
            var observed = observe(component);
            var unavailable = unavailable(component, observed);
            if (unavailable != null) return unavailable;
            if (observed.conflict() != null) return failure(component, observed.conflict());
            var facts = prove(component, observed.facts());
            if (observed.claim() != null) {
                return ownerReceipt(component, facts, observed.claim(), observed.links(), mirror);
            }
            var claim = new ExecutionRetentionWire.RetentionClaim();
            fillClaim(claim, component, original, actor, facts, mirror);
            Map<Long, String> rows = new LinkedHashMap<>();
            for (var line : facts.lines()) {
                var head = facts.heads().stream().filter(h -> h.reservationId().equals(line.reservationId()))
                        .findFirst().orElseThrow();
                rows.put(line.originalLineId(), json.writeValueAsString(List.of(head, line)));
            }
            var written = parse(session(component, actor.actorNo()).retentionRetain(
                    key("RT", component.componentNo(), observed.digest()),
                    new RetentionRetain(expect(component), observed.digest(), json.valueToTree(claim), rows)));
            if ("FACTS_CHANGED".equals(written.conflict())) {
                return receipt(component, Outcome.PENDING, "FACTS_CHANGED", null);
            }
            if (written.conflict() != null) return failure(component, written.conflict());
            return ownerReceipt(component, prove(component, written.facts()), written.claim(), written.links(), mirror);
        } catch (InventoryException failure) {
            if (failure.error() != InventoryError.CONFLICT) {
                return receipt(component, Outcome.PENDING, "INVENTORY_SERVICE_UNAVAILABLE", null);
            }
            // 并发插入输了：服务已整体回滚，按原组件现查胜者
            var winner = queryOriginalComponent(new ComponentLookup(component));
            return winner.outcome() == Outcome.UNKNOWN
                    ? receipt(component, Outcome.CONFLICT, "PERMANENT_EXECUTION_ASSOCIATION", null) : winner;
        } catch (OriginalConflict failure) {
            return failure(component, failure.getMessage());
        }
    }

    private Observed observe(ComponentDescriptor component) {
        return parse(session(component, "SYSTEM").retentionObserve(expect(component)));
    }

    private Observed parse(JsonNode node) {
        JsonNode facts = node.path("facts");
        JsonNode links = node.path("links");
        JsonNode claim = node.path("claim");
        return new Observed(text(node.path("installation")), text(node.path("conflict")),
                facts.isObject() ? new Facts(json.convertValue(facts.path("heads"), HEADS),
                        json.convertValue(facts.path("lines"), LINES),
                        json.convertValue(facts.path("outbounds"), OUTBOUNDS), facts.path("disposition").asString())
                        : null,
                text(node.path("factsDigest")),
                claim.isObject() ? json.convertValue(claim, ExecutionRetentionWire.RetentionClaim.class) : null,
                links.isArray() ? json.convertValue(links, LINKS) : null);
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() || node.isMissingNode() ? null : node.asString();
    }

    private ComponentReceipt unavailable(ComponentDescriptor component, Observed observed) {
        return "INSTALLED".equals(observed.installation()) ? null
                : receipt(component, Outcome.UNAVAILABLE, "INVENTORY_RETENTION_SCHEMA_UNAVAILABLE", null);
    }

    /** 服务核过结构；这里补按头的清单哈希与整单清单 = 组件期望（商城的契约函数） */
    private Facts prove(ComponentDescriptor component, Facts facts) {
        var actual = new ArrayList<StockPort.SkuQty>();
        for (var head : facts.heads()) {
            var own = new ArrayList<StockPort.SkuQty>();
            for (var line : facts.lines()) {
                if (head.reservationId().equals(line.reservationId())) {
                    own.add(new StockPort.SkuQty(line.sourceSkuNo(), line.originalQty(), line.sourceStoreNo(),
                            line.fulfillmentRef(), head.lifecycleVersion()));
                }
            }
            check(StockDispositionContract.manifestHash(StockDispositionContract.needs(own))
                    .equals(head.sourceManifestHash()), "PER_HEAD_MANIFEST_CONFLICT");
            actual.addAll(own);
        }
        check(StockDispositionContract.needs(actual).equals(component.expectedNeeds()), "FULL_MANIFEST_CONFLICT");
        return facts;
    }

    private ComponentReceipt ownerReceipt(ComponentDescriptor component, Facts facts, ExecutionRetentionWire.RetentionClaim claim,
            List<ExecutionRetentionWire.RetentionLink> retained, MirrorOriginalProof mirror) {
        check(claim != null && retained != null && retained.size() == facts.lines().size(),
                "PERMANENT_COMPONENT_COVERAGE");
        String ownerSet = InventoryExecutionStockRetentionContract.ownerSetHash(facts.heads(), facts.lines(),
                facts.outbounds());
        check("RETAINED".equals(claim.getState()) && claim.getClaimRevision() != null && claim.getClaimRevision() >= 0
                && commonMatches(claim, component, mirror) && ownerSet.equals(claim.getOwnerSetHash())
                && Objects.equals(claim.getOwnerSetCount(), facts.lines().size())
                && json.writeValueAsString(facts).equals(claim.getOwnerSetJson()), "PERMANENT_COMPONENT_CONFLICT");
        var acceptedJson = json.readTree(claim.getAcceptedAuthorityJson());
        if ("EXECUTION_STOCK_ACCEPTED_COMPONENT_AUTHORITY_V2".equals(acceptedJson.path("schema").asString())) {
            var authority = json.readValue(claim.getAcceptedAuthorityJson(), AcceptedComponentAuthority.class);
            authority.validate(new AcceptedComponentLookup(component.original(), authority.target().acceptedIntentNo(),
                    authority.target().acceptedIntentHash(), ComponentKind.INVENTORY, component.componentNo(),
                    component.componentHash()));
            check(authority.authorityHash().equals(claim.getAcceptedAuthorityHash()), "ACCEPTED_AUTHORITY_CONFLICT");
        } else {
            var authority = json.readValue(claim.getAcceptedAuthorityJson(), CurrentActor.class);
            authority.validate(component.original().reference());
            check(authority.authorityHash().equals(claim.getAcceptedAuthorityHash()), "ACCEPTED_AUTHORITY_CONFLICT");
        }
        if (claim.getIssueObservationHash() != null || claim.getIssueObservationJson() != null) {
            check("CONSUMED".equals(facts.disposition()) && claim.getIssueObservationHash() != null
                    && claim.getIssueObservationHash().equals(InventoryExecutionStockRetentionContract
                            .issueObservationHash(component, facts.heads(), facts.lines(), facts.outbounds()))
                    && json.writeValueAsString(List.of(component, facts.heads(), facts.lines(), facts.outbounds()))
                            .equals(claim.getIssueObservationJson()), "ISSUED_OBSERVATION_CONFLICT");
        }
        var byId = new HashMap<Long, ExecutionRetentionWire.RetentionLink>();
        retained.forEach(link -> check(byId.put(link.getOriginalLineId(), link) == null, "DUPLICATE_LINK"));
        for (var line : facts.lines()) {
            var link = byId.get(line.originalLineId());
            var head = facts.heads().stream().filter(v -> v.reservationId().equals(line.reservationId()))
                    .findFirst().orElseThrow();
            check(link != null && "RETAINED".equals(link.getState()) && link.getRetentionRevision() != null
                    && Objects.equals(link.getRetentionRevision(), claim.getClaimRevision())
                    && commonMatches(link, claim)
                    && line.ownerId().equals(link.getOwnerId()) && line.reservationId().equals(link.getReservationId())
                    && Objects.equals(line.lineNo(), link.getOriginalLineNo()) && line.itemId().equals(link.getItemId())
                    && line.locationId().equals(link.getLocationId())
                    && line.sourceSkuNo().equals(link.getSourceSkuNo())
                    && line.fulfillmentRef().equals(link.getFulfillmentRef())
                    && Objects.equals(line.originalQty(), link.getOriginalQty())
                    && Objects.equals(head.lifecycleVersion(), link.getLifecycleVersion())
                    && Objects.equals(head.confirmationOperationNo(), link.getNativeConfirmationOperationNo())
                    && Objects.equals(head.dispositionRevision(), link.getRetainedDispositionRevision())
                    && facts.disposition().equals(link.getRetainedDisposition())
                    && json.writeValueAsString(List.of(head, line)).equals(link.getOriginalRowJson()),
                    "PERMANENT_LINE_CONFLICT");
        }
        var proof = new InventoryProof(component, claim.getAcceptedEvidenceHash(), claim.getAcceptedAuthorityHash(),
                ownerSet, facts.heads(), facts.lines(), facts.outbounds(), List.of(), List.of(), facts.disposition(),
                "RETAINED", Math.addExact(claim.getClaimRevision(), 1), claim.getIssueObservationHash(), null);
        proof = new InventoryProof(proof.component(), proof.acceptedEvidenceHash(), proof.acceptedAuthorityHash(),
                proof.ownerSetHash(), proof.heads(), proof.lines(), proof.outbounds(), proof.refundClaims(),
                proof.returnClaims(), proof.disposition(), proof.state(), proof.revision(),
                proof.issueObservationHash(), ExecutionEvidenceContract.digest(
                        InventoryExecutionStockRetentionContract.proofDomain(component), proof, "proofHash"));
        proof.validate();
        return receipt(component, Outcome.RETAINED, null, proof);
    }

    // ── 与内嵌一致的商城侧规则 ──────────────────────────────────────────

    private MirrorOriginalProof mirror(ComponentDescriptor component) {
        if (component.proofMode() == ProofMode.NATIVE_CONFIRMATION) return null;
        var provider = mirrors.getIfAvailable();
        if (provider == null) throw new MirrorUnavailable();
        var proof = provider.queryOriginal(new ComponentLookup(component));
        if (proof == null) throw new MirrorUnavailable();
        InventoryExecutionStockRetentionContract.validateMirrorBinding(component, proof);
        return proof;
    }

    private static boolean compatible(ComponentDescriptor component, ExecutionOriginalEvidence evidence) {
        var ref = component.original().reference();
        var facts = evidence.facts();
        return ref.equals(evidence.reference()) && component.original().stockOriginal().equals(facts.stockOriginal())
                && component.original().confirmationOperationNo().equals(facts.stockConfirmationOperationNo())
                && component.sourceConfirmationNo().equals(facts.confirmationNo())
                && facts.grantState() == GrantState.PREPARED && facts.unitState() == UnitState.RESERVED
                && ref.executionNo().equals(facts.currentExecutionNo()) && ref.attemptNo() == facts.unitAttemptNo()
                && ref.sourceIntentHash().equals(facts.sourceIntentHash()) && ref.planHash().equals(facts.planHash())
                && ref.plannedResourceCommandNo().equals(facts.plannedResourceCommandNo())
                && ref.plannedResourceCommandHash().equals(facts.plannedResourceCommandHash())
                && facts.suspension() == null && facts.continuity().state() == ContinuityState.READY_UNCHANGED;
    }

    private void fillClaim(ExecutionRetentionWire.RetentionClaim claim, ComponentDescriptor component,
            ExecutionOriginalEvidence original, Provenance actor, Facts facts, MirrorOriginalProof mirror) {
        var lookup = component.original();
        var ref = lookup.reference();
        claim.setRetentionNo(lookup.retentionNo());
        claim.setComponentNo(component.componentNo());
        claim.setComponentDescriptorHash(component.componentHash());
        claim.setRequestHash(lookup.requestHash());
        claim.setReferenceHash(ref.referenceHash());
        claim.setSourceTenantNo(ref.scope().tenantNo());
        claim.setSourceEntityNo(ref.scope().entityNo());
        claim.setSourceStoreNo(ref.scope().storeNo());
        claim.setExecutionNo(ref.executionNo());
        claim.setUnitNo(ref.unitNo());
        claim.setGrantNo(ref.grantNo());
        claim.setAttemptNo(ref.attemptNo());
        claim.setPreparedGrantRevision(ref.preparedGrantRevision());
        claim.setReferenceSchema(ref.schema());
        claim.setReferenceJson(json.writeValueAsString(ref));
        claim.setParentOriginalJson(json.writeValueAsString(lookup.stockOriginal()));
        claim.setParentOriginalHash(ExecutionStockRetentionContract.originalHash(lookup.stockOriginal()));
        claim.setParentManifestHash(component.parentManifestHash());
        claim.setComponentDescriptorJson(json.writeValueAsString(component));
        claim.setComponentManifestHash(component.componentManifestHash());
        claim.setProofMode(component.proofMode().name());
        claim.setSourceConfirmationNo(component.sourceConfirmationNo());
        claim.setExternalStockConfirmationOperationNo(lookup.confirmationOperationNo());
        claim.setAcceptedEvidenceHash(original.proofHash());
        claim.setAcceptedAuthorityJson(actor.json());
        if (mirror != null) {
            claim.setMirrorProofJson(json.writeValueAsString(mirror));
            claim.setMirrorProofHash(mirror.proofHash());
        }
        claim.setAcceptedAuthorityHash(actor.hash());
        claim.setResourceCommandNo(ref.plannedResourceCommandNo());
        claim.setResourceCommandHash(ref.plannedResourceCommandHash());
        claim.setPlanHash(ref.planHash());
        claim.setOwnerSetHash(InventoryExecutionStockRetentionContract.ownerSetHash(facts.heads(), facts.lines(),
                facts.outbounds()));
        claim.setOwnerSetCount(facts.lines().size());
        claim.setOwnerSetJson(json.writeValueAsString(facts));
        claim.setState("RETAINED");
        claim.setClaimRevision(0L);
        claim.setCreatedBy(actor.actorNo());
        claim.setUpdatedBy(actor.actorNo());
    }

    private boolean commonMatches(ExecutionRetentionWire.RetentionClaim claim, ComponentDescriptor component,
            MirrorOriginalProof mirror) {
        var lookup = component.original();
        var ref = lookup.reference();
        return lookup.retentionNo().equals(claim.getRetentionNo())
                && component.componentNo().equals(claim.getComponentNo())
                && component.componentHash().equals(claim.getComponentDescriptorHash())
                && lookup.requestHash().equals(claim.getRequestHash())
                && ref.referenceHash().equals(claim.getReferenceHash())
                && ref.scope().tenantNo().equals(claim.getSourceTenantNo())
                && ref.scope().entityNo().equals(claim.getSourceEntityNo())
                && ref.scope().storeNo().equals(claim.getSourceStoreNo())
                && ref.executionNo().equals(claim.getExecutionNo())
                && ref.unitNo().equals(claim.getUnitNo()) && ref.grantNo().equals(claim.getGrantNo())
                && Objects.equals(ref.attemptNo(), claim.getAttemptNo())
                && Objects.equals(ref.preparedGrantRevision(), claim.getPreparedGrantRevision())
                && ref.schema().equals(claim.getReferenceSchema())
                && json.writeValueAsString(ref).equals(claim.getReferenceJson())
                && json.writeValueAsString(lookup.stockOriginal()).equals(claim.getParentOriginalJson())
                && ExecutionStockRetentionContract.originalHash(lookup.stockOriginal())
                        .equals(claim.getParentOriginalHash())
                && component.parentManifestHash().equals(claim.getParentManifestHash())
                && json.writeValueAsString(component).equals(claim.getComponentDescriptorJson())
                && component.componentManifestHash().equals(claim.getComponentManifestHash())
                && component.proofMode().name().equals(claim.getProofMode())
                && component.sourceConfirmationNo().equals(claim.getSourceConfirmationNo())
                && lookup.confirmationOperationNo().equals(claim.getExternalStockConfirmationOperationNo())
                && (mirror == null ? claim.getMirrorProofJson() == null && claim.getMirrorProofHash() == null
                        : json.writeValueAsString(mirror).equals(claim.getMirrorProofJson())
                                && mirror.proofHash().equals(claim.getMirrorProofHash()))
                && ref.plannedResourceCommandNo().equals(claim.getResourceCommandNo())
                && ref.plannedResourceCommandHash().equals(claim.getResourceCommandHash())
                && ref.planHash().equals(claim.getPlanHash())
                && claim.getAcceptedEvidenceHash() != null && claim.getAcceptedAuthorityJson() != null
                && claim.getAcceptedAuthorityHash() != null && claim.getNoEffectSealJson() == null
                && claim.getNoEffectSealNo() == null && claim.getNoEffectSealHash() == null
                && claim.getNoEffectSealRevision() == null;
    }

    private static boolean commonMatches(ExecutionRetentionWire.RetentionLink link, ExecutionRetentionWire.RetentionClaim claim) {
        return Objects.equals(link.getRetentionNo(), claim.getRetentionNo())
                && Objects.equals(link.getComponentNo(), claim.getComponentNo())
                && Objects.equals(link.getComponentDescriptorHash(), claim.getComponentDescriptorHash())
                && Objects.equals(link.getRequestHash(), claim.getRequestHash())
                && Objects.equals(link.getReferenceHash(), claim.getReferenceHash())
                && Objects.equals(link.getExecutionNo(), claim.getExecutionNo())
                && Objects.equals(link.getReferenceJson(), claim.getReferenceJson())
                && Objects.equals(link.getParentOriginalJson(), claim.getParentOriginalJson())
                && Objects.equals(link.getComponentDescriptorJson(), claim.getComponentDescriptorJson())
                && Objects.equals(link.getProofMode(), claim.getProofMode())
                && Objects.equals(link.getMirrorProofJson(), claim.getMirrorProofJson())
                && Objects.equals(link.getAcceptedAuthorityJson(), claim.getAcceptedAuthorityJson())
                && Objects.equals(link.getAcceptedAuthorityHash(), claim.getAcceptedAuthorityHash())
                && Objects.equals(link.getOwnerSetHash(), claim.getOwnerSetHash())
                && Objects.equals(link.getOwnerSetCount(), claim.getOwnerSetCount())
                && Objects.equals(link.getState(), claim.getState())
                && Objects.equals(link.getIssueObservationJson(), claim.getIssueObservationJson())
                && Objects.equals(link.getIssueObservationHash(), claim.getIssueObservationHash())
                && Objects.equals(link.getNoEffectSealHash(), claim.getNoEffectSealHash());
    }

    private ComponentReceipt failure(ComponentDescriptor component, String reason) {
        var outcome = component.proofMode() == ProofMode.DUAL_MIRROR && "STOCK_ORIGINAL_MISSING".equals(reason)
                ? Outcome.PENDING : Outcome.CONFLICT;
        return receipt(component, outcome, reason, null);
    }

    private InventoryClient.Session session(ComponentDescriptor component, String actor) {
        return client.getObject().owner(component.original().stockOriginal().entityNo(), null, actor);
    }

    private static RetentionExpect expect(ComponentDescriptor component) {
        var original = component.original();
        return new RetentionExpect(original.stockOriginal().orderNo(), component.componentNo(),
                original.stockOriginal().entityNo(), original.stockOriginal().lifecycleVersion(),
                component.proofMode() == ProofMode.NATIVE_CONFIRMATION, original.confirmationOperationNo(),
                original.reference().scope().storeNo(), original.reference().executionNo());
    }

    /** 服务幂等键 ≤ 64：组件号 + 摘要 / 观察哈希的 SHA-256 前 48 位 */
    private static String key(String kind, String componentNo, String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((componentNo + "|" + value).getBytes(StandardCharsets.UTF_8));
            return kind + "-" + java.util.HexFormat.of().formatHex(hash).substring(0, 48);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void outside() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Inventory execution retention IO requires no caller transaction");
        }
    }

    private static void check(boolean valid, String reason) {
        if (!valid) throw new OriginalConflict(reason);
    }

    private static final class MirrorUnavailable extends RuntimeException { }

    private static final class OriginalConflict extends RuntimeException {
        private OriginalConflict(String reason) {
            super(reason);
        }
    }

    private static ComponentReceipt receipt(ComponentDescriptor component, Outcome outcome, String reason,
            InventoryProof proof) {
        var receipt = new ComponentReceipt(InventoryExecutionStockRetentionContract.receiptSchema(component),
                component.componentNo(), component.componentHash(), component.original().reference().referenceHash(),
                component.original().requestHash(), outcome, reason, proof, Instant.now(), null);
        return new ComponentReceipt(receipt.schema(), receipt.componentNo(), receipt.componentHash(),
                receipt.referenceHash(), receipt.requestHash(), receipt.outcome(), receipt.reason(), receipt.proof(),
                receipt.observedAt(), ExecutionEvidenceContract.digest(receipt.schema(), receipt, "receiptHash"));
    }
}
