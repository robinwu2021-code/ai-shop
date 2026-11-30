package ai.neargo.shop.beauty.service.impl;

import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentItem;
import ai.neargo.shop.beauty.entity.BtyAppointmentOperation;
import ai.neargo.shop.beauty.entity.BtyAppointmentCommand;
import ai.neargo.shop.beauty.policy.AppointmentAccess;
import ai.neargo.shop.beauty.policy.ReceptionAccess;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.AfterCommit;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort;
import ai.neargo.shop.spi.resource.ResourceCommandFactsPort;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/** Durable saga with short source transactions. Every external IO occurs before or after source locks. */
public final class AppointmentCoordinator {
    private static final Logger LOG = LoggerFactory.getLogger(AppointmentCoordinator.class);
    private final AppointmentPersistence db;
    private final AppointmentAccess access;
    private final ObjectProvider<ResourceBookingPort> owner;
    private final ReceptionAccess receptionAccess;
    public AppointmentCoordinator(AppointmentPersistence db, AppointmentAccess access,
            ObjectProvider<ResourceBookingPort> owner, ReceptionAccess receptionAccess) {
        this.db = db;
        this.access = access;
        this.owner = owner;
        this.receptionAccess = receptionAccess;
    }

    public BtyAppointmentOperation advance(String operationNo) {
        var op = db.operation(operationNo);
        var root = db.root(op.getAppointmentNo());
        access.root(root, true);
        if ("RECEPTION_CHANGE".equals(op.getAction())) {
            receptionAccess.customer(root.getEntityNo(), root.getStoreNo(), access.actor().operatorNo());
        }
        if ("PENDING".equals(op.getState())) {
            AppointmentPersistence.require(op.getOperationNo().equals(db.current(root).getOperationNo()));
        }
        for (int step = 0; step < 2 && "PENDING".equals(op.getState()); step++) {
            var request = stagedRequest(op);
            ResourceBookingPort.Receipt receipt;
            if (op.getReceipt() == null) {
                try { receipt = owner.getObject().accept(access.actor(), request); }
                catch (RuntimeException uncertain) { return pending(op); }
                verify(request, receipt);
                bind(op, receipt);
            } else { receipt = db.json.readValue(op.getReceipt(), ResourceBookingPort.Receipt.class); }
            try {
                var port = owner.getObject();
                var previous = port.usesOriginalTargetEvidence() && request.target() != null
                        ? originalHoldEvidence(root, request.target(), port) : null;
                port.executeOriginal(access.actor(), receipt, previous);
            } catch (RuntimeException uncertain) {
                // A response failure is not an owner rejection. Query only the original accepted command below.
            }
            ResourceBookingPort.Receipt original;
            try {
                original = owner.getObject().queryOriginal(access.actor(), receipt)
                        .orElse(null);
            } catch (RuntimeException uncertain) { return pending(db.operation(operationNo)); }
            if (original == null || "ACCEPTED".equals(original.status())) { return pending(db.operation(operationNo)); }
            verify(request, original);
            AppointmentPersistence.require(original.binding().equals(receipt.binding()));
            ResourceBookingPort.Hold hold;
            try { hold = terminalHold(original, false); }
            catch (RuntimeException uncertain) { return pending(db.operation(operationNo)); }
            finish(op, original, hold);
            op = db.operation(operationNo);
        }
        return op;
    }
    private ResourceBookingPort.Accept stagedRequest(BtyAppointmentOperation op) {
        var prior = db.json.readValue(op.getAcceptPayload(), ResourceBookingPort.Accept.class);
        var commands = db.read(() -> db.commands.selectByChange(op.getEntityNo(), op.getStoreNo(), op.getOperationNo()));
        return commands.stream().filter(command -> prior.key().equals(command.getRequestKey())).findFirst()
                .map(command -> {
                    var persisted = db.json.readValue(command.getAcceptPayload(), ResourceBookingPort.Accept.class);
                    AppointmentPersistence.require(persisted.equals(prior));
                    return persisted;
                }).orElse(prior);
    }
    private ResourceBookingPort.Receipt originalHoldEvidence(BtyAppointment root, ResourceBookingPort.Target target,
            ResourceBookingPort port) {
        AppointmentPersistence.require(target != null);
        var previous = lastSuccessfulHold(root, port);
        var hold = port.queryOriginalHold(access.actor(), previous, target.holdNo());
        AppointmentPersistence.require(hold.version() == target.holdVersion()
                && hold.leaseRevision() == target.leaseRevision());
        return previous;
    }

    private ResourceBookingPort.Receipt lastSuccessfulHold(BtyAppointment root, ResourceBookingPort port) {
        var commands = db.read(() -> db.commands.selectList(Wrappers.<BtyAppointmentCommand>lambdaQuery()
                .eq(BtyAppointmentCommand::getTenantNo, root.getTenantNo())
                .eq(BtyAppointmentCommand::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentCommand::getStoreNo, root.getStoreNo())
                .eq(BtyAppointmentCommand::getAppointmentNo, root.getAppointmentNo())
                .eq(BtyAppointmentCommand::getStatus, BtyAppointmentCommand.SUCCEEDED)
                .in(BtyAppointmentCommand::getAction, "RESERVE", "CONFIRM", "REPLACE")
                .orderByDesc(BtyAppointmentCommand::getId).last("LIMIT 1")));
        AppointmentPersistence.require(commands.size() == 1 && commands.getFirst().getReceipt() != null);
        var original = db.json.readValue(commands.getFirst().getReceipt(), ResourceBookingPort.Receipt.class);
        var previous = port.reconcileOriginal(original).orElseThrow();
        return previous;
    }

    /** Startup recovery only reads committed original outcomes; never reconstitutes actor credentials. */
    public void recover(BtyAppointmentOperation op) {
        var pending = db.read(() -> db.commands.selectByChange(op.getEntityNo(), op.getStoreNo(),
                op.getOperationNo())).stream()
                .filter(command -> !settled(command) && command.getReceipt() != null).toList();
        if (pending.isEmpty()) { return; }
        AppointmentPersistence.require(pending.size() == 1);
        var command = pending.getFirst();
        var request = db.json.readValue(command.getAcceptPayload(), ResourceBookingPort.Accept.class);
        var bound = db.json.readValue(command.getReceipt(), ResourceBookingPort.Receipt.class);
        verify(request, bound);
        AppointmentPersistence.require(op.getAppointmentNo().equals(command.getAppointmentNo())
                && command.getCommandNo().equals(bound.binding().commandNo())
                && command.getCommandHash().equals(bound.binding().commandHash())
                && command.getPlanHash().equals(bound.binding().planHash()));
        var result = owner.getObject().reconcileOriginal(bound).orElse(null);
        if (result == null || "ACCEPTED".equals(result.status())) { return; }
        verify(request, result);
        AppointmentPersistence.require(bound.binding().equals(result.binding()));
        finish(op, result, terminalHold(result, true));
    }
    /** Proves a user-coordinated release of the original hold without creating another command. */
    public ResourceBookingPort.Receipt releasedHold(BtyAppointmentOperation release, String expectedHoldNo) {
        access.root(db.root(release.getAppointmentNo()), true);
        var receipt = verifiedReceipt(release, true);
        var request = db.json.readValue(release.getAcceptPayload(), ResourceBookingPort.Accept.class);
        AppointmentPersistence.require("CANCEL".equals(release.getAction()) && "SUCCEEDED".equals(release.getState())
                && "RELEASE".equals(request.action()) && "SUCCEEDED".equals(receipt.status())
                && request.target() != null && expectedHoldNo.equals(request.target().holdNo()));
        var hold = terminalHold(receipt, false);
        AppointmentPersistence.require(expectedHoldNo.equals(hold.holdNo()) && "RELEASED".equals(hold.status()));
        return receipt;
    }
    /** Reuses the resource protocol verifier before a reception may project its linked operation. */
    ResourceBookingPort.Receipt verifiedReceipt(BtyAppointmentOperation op, boolean terminal) {
        AppointmentPersistence.require(op.getReceipt() != null);
        var accepted = db.json.readValue(op.getReceipt(), ResourceBookingPort.Receipt.class);
        var receipt = terminal && db.revisionOperation(op.getOperationNo())
                ? owner.getObject().reconcileOriginal(accepted)
                        .orElseThrow(() -> BizException.of(ErrorCode.CONFLICT))
                : accepted;
        verifyPersistedReceipt(op, receipt, terminal);
        return receipt;
    }

    void verifyPersistedReceipt(BtyAppointmentOperation op, ResourceBookingPort.Receipt receipt, boolean terminal) {
        verifyPersistedReceipt(db, op, receipt, terminal);
    }

    static void verifyPersistedReceipt(AppointmentPersistence db, BtyAppointmentOperation op,
            ResourceBookingPort.Receipt receipt, boolean terminal) {
        verify(db.json.readValue(op.getAcceptPayload(), ResourceBookingPort.Accept.class), receipt);
        var binding = receipt.binding();
        var command = db.read(() -> db.commands.selectOne(Wrappers.<BtyAppointmentCommand>lambdaQuery()
                .eq(BtyAppointmentCommand::getTenantNo, op.getTenantNo())
                .eq(BtyAppointmentCommand::getEntityNo, op.getEntityNo())
                .eq(BtyAppointmentCommand::getStoreNo, op.getStoreNo())
                .eq(BtyAppointmentCommand::getAppointmentNo, op.getAppointmentNo())
                .eq(BtyAppointmentCommand::getCommandNo, binding.commandNo())));
        AppointmentPersistence.require(command != null && command.getAction().equals(binding.action())
                && (!db.revisionOperation(op.getOperationNo()) || op.getOperationNo().equals(command.getChangeNo()))
                && command.getSourceRevision() == binding.sourceRevision()
                && command.getCommandHash().equals(binding.commandHash())
                && command.getPlanHash().equals(binding.planHash())
                && db.json.readValue(command.getAcceptPayload(), ResourceBookingPort.Accept.class)
                        .frozenPayload().equals(receipt.frozenPayload()));
        if (terminal) {
            AppointmentPersistence.require(List.of("SUCCEEDED", "REJECTED").contains(receipt.status())
                    && settled(command)
                    && command.getResultHash().equals(ResourceCommandFactsPort.fingerprint(binding,
                            ResourceCommandFactsPort.Status.valueOf(receipt.status()), receipt.revision(),
                            receipt.resultPayload(), receipt.rejectionCode())));
        }
    }
    /** Ownership and the exact successful arrangement select the only hold capacity may exclude. */
    public ResourceCandidatesPort.Replacement replacement(BtyAppointment root) {
        access.root(root, true);
        AppointmentPersistence.require("CONFIRMED".equals(root.getStatus()));
        return replacementEvidence(root);
    }
    /** Internal reception capability; normal appointment changes keep their CONFIRMED boundary. */
    public ResourceCandidatesPort.Replacement replacementForReception(BtyAppointment root) {
        access.root(root, true);
        AppointmentPersistence.require("ARRIVED".equals(root.getStatus())
                && db.read(() -> db.roots.countWorkOrders(root.getEntityNo(), root.getStoreNo(),
                        root.getAppointmentNo())) == 0);
        return replacementEvidence(root);
    }
    private ResourceCandidatesPort.Replacement replacementEvidence(BtyAppointment root) {
        var current = db.current(root);
        AppointmentPersistence.require(current != null && current.getOperationNo() == null);
        var evidence = currentArrangementEvidence(root);
        var hold = evidence.hold();
        return new ResourceCandidatesPort.Replacement(evidence.binding(),
                new ResourceBookingPort.Target(hold.holdNo(), hold.version(), hold.leaseRevision()),
                evidence.canonicalTerminal());
    }
    /** A failed later operation cannot replace the successful current arrangement's owner binding. */
    public HoldEvidence currentArrangementEvidence(BtyAppointment root) {
        access.root(root, true);
        var current = db.current(root);
        AppointmentPersistence.require(current != null && current.getArrangementRevision() > 0
                && root.getHoldNo() != null);
        var history = db.read(() -> db.arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, root.getTenantNo())
                .eq(BtyAppointmentArrangement::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentArrangement::getAppointmentNo, root.getAppointmentNo())
                .eq(BtyAppointmentArrangement::getArrangementRevision, current.getArrangementRevision())));
        AppointmentPersistence.require(history != null && root.getHoldNo().equals(history.getHoldNo()));
        ResourceBookingPort.Receipt receipt;
        boolean canonical = db.revisionOperation(history.getChangeNo());
        if (canonical) {
            var port = owner.getObject();
            var commands = db.read(() -> db.commands.selectByChange(root.getEntityNo(), root.getStoreNo(),
                    history.getChangeNo()));
            var confirmation = commands.stream().filter(command -> BtyAppointmentCommand.SUCCEEDED.equals(command.getStatus())
                    && List.of("CONFIRM", "REPLACE").contains(command.getAction())).findFirst().orElse(null);
            AppointmentPersistence.require(confirmation != null && confirmation.getReceipt() != null);
            var accepted = db.json.readValue(confirmation.getReceipt(), ResourceBookingPort.Receipt.class);
            receipt = port.reconcileOriginal(accepted).orElseThrow();
        } else {
            var op = db.read(() -> db.operations.selectOne(Wrappers.<BtyAppointmentOperation>lambdaQuery()
                    .eq(BtyAppointmentOperation::getTenantNo, root.getTenantNo())
                    .eq(BtyAppointmentOperation::getEntityNo, root.getEntityNo())
                    .eq(BtyAppointmentOperation::getStoreNo, root.getStoreNo())
                    .eq(BtyAppointmentOperation::getAppointmentNo, root.getAppointmentNo())
                    .eq(BtyAppointmentOperation::getOperationNo, history.getChangeNo()) // 变更号 = 预约操作号（4-4b-2）
                    .eq(BtyAppointmentOperation::getState, "SUCCEEDED")
                    .in(BtyAppointmentOperation::getAction, "CREATE", "CHANGE", "RECEPTION_CHANGE")));
            AppointmentPersistence.require(op != null && op.getReceipt() != null);
            receipt = db.json.readValue(op.getReceipt(), ResourceBookingPort.Receipt.class);
        }
        var binding = receipt.binding();
        var preview = db.preview(history.getPreviewNo());
        AppointmentPersistence.require(root.getTenantNo().equals(binding.tenantNo())
                && root.getEntityNo().equals(binding.entityNo()) && root.getStoreNo().equals(binding.storeNo())
                && "BEAUTY_APPOINTMENT".equals(binding.sourceType())
                && root.getAppointmentNo().equals(binding.sourceNo())
                && "SUCCEEDED".equals(receipt.status()) && List.of("CONFIRM", "REPLACE").contains(binding.action())
                && preview.getSnapshot().equals(history.getSnapshot())
                && preview.getPlanHash().equals(binding.planHash())
                && preview.getFrozenPlan().equals(receipt.frozenPayload()));
        var hold = terminalHold(receipt, false);
        AppointmentPersistence.require(root.getHoldNo().equals(hold.holdNo()));
        return new HoldEvidence(binding, hold, current.getArrangementRevision(),
                IdempotencyScope.requestHash(history.getPreviewNo(), history.getHoldNo(), history.getSnapshot()),
                canonical ? receipt : null);
    }
    public ResourceBookingPort.Hold hold(BtyAppointment root) {
        if (!"HELD".equals(root.getStatus())) { return currentArrangementEvidence(root).hold(); }
        access.root(root, true);
        if (db.canonicalCreation(root) != null) {
            var port = owner.getObject();
            return port.queryOriginalHold(access.actor(), lastSuccessfulHold(root, port), root.getHoldNo());
        }
        var op = db.read(() -> db.operations.selectOne(Wrappers.<BtyAppointmentOperation>lambdaQuery()
                .eq(BtyAppointmentOperation::getTenantNo, root.getTenantNo())
                .eq(BtyAppointmentOperation::getEntityNo, root.getEntityNo())
                .eq(BtyAppointmentOperation::getStoreNo, root.getStoreNo())
                .eq(BtyAppointmentOperation::getAppointmentNo, root.getAppointmentNo())
                .isNotNull(BtyAppointmentOperation::getReceipt).orderByDesc(BtyAppointmentOperation::getId)
                .last("LIMIT 1")));
        AppointmentPersistence.require(op != null);
        var binding = db.json.readValue(op.getReceipt(), ResourceBookingPort.Receipt.class).binding();
        return owner.getObject().queryHold(access.actor(), binding, root.getHoldNo());
    }
    private BtyAppointmentOperation pending(BtyAppointmentOperation op) {
        db.tx(() -> {
            var nextRetry = AppointmentPersistence.now().plusSeconds(30);
            if (db.revisionOperation(op.getOperationNo())) {
                db.deferRevision(op, nextRetry);
            } else {
                db.operations.update(null, Wrappers.<BtyAppointmentOperation>lambdaUpdate()
                        .eq(BtyAppointmentOperation::getId, op.getId()).eq(BtyAppointmentOperation::getState, "PENDING")
                        .set(BtyAppointmentOperation::getNextRetryAt, nextRetry));
            }
            return null;
        });
        return db.operation(op.getOperationNo());
    }
    private static void verify(ResourceBookingPort.Accept request, ResourceBookingPort.Receipt receipt) {
        var b = receipt.binding();
        AppointmentPersistence.require(request.scope().tenantNo().equals(b.tenantNo())
                && request.scope().entityNo().equals(b.entityNo()) && request.scope().storeNo().equals(b.storeNo())
                && request.sourceType().equals(b.sourceType()) && request.sourceNo().equals(b.sourceNo())
                && request.sourceRevision() == b.sourceRevision() && request.action().equals(b.action())
                && request.expectedOwnerVersion() == receipt.expectedOwnerVersion()
                && Objects.equals(request.target(), receipt.target())
                && request.frozenPayload().equals(receipt.frozenPayload())
                && ResourcePlanContract.hash(request.frozenPayload()).equals(b.planHash()));
    }
    private void bind(BtyAppointmentOperation operation, ResourceBookingPort.Receipt receipt) {
        db.tx(() -> {
            var root = db.lock(db.root(operation.getAppointmentNo()));
            var op = db.operation(operation.getOperationNo());
            AppointmentPersistence.require(op.getAcceptPayload().equals(operation.getAcceptPayload()));
            if (op.getReceipt() != null) {
                AppointmentPersistence.require(db.json.readValue(op.getReceipt(), ResourceBookingPort.Receipt.class)
                        .binding().equals(receipt.binding()));
                return null;
            }
            AppointmentPersistence.require(op.getOperationNo().equals(db.current(root).getOperationNo())
                    && root.getVersion() == receipt.binding().sourceRevision());
            var request = db.json.readValue(op.getAcceptPayload(), ResourceBookingPort.Accept.class);
            var b = receipt.binding();
            var command = db.commands.selectByRequestKeyForUpdate(root.getEntityNo(), root.getStoreNo(), request.key());
            if (command == null) {
                // Earlier in-flight operations staged their first durable command only after accepting it.
                db.stageCommand(op.getOperationNo(), request);
                command = db.commands.selectByRequestKeyForUpdate(root.getEntityNo(), root.getStoreNo(), request.key());
            }
            AppointmentPersistence.require(command != null && op.getOperationNo().equals(command.getChangeNo())
                    && root.getAppointmentNo().equals(command.getAppointmentNo())
                    && request.equals(db.json.readValue(command.getAcceptPayload(), ResourceBookingPort.Accept.class))
                    && db.commands.bind(root.getEntityNo(), root.getStoreNo(), command.getRequestKey(),
                    command.getVersion(), b.commandNo(), b.commandHash(), b.planHash(), db.json.writeValueAsString(receipt),
                    op.getActorNo(), AppointmentPersistence.now()) == 1);
            op.setReceipt(db.json.writeValueAsString(receipt));
                    db.saveLegacyOperation(op);
            return null;
        });
    }
    private ResourceBookingPort.Hold terminalHold(ResourceBookingPort.Receipt receipt, boolean recovery) {
        if (!"SUCCEEDED".equals(receipt.status())) { return null; }
        var result = db.json.readTree(receipt.resultPayload());
        String number = result.path("holdNo").asString();
        var hold = recovery ? owner.getObject().reconcileOriginalHold(receipt, number)
                : owner.getObject().queryOriginalHold(access.actor(), receipt, number);
        String expected = switch (receipt.binding().action()) {
            case "RESERVE" -> "HELD"; case "CONFIRM", "REPLACE" -> "CONFIRMED"; default -> "RELEASED";
        };
        AppointmentPersistence.require(number.equals(hold.holdNo()) && expected.equals(hold.status())
                && result.path("status").asString().equals(expected)
                && result.path("ownerRevision").asLong() == hold.ownerVersion()
                && ("RELEASE".equals(receipt.binding().action())
                    || receipt.binding().sourceRevision() == hold.sourceRevision())
                && receipt.binding().planHash().equals(hold.planHash()));
        return hold;
    }
    private void finish(BtyAppointmentOperation operation, ResourceBookingPort.Receipt receipt,
            ResourceBookingPort.Hold hold) {
        db.tx(() -> {
            var root = db.lock(db.root(operation.getAppointmentNo()));
            var command = db.commands.selectByCommandForUpdate(root.getEntityNo(), root.getStoreNo(),
                    receipt.binding().commandNo());
            var op = db.operation(operation.getOperationNo());
            if (settled(command)) { return null; }
            AppointmentPersistence.require(command.getReceipt() != null
                    && op.getOperationNo().equals(command.getChangeNo())
                    && root.getAppointmentNo().equals(command.getAppointmentNo())
                    && db.json.readValue(command.getReceipt(), ResourceBookingPort.Receipt.class).binding()
                            .equals(receipt.binding()));
            boolean success = "SUCCEEDED".equals(receipt.status());
            if (BtyAppointmentCommand.BOUND.equals(command.getStatus())) {
                AppointmentPersistence.require(!success); // No source permission means no successful owner effect.
                AppointmentPersistence.require(db.commands.refuse(root.getEntityNo(), root.getStoreNo(),
                        command.getCommandNo(), command.getVersion(), BizKey.next("BTD"),
                        "OWNER_REJECTED_BEFORE_PERMISSION", op.getActorNo(), AppointmentPersistence.now()) == 1);
                command = db.commands.selectByCommandForUpdate(root.getEntityNo(), root.getStoreNo(),
                        receipt.binding().commandNo());
            }
            var status = ResourceCommandFactsPort.Status.valueOf(receipt.status());
            String hash = ResourceCommandFactsPort.fingerprint(receipt.binding(), status, receipt.revision(),
                    receipt.resultPayload(), receipt.rejectionCode());
            // 宿主拒绝不另记原因码：原因码只表示许可前的拒绝（来源授权据此答 DENIED）
            AppointmentPersistence.require(db.commands.settle(root.getEntityNo(), root.getStoreNo(),
                    command.getCommandNo(), command.getVersion(),
                    success ? BtyAppointmentCommand.SUCCEEDED : BtyAppointmentCommand.REJECTED, hash, null,
                    op.getActorNo(), AppointmentPersistence.now()) == 1);
            op.setResult(receipt.resultPayload());
            op.setReceipt(db.json.writeValueAsString(receipt));
            if (success && "RESERVE".equals(receipt.binding().action())) {
                root.setHoldNo(hold.holdNo()); AppointmentPersistence.require(db.roots.updateById(root) == 1);
                var next = new ResourceBookingPort.Accept(new ResourceBookingPort.Scope("MAIN", root.getEntityNo(),
                        root.getStoreNo()), "CONFIRM", op.getOperationNo() + ":CONFIRM", "BEAUTY_APPOINTMENT",
                        root.getAppointmentNo(), hold.ownerVersion(), root.getVersion(),
                        new ResourceBookingPort.Target(hold.holdNo(), hold.version(), hold.leaseRevision()),
                        receipt.frozenPayload());
                db.stageCommand(op.getOperationNo(), next);
                op.setAcceptPayload(db.json.writeValueAsString(next));
                if (!db.revisionOperation(op.getOperationNo())) {
                    db.operations.update(null, Wrappers.<BtyAppointmentOperation>lambdaUpdate()
                            .eq(BtyAppointmentOperation::getId, op.getId()).set(BtyAppointmentOperation::getReceipt, null)
                            .set(BtyAppointmentOperation::getResult, null)
                            .set(BtyAppointmentOperation::getAcceptPayload, op.getAcceptPayload()));
                }
                return null;
            }
            if (success) {
                if ("RELEASE".equals(receipt.binding().action())) {
                    root.setStatus("NO_SHOW".equals(op.getAction()) ? "NO_SHOW" : "CANCELLED");
                    confirmChange(root, op, null);
                    db.items.cancelConfirmed(root.getEntityNo(), root.getAppointmentNo());
                } else {
                    root.setStatus("RECEPTION_CHANGE".equals(op.getAction()) ? "ARRIVED" : "CONFIRMED");
                    root.setHoldNo(hold.holdNo()); arrange(root, op, hold.holdNo());
                }
                AppointmentPersistence.require(db.roots.updateById(root) == 1);
                op.setState("SUCCEEDED");
            } else {
                op.setState("CONFIRM".equals(receipt.binding().action()) ? "RELEASE_REQUIRED" : "REJECTED");
                if ("RELEASE".equals(receipt.binding().action())) {
                    // 取消、爽约没成：预约还在，受理时记下的原因与凭证不再成立（TDD §2.6 第 12 项）
                    AppointmentPersistence.require(db.roots.update(null, Wrappers.<BtyAppointment>lambdaUpdate()
                            .set(BtyAppointment::getCancelReason, null).set(BtyAppointment::getCancelEvidenceRef, null)
                            .eq(BtyAppointment::getTenantNo, root.getTenantNo())
                            .eq(BtyAppointment::getEntityNo, root.getEntityNo())
                            .eq(BtyAppointment::getAppointmentNo, root.getAppointmentNo())) == 1);
                    root.setCancelReason(null); root.setCancelEvidenceRef(null);
                }
                if ("RESERVE".equals(receipt.binding().action())) { root.setStatus("CANCELLED");
                        AppointmentPersistence.require(db.roots.updateById(root) == 1); }
                // 这次变更没成：修订以资源拒绝结束、放开在途闸门；原因码记操作的结果（待释放与否）
                var revision = db.arrangements.selectByChangeForUpdate(root.getEntityNo(), root.getStoreNo(),
                        op.getOperationNo());
                AppointmentPersistence.require(revision != null && db.arrangements.settle(root.getEntityNo(),
                        root.getStoreNo(), op.getOperationNo(), revision.getVersion(),
                        BtyAppointmentArrangement.REJECTED, op.getState(), null, op.getActorNo(),
                        AppointmentPersistence.now()) == 1);
            }
            db.saveLegacyOperation(op);
            String state = op.getState();
            String appointmentState = root.getStatus();
            String requestId = MDC.get("requestId");
            AfterCommit.run("beauty.appointment.operation_committed", () -> LOG.info(
                    "beauty.appointment.operation_committed requestId={} operationNo={} appointmentNo={}"
                            + " operationState={} appointmentState={}",
                    requestId, operation.getOperationNo(), operation.getAppointmentNo(), state, appointmentState));
            return null;
        });
    }
    /**
     * 这次变更生效：在途那一版改为生效、写上占用，预约单的当前版本指向它，此前生效的各版标为被取代
     * （§2.6 第 4–6 项 4-4b-2，取代当前行）。返回这一版。
     */
    private BtyAppointmentArrangement confirmChange(BtyAppointment root, BtyAppointmentOperation op, String hold) {
        var revision = db.arrangements.selectByChangeForUpdate(root.getEntityNo(), root.getStoreNo(),
                op.getOperationNo());
        AppointmentPersistence.require(revision != null
                && BtyAppointmentArrangement.APPLYING.equals(revision.getStatus()));
        if (hold != null) { revision.setHoldNo(hold); }
        revision.setStatus(BtyAppointmentArrangement.CONFIRMED);
        AppointmentPersistence.require(db.arrangements.updateById(revision) == 1);
        db.arrangements.supersedeBefore(root.getEntityNo(), root.getStoreNo(), root.getAppointmentNo(),
                revision.getArrangementRevision(), op.getActorNo(), AppointmentPersistence.now());
        root.setCurrentRevision(revision.getArrangementRevision());
        return revision;
    }
    private void arrange(BtyAppointment root, BtyAppointmentOperation op, String hold) {
        var p = confirmChange(root, op, hold);
        var snapshot = db.json.readValue(p.getSnapshot(), AppointmentMatching.Snapshot.class);
        db.items.cancelConfirmed(root.getEntityNo(), root.getAppointmentNo());
        int index = 0;
        for (var item : snapshot.items()) {
            var row = new BtyAppointmentItem(); row.setEntityNo(root.getEntityNo());
            row.setAppointmentNo(root.getAppointmentNo()); row.setAppointmentItemNo(item.appointmentItemNo());
            row.setSkuNo(item.skuNo()); row.setDefinitionVersionNo(item.definitionVersionNo());
            row.setQty(BigDecimal.valueOf(item.qty())); row.setUom("COUNT"); row.setSequenceNo(index++);
            row.setExecutionSnapshot(db.json.writeValueAsString(item)); db.items.insert(row);
        }
        // 人员安排就在这一版的快照里（snapshot.assignments），不再另存安排行（TDD §2.6 第 7 项）
        root.setStartAt(p.getStartAt()); root.setEndAt(p.getEndAt()); root.setPolicyVersionNo(p.getPolicyVersionNo());
    }
    /** 命令已对账（宿主成功或拒绝），终态回执摘要已记。 */
    static boolean settled(BtyAppointmentCommand command) {
        return BtyAppointmentCommand.SUCCEEDED.equals(command.getStatus())
                || BtyAppointmentCommand.REJECTED.equals(command.getStatus());
    }
    /** 命令受理请求里冻结的资源计划。 */
    String frozenPlan(BtyAppointmentCommand command) {
        return db.json.readValue(command.getAcceptPayload(), ResourceBookingPort.Accept.class).frozenPayload();
    }
}
