package ai.neargo.shop.beauty.service.impl;

import java.util.function.Function;
import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.entity.BtyAppointmentArrangement;
import ai.neargo.shop.beauty.entity.BtyAppointmentOperation;
import ai.neargo.shop.beauty.entity.BtyGuestClaimReceipt;
import ai.neargo.shop.beauty.entity.BtyServiceExecutionFence;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.entity.BtyServiceTask;
import ai.neargo.shop.beauty.entity.BtyWorkOrder;
import ai.neargo.shop.beauty.entity.BtySourceObservation;
import ai.neargo.shop.beauty.entity.BtySourceAllocationGuard;
import ai.neargo.shop.beauty.entity.BtyAppointment;
import ai.neargo.shop.beauty.entity.BtyTradeBinding;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess.Current;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.policy.ServiceExecutionSchemaVerifier;
import ai.neargo.shop.beauty.service.ServiceTaskExecutionService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.shop.spi.trade.AppointmentPostpaidAdmissionPort;
import ai.neargo.shop.spi.trade.ServiceExecutionContract;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionBinding;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionLookup;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.ExecutionScope;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.Grant;
import ai.neargo.shop.spi.trade.ServiceExecutionPort.PrepareExecution;
import ai.neargo.shop.spi.trade.ServiceExecutionPort;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.FreezeStart;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.IntentState;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.SourceContinuity;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.SourceSuspension;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.StartIntent;
import ai.neargo.shop.spi.trade.ServiceExecutionSourcePort.StartIntentLookup;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;

/** A committed local original precedes every slow owner call; quantity evidence never writes participation. */
public final class ServiceTaskExecutionServiceImpl implements ServiceTaskExecutionService {
    private static final String POSTPAID_START = "POST_START";
    private static final String POSTPAID_START_SCHEMA = "START_POSTPAID_V1";
    private static final String POSTPAID_KIND = "SERVICE_POSTPAY";
    private static final String STORE_ORDER = "STORE_ORDER";
    private static final String POSTPAID_RECEIVED = "RECEIVED";
    private static final String POSTPAID_BOUND = "BOUND";
    private static final String IN_SERVICE = "IN_SERVICE";
    private static final String TASK_PENDING = "PENDING";
    private final AppointmentPersistence db;
    private final ServiceSubmissionQuery query;
    private final ServiceExecutionAccess access;
    private final ServiceExecutionSchemaVerifier schema;
    private final BeautyMappers.SourceObservationMapper observations;
    private final BeautyMappers.SourceAllocationGuardMapper guards;
    private final BeautyMappers.WorkOrderMapper orders;
    private final BeautyMappers.ServiceTaskMapper tasks;
    private final BeautyMappers.TradeBindingMapper bindings;
    private final BeautyMappers.ServiceExecutionFenceMapper fences;
    private final BeautyMappers.ServiceSubmissionMapper submissions;
    private final ObjectProvider<ServiceExecutionPort> owner;
    private final Clock clock;
    private ObjectProvider<ServiceTaskStockPreparationCoordinator> stockObservation;
    private ObjectProvider<AppointmentPostpaidAdmissionPort> postpaidAdmissions;
    private ObjectProvider<ResourceBookingPort> postpaidResources;
    private final BeautyMappers.GuestClaimReceiptMapper claims;

    public ServiceTaskExecutionServiceImpl(AppointmentPersistence db, ServiceSubmissionQuery query,
            ServiceExecutionAccess access, ServiceExecutionSchemaVerifier schema,
            BeautyMappers.SourceObservationMapper observations, BeautyMappers.SourceAllocationGuardMapper guards,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.TradeBindingMapper bindings, BeautyMappers.ServiceExecutionFenceMapper fences,
            BeautyMappers.ServiceSubmissionMapper submissions, BeautyMappers.GuestClaimReceiptMapper claims,
            ObjectProvider<ServiceExecutionPort> owner, Clock clock) {
        this.db = db;
        this.query = query;
        this.access = access;
        this.schema = schema;
        this.observations = observations;
        this.guards = guards;
        this.orders = orders;
        this.tasks = tasks;
        this.bindings = bindings;
        this.fences = fences;
        this.submissions = submissions;
        this.owner = owner;
        this.clock = clock;
        this.claims = claims;
    }

    /**
     * Production configuration attaches the companion observer to this existing candidate lease.
     */
    public void setStockObservationProvider(
            ObjectProvider<ServiceTaskStockPreparationCoordinator> stockObservation) {
        this.stockObservation = Objects.requireNonNull(stockObservation);
    }

    public void setPostpaidAdmissionProvider(ObjectProvider<AppointmentPostpaidAdmissionPort> postpaidAdmissions) {
        this.postpaidAdmissions = Objects.requireNonNull(postpaidAdmissions);
    }

    public void setPostpaidResources(ObjectProvider<ResourceBookingPort> postpaidResources) {
        this.postpaidResources = Objects.requireNonNull(postpaidResources);
    }

    private record PostpaidOriginal(String schema, String actorNamespace, long taskRevision, long scopeRevision,
            AppointmentPostpaidAdmissionPort.Request admission, ExecutionPlan resources) {}

    private record PostpaidJournal(PostpaidOriginal original, AppointmentPostpaidAdmissionPort.Original trade,
            ResourceBookingPort.Receipt resourceStart, AppointmentPostpaidAdmissionPort.ExecutionAttempt execution,
            ResourceSourceAuthorityPort.Decision resourcePermit, AppointmentPostpaidAdmissionPort.Started started) {}

    public record PostpaidPreparation(String submissionNo, AppointmentPostpaidAdmissionPort.Original admission,
            ExecutionPlan resources) {}

    /** Advance the work order only after the resource and trade owners have committed the original START. */
    public AppointmentPostpaidAdmissionPort.Started startPostpaid(PostpaidStart request) {
        var prepared = preparePostpaidStart(request);
        var scope = request.scope();
        var actor = access.requireSelf(scope);
        var accepted = acceptPostpaidResourceStart(scope, prepared, actor);
        var row = db.read(() -> submissions.selectScoped(scope.entityNo(), scope.storeNo(), prepared.submissionNo()));
        var journal = postpaidJournal(row);
        require(accepted.equals(journal.resourceStart()) && actor.namespaceHash().equals(journal.original().actorNamespace()));
        if (journal.started() != null) return journal.started();
        var resourceOwner = postpaidResources == null ? null : postpaidResources.getIfAvailable();
        var tradeOwner = postpaidAdmissions == null ? null : postpaidAdmissions.getIfAvailable();
        if (resourceOwner == null || tradeOwner == null) {
            throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        }
        var terminal = resourceOwner.executeOriginal(new ResourceBookingPort.Actor(actor.identity().actorNo(),
                actor.identity().realm(), actor.identity().subjectKind()), accepted,
                journal.original().resources().holdEvidence().canonicalTerminal());
        require(terminal != null && "SUCCEEDED".equals(terminal.status()) && accepted.binding().equals(terminal.binding()));
        var started = tradeOwner.recordStarted(new AppointmentPostpaidAdmissionPort.Start(journal.original().admission(),
                journal.trade(), accepted, actor.personnel().personnelNo()));
        require(started != null && journal.execution().equals(started.execution()) && started.startedAt() != null);
        access.requireSame(scope, actor);
        return db.industryTx(() -> applyPostpaidStart(prepared.submissionNo(), journal.original(), started, actor));
    }

    private AppointmentPostpaidAdmissionPort.Started applyPostpaidStart(String submissionNo, PostpaidOriginal original,
            AppointmentPostpaidAdmissionPort.Started started, Current actor) {
        var request = original.admission();
        var scope = request.scope();
        var order = orders.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), request.workOrderNo());
        var task = tasks.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), request.taskNo());
        var row = submissions.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), submissionNo);
        var journal = postpaidJournal(row);
        require(original.equals(journal.original()) && original.actorNamespace().equals(actor.namespaceHash())
                && journal.execution() != null && journal.execution().equals(started.execution()));
        if (journal.started() != null) {
            require(started.equals(journal.started()));
            return journal.started();
        }
        require(journal.resourcePermit() != null);
        requireBoundPostpaid(original, actor, journal, order, task);
        String operator = actor.identity().actorNo();
        var now = now();
        var at = LocalDateTime.ofInstant(started.startedAt(), ZoneOffset.UTC);
        require(tasks.changeStatus(scope.entityNo(), scope.storeNo(), request.taskNo(), task.getVersion(),
                journal.trade().bindingRevision(), TASK_PENDING, IN_SERVICE, at, operator, now) == 1);
        require(orders.applyPostpaidStart(scope.entityNo(), scope.storeNo(), request.workOrderNo(),
                original.scopeRevision(), at, operator, now) == 1);
        appendPostpaidEvidence(scope, row, new PostpaidJournal(original, journal.trade(), journal.resourceStart(),
                journal.execution(), journal.resourcePermit(), started), operator);
        return started;
    }

    /** Accept the resource command and persist its exact owner receipt before it may be executed. */
    public ResourceBookingPort.Receipt acceptPostpaidResourceStart(PostpaidStart request) {
        var prepared = preparePostpaidStart(request);
        return acceptPostpaidResourceStart(request.scope(), prepared, access.requireSelf(request.scope()));
    }

    private ResourceBookingPort.Receipt acceptPostpaidResourceStart(ExecutionScope scope,
            PostpaidPreparation prepared, Current actor) {
        var existing = db.read(() -> submissions.selectScoped(scope.entityNo(), scope.storeNo(),
                prepared.submissionNo()));
        var journal = postpaidJournal(existing);
        require(prepared.admission().equals(journal.trade()) && actor.namespaceHash().equals(journal.original().actorNamespace()));
        if (journal.resourceStart() != null) return journal.resourceStart();
        var owner = postpaidResources == null ? null : postpaidResources.getIfAvailable();
        if (owner == null || !owner.usesOriginalTargetEvidence()) {
            throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        }
        var resources = prepared.resources();
        var proof = resources.holdEvidence();
        var hold = proof.hold();
        var action = new ResourceBookingPort.Accept(new ResourceBookingPort.Scope(scope.tenantNo(),
                scope.entityNo(), scope.storeNo()), ResourceBookingPort.START_ACTUAL,
                prepared.submissionNo() + ":" + ResourceBookingPort.START_ACTUAL, proof.binding().sourceType(),
                resources.appointmentNo(), hold.ownerVersion(), hold.sourceRevision(),
                new ResourceBookingPort.Target(hold.holdNo(), hold.version(), hold.leaseRevision()),
                resources.bookingPlan());
        var accepted = owner.accept(new ResourceBookingPort.Actor(actor.identity().actorNo(),
                actor.identity().realm(), actor.identity().subjectKind()), action);
        require(accepted != null && "ACCEPTED".equals(accepted.status()) && accepted.revision() == 1
                && accepted.resultPayload() == null && accepted.rejectionCode() == null
                && proof.canonicalTerminal().ownerNo().equals(accepted.ownerNo())
                && action.scope().tenantNo().equals(accepted.binding().tenantNo())
                && action.scope().entityNo().equals(accepted.binding().entityNo())
                && action.scope().storeNo().equals(accepted.binding().storeNo())
                && action.sourceType().equals(accepted.binding().sourceType())
                && action.sourceNo().equals(accepted.binding().sourceNo())
                && action.action().equals(accepted.binding().action())
                && action.sourceRevision() == accepted.binding().sourceRevision()
                && action.expectedOwnerVersion() == accepted.expectedOwnerVersion()
                && action.target().equals(accepted.target()) && action.frozenPayload().equals(accepted.frozenPayload())
                && resources.bookingPlanHash().equals(accepted.binding().planHash()));
        access.requireSame(scope, actor);
        var tradeOwner = postpaidAdmissions == null ? null : postpaidAdmissions.getIfAvailable();
        if (tradeOwner == null) throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        var execution = tradeOwner.reserveExecution(new AppointmentPostpaidAdmissionPort.Start(
                journal.original().admission(), prepared.admission(), accepted, actor.personnel().personnelNo()));
        require(execution != null && prepared.admission().unitNo().equals(execution.unitNo())
                && accepted.binding().commandNo().equals(execution.commandNo()));
        access.requireSame(scope, actor);
        return db.industryTx(() -> {
            var row = lockBoundPostpaid(journal.original(), prepared.submissionNo(), actor);
            var saved = postpaidJournal(row);
            require(prepared.admission().equals(saved.trade()));
            if (saved.resourceStart() == null) {
                appendPostpaidEvidence(scope, row, new PostpaidJournal(saved.original(), saved.trade(), accepted,
                        execution, null, null), actor.identity().actorNo());
            } else {
                require(accepted.equals(saved.resourceStart()) && execution.equals(saved.execution()));
            }
            return accepted;
        });
    }

    /** Resource-owner callback; only the recorded original and its assigned self can authorize START. */
    public ResourceSourceAuthorityPort.Decision authorizePostpaidResourceStart(
            ResourceSourceAuthorityPort.Request request, boolean freeze) {
        var binding = request.binding();
        require(ResourceBookingPort.START_ACTUAL.equals(binding.action())
                && "BEAUTY_APPOINTMENT".equals(binding.sourceType()));
        var scope = new ExecutionScope(binding.tenantNo(), binding.entityNo(), binding.storeNo());
        var actor = access.requireSelf(scope);
        require(actor.identity().actorNo().equals(request.operatorNo()) && actor.identity().realm().equals(request.realm())
                && actor.identity().subjectKind().equals(request.subjectKind()));
        var appointment = db.root(binding.sourceNo());
        require(scope.entityNo().equals(appointment.getEntityNo()) && scope.storeNo().equals(appointment.getStoreNo())
                && BtyAppointment.ARRIVED.equals(appointment.getStatus()) && appointment.getWorkOrderNo() != null);
        var rows = db.read(() -> submissions.findPostpaidStartCommand(scope.entityNo(), scope.storeNo(),
                appointment.getWorkOrderNo(), binding.commandNo()));
        if (rows.isEmpty()) return pendingResource(binding, ResourceSourceAuthorityPort.State.UNKNOWN);
        require(rows.size() == 1);
        var observed = rows.getFirst();
        var journal = postpaidJournal(observed);
        access.requireSame(scope, actor);
        return db.industryTx(() -> {
            var row = lockBoundPostpaid(journal.original(), observed.getSubmissionNo(), actor);
            var durable = postpaidJournal(row);
            require(durable.resourceStart() != null && durable.resourceStart().binding().equals(binding)
                    && durable.execution() != null && binding.commandNo().equals(durable.execution().commandNo())
                    && durable.trade().unitNo().equals(durable.execution().unitNo())
                    && durable.original().admission().appointmentNo().equals(appointment.getAppointmentNo()));
            if (durable.resourcePermit() != null) return durable.resourcePermit();
            if (!freeze) return pendingResource(binding, ResourceSourceAuthorityPort.State.PENDING);
            var issued = clock.instant().truncatedTo(ChronoUnit.MILLIS);
            var permit = new ResourceSourceAuthorityPort.Decision(binding, ResourceSourceAuthorityPort.State.AUTHORIZED,
                    BizKey.next("BTP"), row.getSubmissionNo(), durable.trade().bindingRevision(), issued,
                    issued.plusSeconds(120), null);
            appendPostpaidEvidence(scope, row, new PostpaidJournal(durable.original(), durable.trade(),
                    durable.resourceStart(), durable.execution(), permit, null), actor.identity().actorNo());
            return permit;
        });
    }

    private BtyServiceSubmission lockBoundPostpaid(PostpaidOriginal original, String submissionNo, Current actor) {
        var request = original.admission();
        var scope = request.scope();
        String entity = scope.entityNo(), store = scope.storeNo();
        var order = orders.selectScopedForUpdate(entity, store, request.workOrderNo());
        var task = tasks.selectScopedForUpdate(entity, store, request.taskNo());
        var row = submissions.selectScopedForUpdate(entity, store, submissionNo);
        var journal = postpaidJournal(row);
        requireBoundPostpaid(original, actor, journal, order, task);
        return row;
    }

    private void requireBoundPostpaid(PostpaidOriginal original, Current actor, PostpaidJournal journal,
            BtyWorkOrder order, BtyServiceTask task) {
        var request = original.admission();
        require(original.equals(journal.original()) && original.actorNamespace().equals(actor.namespaceHash())
                && journal.trade() != null && order != null && task != null && Boolean.FALSE.equals(order.getScopeFrozen())
                && "OPEN".equals(order.getStatus()) && order.getScopeRevision() == original.scopeRevision()
                && request.workOrderNo().equals(task.getWorkOrderNo())
                && task.getVersion() == Math.incrementExact(original.taskRevision())
                && task.getBindingRevision() == journal.trade().bindingRevision()
                && request.executionSnapshot().equals(task.getExecutionSnapshot()));
        requireTask(task);
        requireAssigned(task, actor);
    }

    private void appendPostpaidEvidence(ExecutionScope scope, BtyServiceSubmission row, PostpaidJournal journal,
            String actor) {
        require(submissions.appendPostpaidEvidence(scope.entityNo(), scope.storeNo(), row.getSubmissionNo(),
                row.getVersion(), row.getPayloadHash(), ServiceExecutionContract.canonical(journal), now(), actor) == 1);
    }

    private static ResourceSourceAuthorityPort.Decision pendingResource(ResourceSourceAuthorityPort.Binding binding,
            ResourceSourceAuthorityPort.State state) {
        return new ResourceSourceAuthorityPort.Decision(binding, state, null, null, null, null, null, null);
    }

    /** The trade call follows the committed original. Neither preparing it nor retrying it starts work. */
    public PostpaidPreparation preparePostpaidStart(PostpaidStart request) {
        var scope = request.scope();
        String key = IdempotencyScope.requireKey(request.requestKey());
        var current = access.requireSelf(scope);
        var root = query.root(scope.entityNo(), scope.storeNo(), request.workOrderNo());
        var task = root.tasks().stream().filter(row -> request.taskNo().equals(row.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        requireAssigned(task, current);
        String submissionNo = "PS" + IdempotencyScope.requestHash(scope.tenantNo(), scope.entityNo(),
                scope.storeNo(), task.getTaskNo()).substring(0, 30);
        String keyHash = IdempotencyScope.requestHash(POSTPAID_START, current.namespaceHash(), key);
        var saved = db.read(() -> submissions.selectScoped(scope.entityNo(), scope.storeNo(), submissionNo));
        if (saved != null) {
            var journal = postpaidJournal(saved);
            var original = journal.original();
            require(keyHash.equals(saved.getRequestKeyHash()) && request.workOrderNo().equals(saved.getWorkOrderNo())
                    && request.taskNo().equals(original.admission().taskNo())
                    && scope.equals(original.admission().scope())
                    && original.taskRevision() == request.expectedTaskRevision()
                    && original.scopeRevision() == request.expectedScopeRevision());
            if (journal.trade() != null) {
                return new PostpaidPreparation(submissionNo, journal.trade(), original.resources());
            }
        }
        requireTask(task);
        require(task.getBindingRevision() == 0 && task.getVersion() == request.expectedTaskRevision()
                && root.order().getScopeRevision() == request.expectedScopeRevision());
        var resources = plan(root, task, current);
        var source = resources.holdEvidence().canonicalTerminal();
        require(source != null && resources.bookingPlan().equals(source.frozenPayload()));
        var admission = new AppointmentPostpaidAdmissionPort.Request(scope, request.workOrderNo(), task.getTaskNo(),
                resources.appointmentNo(), resources.appointmentItemNo(), resources.arrangementRevision(),
                task.getSkuNo(), task.getDefinitionVersionNo(), task.getExecutionSnapshot());
        var provider = postpaidAdmissions == null ? null : postpaidAdmissions.getIfAvailable();
        if (provider == null) throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        var original = new PostpaidOriginal(POSTPAID_START_SCHEMA, current.namespaceHash(),
                request.expectedTaskRevision(), request.expectedScopeRevision(), admission, resources);
        access.requireSame(scope, current);
        var durable = db.industryTx(() -> freezePostpaid(root, task, submissionNo, original, keyHash));
        if (durable.trade() != null) {
            return new PostpaidPreparation(submissionNo, durable.trade(), durable.original().resources());
        }
        var authorized = provider.admit(durable.original().admission());
        require(authorized != null && durable.original().admission().appointmentItemNo().equals(authorized.serviceLineNo())
                && authorized.bindingRevision() == 1);
        access.requireSame(scope, current);
        return db.industryTx(() -> recordPostpaidAdmission(submissionNo, durable.original(), authorized,
                current.identity().actorNo()));
    }

    private PostpaidJournal freezePostpaid(ServiceSubmissionQuery.Root root, BtyServiceTask observedTask,
            String submissionNo, PostpaidOriginal original, String keyHash) {
        var request = original.admission();
        String entity = request.scope().entityNo(), store = request.scope().storeNo();
        var order = orders.selectScopedForUpdate(entity, store, request.workOrderNo());
        var task = tasks.selectScopedForUpdate(entity, store, request.taskNo());
        var prior = submissions.selectScopedForUpdate(entity, store, submissionNo);
        if (prior != null) {
            var replay = postpaidJournal(prior);
            require(keyHash.equals(prior.getRequestKeyHash()) && original.equals(replay.original()));
            if (replay.trade() != null) return replay;
        }
        require(order != null && task != null && request.workOrderNo().equals(task.getWorkOrderNo())
                && "OPEN".equals(order.getStatus()) && Boolean.FALSE.equals(order.getScopeFrozen())
                && order.getVersion().equals(root.order().getVersion())
                && order.getScopeRevision() == original.scopeRevision()
                && task.getBindingRevision() == 0 && task.getVersion() == original.taskRevision()
                && observedTask.getExecutionSnapshot().equals(task.getExecutionSnapshot()));
        requireTask(task);
        if (prior != null) return postpaidJournal(prior);
        String payload = ServiceExecutionContract.canonical(original);
        String payloadHash = IdempotencyScope.requestHash(payload);
        var row = new BtyServiceSubmission();
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setSubmissionNo(submissionNo);
        row.setWorkOrderNo(request.workOrderNo());
        row.setAction(POSTPAID_START);
        row.setStatus(POSTPAID_RECEIVED);
        row.setRequestKeyHash(keyHash);
        row.setPayloadHash(payloadHash);
        var journal = new PostpaidJournal(original, null, null, null, null, null);
        row.setFrozenCommand(ServiceExecutionContract.canonical(journal));
        require(submissions.insert(row) == 1);
        return journal;
    }

    private PostpaidPreparation recordPostpaidAdmission(String submissionNo, PostpaidOriginal original,
            AppointmentPostpaidAdmissionPort.Original trade, String actor) {
        var request = original.admission();
        String entity = request.scope().entityNo(), store = request.scope().storeNo();
        var root = orders.selectScopedForUpdate(entity, store, request.workOrderNo());
        var task = tasks.selectScopedForUpdate(entity, store, request.taskNo());
        var row = submissions.selectScopedForUpdate(entity, store, submissionNo);
        var current = postpaidJournal(row);
        require(original.equals(current.original()));
        if (current.trade() != null) {
            require(trade.equals(current.trade()));
            return new PostpaidPreparation(submissionNo, trade, original.resources());
        }
        require(root != null && task != null && request.workOrderNo().equals(task.getWorkOrderNo())
                && Boolean.FALSE.equals(root.getScopeFrozen()) && "OPEN".equals(root.getStatus())
                && root.getScopeRevision() == original.scopeRevision() && task.getVersion() == original.taskRevision()
                && task.getBindingRevision() == 0 && task.getExecutionSnapshot().equals(request.executionSnapshot()));
        requireTask(task);
        insertPostpaidBinding(entity, submissionNo, task, trade);
        var at = now();
        require(tasks.switchBindingRevision(entity, store, task.getTaskNo(), task.getVersion(), 0,
                trade.bindingRevision(), actor, at) == 1);
        require(orders.touchSourceBinding(entity, store, request.workOrderNo(), root.getVersion(),
                original.scopeRevision(), actor, at) == 1);
        require(submissions.recordPostpaidAdmission(entity, store, submissionNo, row.getVersion(),
                row.getPayloadHash(), ServiceExecutionContract.canonical(
                        new PostpaidJournal(original, trade, null, null, null, null)),
                at, actor) == 1);
        return new PostpaidPreparation(submissionNo, trade, original.resources());
    }

    private void insertPostpaidBinding(String entity, String submissionNo, BtyServiceTask task,
            AppointmentPostpaidAdmissionPort.Original trade) {
        String sourceHash = IdempotencyScope.requestHash(POSTPAID_KIND, ServiceExecutionContract.canonical(trade));
        String guardNo = "PG" + IdempotencyScope.requestHash(entity, trade.subOrderNo(),
                trade.serviceLineNo()).substring(0, 30);
        var guard = new BtySourceAllocationGuard();
        guard.setEntityNo(entity);
        guard.setGuardNo(guardNo);
        guard.setSourceKind(STORE_ORDER);
        guard.setSourceNo(trade.subOrderNo());
        guard.setSourceLineRef(trade.serviceLineNo());
        guard.setSourceRevision(trade.bindingRevision());
        guard.setSourceHash(sourceHash);
        guard.setSourceQty(BigDecimal.ONE);
        guard.setAllocatedQty(task.getQty());
        guard.setUom(task.getUom());
        guard.setAdmissionKind(POSTPAID_KIND);
        require(guards.insert(guard) == 1);
        var binding = new BtyTradeBinding();
        binding.setEntityNo(entity);
        binding.setBindingNo(trade.bindingNo());
        binding.setSubmissionNo(submissionNo);
        binding.setTaskNo(task.getTaskNo());
        binding.setBindingRevision(trade.bindingRevision());
        binding.setSourceKind(STORE_ORDER);
        binding.setSourceNo(trade.subOrderNo());
        binding.setSourceLineRef(trade.serviceLineNo());
        binding.setSourceRevision(trade.bindingRevision());
        binding.setSourceSnapshotHash(sourceHash);
        binding.setGuardNo(guardNo);
        binding.setQty(task.getQty());
        binding.setUom(task.getUom());
        binding.setAdmissionKind(POSTPAID_KIND);
        require(bindings.insert(binding) == 1);
    }

    private PostpaidJournal postpaidJournal(BtyServiceSubmission row) {
        require(row != null && POSTPAID_START.equals(row.getAction()));
        var journal = db.json.readValue(row.getFrozenCommand(), PostpaidJournal.class);
        require(journal.original() != null && POSTPAID_START_SCHEMA.equals(journal.original().schema())
                && IdempotencyScope.requestHash(ServiceExecutionContract.canonical(journal.original()))
                        .equals(row.getPayloadHash())
                && (journal.trade() == null ? POSTPAID_RECEIVED : POSTPAID_BOUND).equals(row.getStatus()));
        require((journal.resourceStart() == null) == (journal.execution() == null)
                && (journal.resourcePermit() == null || journal.resourceStart() != null)
                && (journal.started() == null || journal.resourcePermit() != null));
        return journal;
    }

    /** Immutable START envelope is separate from legacy SUBMIT_SOURCE/ADD_SOURCE schema parsers. */
    public record StartCommand(String schema, String requestHash, String requestKeyHash, String bindingHash,
            StartIntent intent, String actionNo, String actionHash) {}

    /** Exact booking bytes/hash and persisted lineage survive selection of the task's original demand groups. */
    public record ExecutionPlan(String schema, String appointmentNo, String appointmentItemNo,
            long arrangementRevision, String arrangementHash, HoldEvidence holdEvidence,
            String bookingPlan, String bookingPlanHash, String taskSnapshotHash, String taskPlan, String taskPlanHash) {}

    @Override
    public ExecutionPreparation prepareTask(FreezeStart request) {
        var intent = freeze(request);
        if (intent.state() == IntentState.REJECTED) {
            return new ExecutionPreparation(intent.binding(), null, "TASK_CHANGED");
        }
        var lookup = new StartIntentLookup(intent.binding());
        var current = access.requireSelf(request.scope());
        authorizeTask(intent.binding(), current);
        var claimed = claim(lookup, current.identity().actorNo());
        if (claimed == null)
            return new ExecutionPreparation(intent.binding(), null, "SOURCE_SUSPENDED");
        var provider = owner.getIfAvailable();
        if (provider == null)
            return new ExecutionPreparation(
                    intent.binding(), null, "RESOURCE_EXECUTION_UNAVAILABLE");
        var command = command(claimed.start());
        Grant grant;
        try {
            grant = provider.prepare(new PrepareExecution(intent.binding(), command.actionNo(),
                    command.requestKeyHash(), command.actionHash()));
        } catch (RuntimeException unavailable) {
            // The committed original and claimed epoch remain; failure is never a fabricated owner
            // rejection.
            return new ExecutionPreparation(
                    intent.binding(), null, "RESOURCE_EXECUTION_UNAVAILABLE");
        }
        access.requireSame(request.scope(), current);
        return apply(claimed, grant, current.identity().actorNo());
    }

    @Override
    public ExecutionPreparation queryTask(StartIntentLookup request) {
        DelegatedIdentityContext.outside();
        schema.requireAvailable();
        var current = access.requireSelf(request.binding().scope());
        authorizeTask(request.binding(), current);
        var claimed = claim(new StartIntentLookup(request.binding()), current.identity().actorNo());
        if (claimed == null)
            return new ExecutionPreparation(request.binding(), null, "SOURCE_SUSPENDED");
        var provider = owner.getIfAvailable();
        if (provider == null)
            return new ExecutionPreparation(
                    request.binding(), null, "RESOURCE_EXECUTION_UNAVAILABLE");
        Grant grant;
        try { grant = provider.query(new ExecutionLookup(request.binding())); }
        catch (RuntimeException unavailable) {
            return new ExecutionPreparation(
                    request.binding(), null, "RESOURCE_EXECUTION_UNAVAILABLE");
        }
        access.requireSame(request.binding().scope(), current);
        return apply(claimed, grant, current.identity().actorNo());
    }

    /** Source SPI entry: no Core IO occurs before or within this short primary transaction. */
    @Override
    public StartIntent freeze(FreezeStart request) {
        DelegatedIdentityContext.outside();
        schema.requireAvailable();
        var current = access.requireSelf(request.scope());
        var candidates = db.read(() -> tasks.selectForWorkOrder(request.scope().entityNo(),
                request.scope().storeNo(), request.workOrderNo()));
        var candidate = candidates.stream().filter(t -> request.taskNo().equals(t.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        var prior = db.read(() -> fences.findTask(request.scope().entityNo(), request.scope().storeNo(), request.taskNo()));
        if (prior == null) requireTask(candidate);
        var root = query.root(request.scope().entityNo(), request.scope().storeNo(), request.workOrderNo());
        var task = root.tasks().stream().filter(t -> request.taskNo().equals(t.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        requireAssigned(task, current);
        var selected = db.read(() -> bindings.selectByTaskRevisions(request.scope().entityNo(),
                request.scope().storeNo(), List.of(request.taskNo()), request.expectedBindingRevision()));
        require(selected.size() == 1);
        var binding = selected.getFirst();
        access.requireSame(request.scope(), current);
        try { return db.industryTx(() -> freezeLocked(request, current, binding)); }
        catch (DuplicateKeyException collision) {
            // Resolve collisions only by complete original replay; never invent success on a losing unit/key.
            return db.industryTx(() -> freezeLocked(request, current, binding));
        }
    }

    private StartIntent freezeLocked(FreezeStart request, Current current, BtyTradeBinding selected) {
        String entity = request.scope().entityNo(), store = request.scope().storeNo();
        var observation = observations.selectCanonicalForUpdate(entity, selected.getSourceNo());
        require(observation != null && store.equals(observation.getStoreNo())
                && "MANUAL_OFFLINE".equals(observation.getAdmissionKind())
                && "STORE_ORDER".equals(observation.getSourceKind())
                && "BEAUTY".equals(observation.getCheckoutCaller()));
        var guard = guards.selectSourceForUpdate(entity, "STORE_ORDER", selected.getSourceNo(),
                selected.getSourceLineRef());
        require(guard != null && guard.getGuardNo().equals(selected.getGuardNo()));
        var order = orders.selectScopedForUpdate(entity, store, request.workOrderNo());
        var task = tasks.selectScopedForUpdate(entity, store, request.taskNo());
        require(order != null && task != null && request.workOrderNo().equals(task.getWorkOrderNo()));
        var prior = fences.findTask(entity, store, request.taskNo());
        if (prior != null) {
            prior = fences.lockOriginal(entity, store, prior.getExecutionNo());
            var start = submissions.selectScopedForUpdate(entity, store, prior.getSubmissionNo());
            var original = command(start);
            require(requestHash(request, current).equals(original.requestHash()));
            requireAssigned(task, current);
            return projection(prior, start, observation);
        }
        require(order.getScopeRevision() == request.expectedScopeRevision() && !order.getScopeFrozen()
                && List.of("OPEN", "IN_SERVICE").contains(order.getStatus())
                && task.getVersion() == request.expectedTaskRevision()
                && task.getBindingRevision() == request.expectedBindingRevision()
                && task.getScopeRevision() <= order.getScopeRevision());
        requireTask(task);
        var root = query.root(entity, store, order.getWorkOrderNo());
        var actual = bindings.selectByTaskRevisions(entity, store, List.of(task.getTaskNo()),
                task.getBindingRevision());
        require(actual.size() == 1);
        var source = actual.getFirst();
        require(source.getBindingNo().equals(selected.getBindingNo()) && source.getVersion().equals(selected.getVersion())
                && "MANUAL_OFFLINE".equals(source.getAdmissionKind())
                && "STORE_ORDER".equals(source.getSourceKind()) && source.getQty().compareTo(BigDecimal.ONE) == 0
                && "COUNT".equals(source.getUom()) && source.getSourceNo().equals(observation.getSourceNo())
                && Objects.equals(source.getManualSourceRevision(), observation.getManualRevision())
                && Objects.equals(source.getManualSourceHash(), observation.getManualHash())
                && Objects.equals(guard.getManualSourceRevision(), observation.getManualRevision())
                && Objects.equals(guard.getManualSourceHash(), observation.getManualHash())
                && "MANUAL_OFFLINE".equals(guard.getAdmissionKind())
                && Objects.equals(source.getCustomerKind(), observation.getCustomerKind())
                && Objects.equals(source.getBuyerNo(), observation.getBuyerNo())
                && Objects.equals(source.getGuestNo(), observation.getGuestNo())
                && Objects.equals(source.getIdentityRevision(), observation.getIdentityRevision())
                && Objects.equals(guard.getCustomerKind(), source.getCustomerKind())
                && Objects.equals(guard.getBuyerNo(), source.getBuyerNo())
                && Objects.equals(guard.getGuestNo(), source.getGuestNo())
                && Objects.equals(guard.getIdentityRevision(), source.getIdentityRevision()));
        require(BtySourceObservation.STATE_READY.equals(observation.getManualState())
                && BtySourceObservation.ADMISSION_ADMITTED.equals(observation.getManualAdmissionState())
                && observation.getManualObservedAt() != null && observation.getManualEpoch() > 0
                && Objects.equals(observation.getManualRevision(), observation.getManualVerifiedRevision())
                && Objects.equals(observation.getManualHash(), observation.getManualVerifiedHash()));
        requireParty(root, observation);
        var lines = db.json.readValue(observation.getManualVerifiedLines(),
                ServiceSourceObservation.ManualQuantityLine[].class);
        var matching = Arrays.stream(lines).filter(l -> source.getSourceLineRef().equals(l.sourceLineNo()))
                .toList();
        require(matching.size() == 1);
        var line = matching.getFirst();
        require(task.getSkuNo().equals(line.skuNo()) && "COUNT".equals(line.uom())
                && line.orderedQuantity() > 0 && line.orderedQuantity() <= 999
                && guard.getSourceQty().compareTo(BigDecimal.valueOf(line.orderedQuantity())) == 0
                && guard.getAllocatedQty().compareTo(BigDecimal.ONE) >= 0);
        require(root.tasks().stream().filter(t -> Objects.equals(t.getAppointmentItemNo(), task.getAppointmentItemNo()))
                .count() == 1);
        var plan = plan(root, task, current);
        String planJson = ServiceExecutionContract.canonical(plan);
        String planHash = planHash(planJson);
        var history = fences.allLineHistory(source.getSourceLineRef());
        var used = new HashSet<Integer>();
        history.forEach(row -> used.add(row.getUnitOrdinal()));
        int ordinal = 1;
        while (ordinal <= line.orderedQuantity() && used.contains(ordinal)) ordinal++;
        if (ordinal > line.orderedQuantity()) throw BizException.of(ErrorCode.CONFLICT);
        String execution = BizKey.next("BTEX"),
                fence = BizKey.next("BTEF"),
                submission = BizKey.next("BTSU");
        String resource = BizKey.next("BTRC"), action = BizKey.next("BTEA");
        String resourceHash =
                IdempotencyScope.requestHash(
                        "BEAUTY_EXECUTION_RESOURCE_V1",
                        execution,
                        resource,
                        planHash,
                        source.getBindingNo(),
                        Integer.toString(ordinal));
        var provisional =
                new ExecutionBinding(
                        request.scope(),
                        "BEAUTY",
                        observation.getCheckoutOperationNo(),
                        observation.getOrderNo(),
                        observation.getSourceNo(),
                        source.getSourceLineRef(),
                        ordinal,
                        order.getWorkOrderNo(),
                        order.getScopeRevision(),
                        task.getTaskNo(),
                        task.getVersion(),
                        source.getBindingNo(),
                        source.getBindingRevision(),
                        execution,
                        1,
                        submission,
                        fence,
                        1,
                        observation.getManualEpoch(),
                        observation.getManualRevision(),
                        observation.getManualHash(),
                        task.getDefinitionVersionNo(),
                        IdempotencyScope.requestHash(task.getExecutionSnapshot()),
                        planHash,
                        "0".repeat(64));
        var binding = withPayload(provisional, ServiceExecutionContract.payloadHash(provisional, current.personnel(),
                current.namespaceHash(), resource, resourceHash));
        var intent = new StartIntent(binding, IntentState.FROZEN, 1, "MANUAL_OFFLINE",
                IdempotencyScope.requestHash("BEAUTY_EXECUTION_PARTY_V1",
                        ServiceExecutionContract.canonical(ServiceSourceObservation.party(observation))),
                current.personnel(), current.namespaceHash(), resource, resourceHash, planJson, planHash,
                continuity(observation, binding, null), null);
        String keyHash =
                IdempotencyScope.requestHash(
                        "BEAUTY_EXECUTION_KEY_V1", current.namespaceHash(), request.requestKey());
        var command =
                new StartCommand(
                        "START_MANUAL_V1",
                        requestHash(request, current),
                        keyHash,
                        ServiceExecutionContract.bindingHash(binding),
                        intent,
                        action,
                        ServiceExecutionContract.actionHash(
                                binding,
                                "PREPARE",
                                action,
                                0,
                                current.namespaceHash(),
                                new StartIntentLookup(binding),
                                null));
        var row = new BtyServiceExecutionFence();
        row.setTenantNo("MAIN");
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setFenceNo(fence);
        row.setExecutionNo(execution);
        row.setSubmissionNo(submission);
        row.setWorkOrderNo(order.getWorkOrderNo());
        row.setTaskNo(task.getTaskNo());
        row.setBindingNo(source.getBindingNo());
        row.setBindingRevision(source.getBindingRevision());
        row.setSourceKind("STORE_ORDER");
        row.setSourceNo(observation.getSourceNo());
        row.setOrderNo(observation.getOrderNo());
        row.setSourceOperationNo(observation.getCheckoutOperationNo());
        row.setSourceLineNo(source.getSourceLineRef());
        row.setUnitOrdinal(ordinal);
        row.setOrderedUnits(line.orderedQuantity());
        row.setQuantity(1);
        row.setUom("COUNT");
        row.setAttemptNo(1);
        row.setManualSourceRevision(binding.sourceRevision());
        row.setManualSourceHash(binding.sourceHash());
        row.setManualSourceEpoch(binding.sourceEpoch());
        row.setInitialTaskRevision(task.getVersion());
        row.setScopeRevision(order.getScopeRevision());
        row.setDefinitionVersionNo(task.getDefinitionVersionNo());
        row.setExecutionSnapshotHash(binding.executionSnapshotHash());
        row.setPlanHash(planHash);
        row.setResourceCommandNo(resource);
        row.setResourceCommandHash(resourceHash);
        row.setBindingHash(command.bindingHash());
        row.setPayloadHash(binding.payloadHash());
        row.setSourceIntentHash(ServiceExecutionContract.intentHash(intent));
        row.setBindingJson(ServiceExecutionContract.bindingJson(binding));
        row.setSourceFenceRevision(1L);
        row.setIntentState(BtyServiceExecutionFence.intentCode(IntentState.FROZEN));
        row.setObservationEpoch(0L);
        row.setNextRetryAt(now());
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedAt(now());
        row.setUpdatedAt(now());
        row.setCreatedBy(current.identity().actorNo());
        row.setUpdatedBy(current.identity().actorNo());
        require(fences.insert(row) == 1);
        var start = new BtyServiceSubmission();
        start.setEntityNo(entity);
        start.setStoreNo(store);
        start.setSubmissionNo(submission);
        start.setWorkOrderNo(order.getWorkOrderNo());
        start.setAction("START");
        start.setRequestKeyHash(keyHash);
        start.setPayloadHash(binding.payloadHash());
        start.setStatus(BtyServiceTask.EXECUTION_PENDING);
        start.setFrozenCommand(ServiceExecutionContract.canonical(command));
        start.setNextRetryAt(now());
        require(submissions.insert(start) == 1);
        return intent;
    }

    /** HUMAN read rechecks live SELF and assignment; ORIGINAL read below never installs an audit actor. */
    @Override
    public StartIntent inspect(StartIntentLookup request) {
        DelegatedIdentityContext.outside();
        var current = access.requireSelf(request.binding().scope());
        authorizeTask(request.binding(), current);
        return inspectOriginal(request);
    }

    @Override
    public StartIntent inspectOriginal(StartIntentLookup request) {
        DelegatedIdentityContext.outside();
        schema.requireAvailable();
        return db.industryTx(() -> {
            var locked = lock(request.binding());
            return projection(locked.fence(), locked.start(), locked.observation());
        });
    }

    /**
     * Trusted local callback uses the existing mandatory source-to-fence lock ordering. No owner IO
     * is allowed.
     */
    public record StockOriginal(
            BtyServiceExecutionFence fence,
            BtyServiceSubmission submission,
            StartCommand command,
            StartIntent currentIntent) {}

    <T> T withStockOriginal(ExecutionBinding binding, Function<StockOriginal, T> action) {
        schema.requireAvailable();
        return db.industryTx(
                () -> {
                    var locked = lock(binding);
                    return action.apply(
                            new StockOriginal(
                                    locked.fence(),
                                    locked.start(),
                                    command(locked.start()),
                                    projection(
                                            locked.fence(), locked.start(), locked.observation())));
                });
    }

    /**
     * Explicit HUMAN recovery may resend only a genuinely missing quantity original and the saved
     * command.
     */
    ExecutionPreparation resumeTask(StartIntentLookup request) {
        var current = access.requireSelf(request.binding().scope());
        authorizeTask(request.binding(), current);
        var claimed = claim(request, current.identity().actorNo());
        if (claimed == null)
            return new ExecutionPreparation(request.binding(), null, "SOURCE_SUSPENDED");
        var provider = owner.getIfAvailable();
        if (provider == null)
            return new ExecutionPreparation(
                    request.binding(), null, "RESOURCE_EXECUTION_UNAVAILABLE");
        Grant grant;
        try {
            grant = provider.queryOriginal(new ExecutionLookup(request.binding()));
        } catch (BizException missing) {
            if (missing.errorCode() != ErrorCode.NOT_FOUND) throw missing;
            access.requireSame(request.binding().scope(), current);
            var saved = command(claimed.start());
            grant =
                    provider.prepare(
                            new PrepareExecution(
                                    request.binding(),
                                    saved.actionNo(),
                                    saved.requestKeyHash(),
                                    saved.actionHash()));
        }
        access.requireSame(request.binding().scope(), current);
        return apply(claimed, grant, current.identity().actorNo());
    }

    private record Locked(BtySourceObservation observation, BtyServiceExecutionFence fence,
            BtyServiceSubmission start) {}

    private Locked lock(ExecutionBinding binding) {
        var scope = binding.scope();
        var observation = observations.selectCanonicalForUpdate(scope.entityNo(), binding.subOrderNo());
        require(observation != null && scope.storeNo().equals(observation.getStoreNo())
                && binding.sourceOperationNo().equals(observation.getCheckoutOperationNo())
                && binding.orderNo().equals(observation.getOrderNo()));
        require(guards.selectSourceForUpdate(scope.entityNo(), "STORE_ORDER", binding.subOrderNo(),
                binding.sourceLineNo()) != null);
        require(orders.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), binding.workOrderNo()) != null);
        require(tasks.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), binding.taskNo()) != null);
        var fence = fences.lockOriginal(scope.entityNo(), scope.storeNo(), binding.executionNo());
        if (fence == null) throw BizException.of(ErrorCode.NOT_FOUND);
        require(fence.getBindingJson().equals(ServiceExecutionContract.bindingJson(binding)));
        var start = submissions.selectScopedForUpdate(scope.entityNo(), scope.storeNo(), fence.getSubmissionNo());
        require(command(start).intent().binding().equals(binding));
        return new Locked(observation, fence, start);
    }

    @Override
    public int recoverPending(int limit) {
        DelegatedIdentityContext.outside();
        if (limit < 1 || limit > 100) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (schema.installation() == ServiceExecutionSchemaVerifier.Installation.ABSENT) return 0;
        schema.requireAvailable();
        var pending = db.read(() -> fences.pendingExecutions(now(), null, 0, limit));
        if (pending.isEmpty()) return 0;
        var provider = owner.getIfAvailable();
        if (provider == null) throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        int examined = 0;
        for (var candidate : pending) {
            var binding =
                    db.json.treeToValue(
                            db.json.readTree(candidate.getBindingJson()).get("binding"),
                            ExecutionBinding.class);
            require(candidate.getBindingHash().equals(ServiceExecutionContract.bindingHash(binding))
                    && candidate.getBindingJson().equals(ServiceExecutionContract.bindingJson(binding)));
            Locked claimed =
                    db.industryTx(
                            () -> {
                                var locked = lock(binding);
                                var row = locked.fence();
                                if (!row.getVersion().equals(candidate.getVersion())
                                        || "REJECTED".equals(row.getIntentState())
                                        || row.getNextRetryAt() != null
                                                && row.getNextRetryAt().isAfter(now())) return null;
                                require(
                                        fences.claimExecutionObservation(
                                                        row,
                                                        now().plusSeconds(30),
                                                        now(),
                                                        "EXECUTION_RECOVERY")
                                                == 1);
                                row.setVersion(Math.addExact(row.getVersion(), 1));
                                row.setObservationEpoch(
                                        Math.addExact(row.getObservationEpoch(), 1));
                                return locked;
                            });
            if (claimed == null) continue;
            try {
                var grant = provider.queryOriginal(new ExecutionLookup(binding));
                apply(claimed, grant, "EXECUTION_RECOVERY");
            } catch (RuntimeException unavailable) {
                // Lease and immutable original remain durable; no prepare/start/release or saved identity replay.
            }
            if (stockObservation != null) {
                var stock = stockObservation.getIfAvailable();
                if (stock != null) {
                    try {
                        stock.queryAcceptedOriginal(binding);
                    } catch (RuntimeException unavailable) {
                        // Same lease already advanced; a damaged companion must not starve later
                        // quantity candidates.
                    }
                }
            }
            examined++;
        }
        return examined;
    }

    private Locked claim(StartIntentLookup request, String actor) {
        return db.industryTx(() -> {
            var locked = lock(request.binding());
            var row = locked.fence();
            if (row.getSuspensionIntentRevision() != null) return null;
            require(fences.claimExecutionObservation(row, now().plusSeconds(30), now(), actor) == 1);
            row.setVersion(row.getVersion() + 1);
            row.setObservationEpoch(row.getObservationEpoch() + 1);
            return locked;
        });
    }

    private ExecutionPreparation apply(Locked claimed, Grant grant, String actor) {
        var binding = command(claimed.start()).intent().binding();
        require(grant != null && binding.equals(grant.binding()));
        return db.industryTx(() -> {
            var locked = lock(binding);
            var row = locked.fence();
            if (!row.getVersion().equals(claimed.fence().getVersion())
                    || !row.getObservationEpoch().equals(claimed.fence().getObservationEpoch())
                    || !row.getSourceFenceRevision().equals(claimed.fence().getSourceFenceRevision())) {
                return new ExecutionPreparation(binding, null, "SOURCE_UNKNOWN");
            }
            require(row.getObservedGrantNo() == null || row.getObservedGrantNo().equals(grant.grantNo()));
            require(row.getObservedGrantRevision() == null || row.getObservedGrantRevision() <= grant.grantRevision());
            require(grant.quantity().orderedUnits() == row.getOrderedUnits()
                    && (grant.state() != ServiceExecutionPort.GrantState.PREPARED || grant.quantity().reservedUnits() > 0));
            if (Objects.equals(row.getObservedGrantRevision(), grant.grantRevision())) {
                require(Objects.equals(row.getObservedGrantState(), BtyServiceExecutionFence.grantCode(grant.state())));
            }
            row.setObservedGrantNo(grant.grantNo());
            row.setObservedGrantRevision(grant.grantRevision());
            row.setObservedGrantState(BtyServiceExecutionFence.grantCode(grant.state()));
            boolean prepared = grant.state() == ServiceExecutionPort.GrantState.PREPARED;
            row.setIntentState(row.getSuspensionIntentRevision() != null ? BtyServiceTask.SUSPEND_REQUESTED
                    : prepared ? BtyServiceTask.PREPARED_OBSERVED : BtyServiceTask.EXECUTION_PENDING);
            row.setNextRetryAt(now().plusSeconds(30));
            row.setUpdatedAt(now());
            row.setUpdatedBy(actor);
            require(fences.applyExecutionObservation(row, row.getVersion(), row.getSourceFenceRevision(),
                    row.getObservationEpoch()) == 1);
            require(submissions.completeExecutionOriginal(row.getEntityNo(), row.getStoreNo(), row.getSubmissionNo(),
                    locked.start().getVersion(), row.getExecutionNo(), row.getBindingHash(), row.getPayloadHash(),
                    row.getSuspensionIntentRevision() != null ? BtyServiceTask.EXECUTION_SUSPENDED
                            : prepared ? BtyServiceTask.EXECUTION_PREPARED : BtyServiceTask.EXECUTION_PENDING,
                    grant.reasonCode(), row.getNextRetryAt(), now(), actor) == 1);
            return new ExecutionPreparation(binding, grant, row.getSuspensionIntentRevision() != null
                    ? "SOURCE_SUSPENDED" : prepared ? null : "SOURCE_UNKNOWN");
        });
    }

    private StartIntent projection(BtyServiceExecutionFence row, BtyServiceSubmission start,
            BtySourceObservation observation) {
        var original = command(start).intent();
        var binding = original.binding();
        require(row.getBindingHash().equals(ServiceExecutionContract.bindingHash(binding))
                && row.getBindingJson().equals(ServiceExecutionContract.bindingJson(binding))
                && row.getSourceIntentHash().equals(ServiceExecutionContract.intentHash(original))
                && row.getResourceCommandNo().equals(original.resourceCommandNo())
                && row.getResourceCommandHash().equals(original.resourceCommandHash())
                && row.getPlanHash().equals(original.frozenPlanHash())
                && row.getPayloadHash().equals(binding.payloadHash()) && row.getPayloadHash().equals(start.getPayloadHash())
                && binding.payloadHash().equals(ServiceExecutionContract.payloadHash(binding, original.personnel(),
                        original.operatorNamespaceHash(), original.resourceCommandNo(), original.resourceCommandHash())));
        SourceSuspension suspension = null;
        if (row.getSuspensionIntentRevision() != null) {
            suspension = new SourceSuspension(row.getFenceNo(), row.getExecutionNo(), row.getBindingHash(),
                    row.getSuspensionIntentRevision(), row.getSuspensionManualEpoch(), row.getSuspensionObservationVersion(),
                    row.getSuspensionObservedRevision(), row.getSuspensionObservedHash(), row.getSuspensionReason(),
                    row.getSuspensionProofHash());
            require(ServiceExecutionContract.suspensionHash(binding, suspension).equals(suspension.proofHash()));
        }
        return new StartIntent(binding, BtyServiceExecutionFence.intentOf(row.getIntentState()), row.getSourceFenceRevision(),
                original.admissionKind(), original.customerPartyDigest(), original.personnel(),
                original.operatorNamespaceHash(), original.resourceCommandNo(), original.resourceCommandHash(),
                original.frozenPlan(), original.frozenPlanHash(), continuity(observation, binding, suspension), suspension);
    }

    private SourceContinuity continuity(BtySourceObservation row, ExecutionBinding binding, SourceSuspension cause) {
        boolean ready = cause == null && "MANUAL_OFFLINE".equals(row.getAdmissionKind())
                && BtySourceObservation.STATE_READY.equals(row.getManualState())
                && BtySourceObservation.ADMISSION_ADMITTED.equals(row.getManualAdmissionState())
                && row.getManualObservedAt() != null && row.getManualEpoch() >= binding.sourceEpoch()
                && Objects.equals(row.getManualRevision(), binding.sourceRevision())
                && Objects.equals(row.getManualVerifiedRevision(), binding.sourceRevision())
                && Objects.equals(row.getManualHash(), binding.sourceHash())
                && Objects.equals(row.getManualVerifiedHash(), binding.sourceHash());
        return new SourceContinuity(
                row.getManualEpoch(),
                row.getVersion(),
                cause != null ? "SUSPENDED" : ready ? "READY_UNCHANGED" : "PENDING",
                row.getManualRevision(),
                row.getManualHash(),
                cause != null ? cause.reasonCode() : ready ? null : "SOURCE_UNKNOWN");
    }

    private ExecutionPlan plan(ServiceSubmissionQuery.Root root, BtyServiceTask task, Current current) {
        requireAssigned(task, current);
        var original = root.original();
        var frozen = original.frozen();
        if (root.order().getAppointmentNo() == null || task.getAppointmentItemNo() == null
                || frozen == null || frozen.holdEvidence() == null) {
            throw BizException.of(
                    ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, "RESOURCE_PLAN_REQUIRED");
        }
        var evidence = frozen.holdEvidence(); var holdBinding = evidence.binding();
        var appointment = db.root(root.order().getAppointmentNo());
        require(appointment != null && root.order().getEntityNo().equals(appointment.getEntityNo())
                && root.order().getStoreNo().equals(appointment.getStoreNo())
                && "ARRIVED".equals(appointment.getStatus())
                && appointment.getHoldNo().equals(evidence.hold().holdNo())
                && "CONFIRMED".equals(evidence.hold().status())
                && "MAIN".equals(holdBinding.tenantNo())
                && root.order().getEntityNo().equals(holdBinding.entityNo())
                && root.order().getStoreNo().equals(holdBinding.storeNo())
                && appointment.getAppointmentNo().equals(holdBinding.sourceNo())
                && "BEAUTY_APPOINTMENT".equals(holdBinding.sourceType())
                && holdBinding.planHash().equals(evidence.hold().planHash())
                && Objects.equals(root.context().getAppointmentArrangementRevision(), evidence.arrangementRevision()));
        var arrangement = db.arrangements.selectOne(Wrappers.<BtyAppointmentArrangement>lambdaQuery()
                .eq(BtyAppointmentArrangement::getTenantNo, "MAIN")
                .eq(BtyAppointmentArrangement::getEntityNo, appointment.getEntityNo())
                .eq(BtyAppointmentArrangement::getAppointmentNo, appointment.getAppointmentNo())
                .eq(BtyAppointmentArrangement::getArrangementRevision, evidence.arrangementRevision()));
        require(arrangement != null && arrangement.getHoldNo().equals(appointment.getHoldNo())
                && evidence.arrangementHash().equals(IdempotencyScope.requestHash(arrangement.getPreviewNo(),
                        arrangement.getHoldNo(), arrangement.getSnapshot())));
        var preview = db.preview(arrangement.getPreviewNo());
        require(preview.getSnapshot().equals(arrangement.getSnapshot())
                && preview.getPlanHash().equals(holdBinding.planHash())
                && ResourcePlanContract.hash(preview.getFrozenPlan()).equals(holdBinding.planHash()));
        boolean canonical = db.revisionOperation(arrangement.getChangeNo());
        require(canonical == (evidence.canonicalTerminal() != null));
        var operation = canonical ? db.revisionOperationOrNull(arrangement.getChangeNo())
                : db.operations.selectOne(Wrappers.<BtyAppointmentOperation>lambdaQuery()
                .eq(BtyAppointmentOperation::getTenantNo, "MAIN")
                .eq(BtyAppointmentOperation::getEntityNo, appointment.getEntityNo())
                .eq(BtyAppointmentOperation::getStoreNo, appointment.getStoreNo())
                .eq(BtyAppointmentOperation::getAppointmentNo, appointment.getAppointmentNo())
                .eq(BtyAppointmentOperation::getPreviewNo, arrangement.getPreviewNo())
                .eq(BtyAppointmentOperation::getState, "SUCCEEDED")
                .in(BtyAppointmentOperation::getAction, "CREATE", "CHANGE", "RECEPTION_CHANGE"));
        require(operation != null && operation.getReceipt() != null
                && appointment.getEntityNo().equals(operation.getEntityNo())
                && appointment.getStoreNo().equals(operation.getStoreNo())
                && appointment.getAppointmentNo().equals(operation.getAppointmentNo())
                && arrangement.getPreviewNo().equals(operation.getPreviewNo())
                && "SUCCEEDED".equals(operation.getState())
                && List.of("CREATE", "CHANGE", "RECEPTION_CHANGE").contains(operation.getAction()));
        var originalReceipt = db.json.readValue(operation.getReceipt(), ResourceBookingPort.Receipt.class);
        var receipt = canonical ? evidence.canonicalTerminal() : originalReceipt;
        if (canonical) {
            require("ACCEPTED".equals(originalReceipt.status()) && receipt.revision() > originalReceipt.revision()
                    && receipt.binding().equals(originalReceipt.binding())
                    && receipt.ownerNo().equals(originalReceipt.ownerNo())
                    && receipt.expectedOwnerVersion() == originalReceipt.expectedOwnerVersion()
                    && Objects.equals(receipt.target(), originalReceipt.target())
                    && receipt.frozenPayload().equals(originalReceipt.frozenPayload()));
            AppointmentCoordinator.verifyPersistedReceipt(db, operation, receipt, true);
        }
        var accept = db.json.readValue(operation.getAcceptPayload(), ResourceBookingPort.Accept.class);
        require("SUCCEEDED".equals(receipt.status()) && receipt.binding().equals(holdBinding)
                && List.of("CONFIRM", "REPLACE").contains(holdBinding.action())
                && receipt.frozenPayload().equals(preview.getFrozenPlan())
                && accept.frozenPayload().equals(receipt.frozenPayload())
                && accept.expectedOwnerVersion() == receipt.expectedOwnerVersion()
                && Objects.equals(accept.target(), receipt.target())
                && accept.sourceRevision() == holdBinding.sourceRevision()
                && evidence.hold().sourceRevision() == holdBinding.sourceRevision());
        var result = db.json.readTree(receipt.resultPayload());
        require(evidence.hold().holdNo().equals(result.path("holdNo").asString())
                && "CONFIRMED".equals(result.path("status").asString())
                && evidence.hold().ownerVersion() == result.path("ownerRevision").asLong());
        var snapshot = db.json.readValue(arrangement.getSnapshot(), AppointmentMatching.Snapshot.class);
        var execution = db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
        require(snapshot.assignments().stream().filter(a -> task.getAppointmentItemNo().equals(a.appointmentItemNo()))
                .toList().equals(execution.assignments()));
        require(snapshot.items().equals(frozen.items()) && snapshot.assignments().equals(original.assignments())
                && snapshot.items().size() == frozen.definitions().size());
        // 人员安排只在修订快照里（TDD §2.6 第 7 项）：上面已核对快照与冻结范围、任务快照一致，不再另比安排行
        // Reconstruct the full original grouping exactly as WorkOrderPreparation, including resource ordinals.
        var reconstructed = new ArrayList<ResourcePlanContract.Demand>();
        var reconstructedQualifications = new ArrayList<ResourcePlanContract.Qualification>();
        for (int i = 0; i < snapshot.items().size(); i++) {
            var item = snapshot.items().get(i);
            var definition = frozen.definitions().get(i);
            require(item.qty() == 1 && item.skuNo().equals(definition.skuNo())
                    && item.definitionVersionNo().equals(definition.definitionVersionNo()));
            for (var rule : definition.requirements()) {
                var assignments = snapshot.assignments().stream()
                        .filter(a -> item.appointmentItemNo().equals(a.appointmentItemNo())
                                && rule.requirementNo().equals(a.requirementNo())).toList();
                require(assignments.size() == rule.qty());
                for (int ordinal = 0; ordinal < assignments.size(); ordinal++) {
                    var assignment = assignments.get(ordinal);
                    require(assignment.startAt().equals(item.serviceStartAt().plusMinutes(rule.offsetMin())
                                    .minusMinutes(definition.bufferBeforeMin()))
                            && assignment.endAt().equals(item.serviceStartAt().plusMinutes(rule.offsetMin()
                                    + rule.durationMin() + definition.bufferAfterMin()))
                            && ("STAFF".equals(rule.resourceType()) == (assignment.personnelNo() != null)));
                    String group =
                            item.appointmentItemNo() + ":" + rule.requirementNo() + ":" + ordinal;
                    reconstructed.add(new ResourcePlanContract.Demand(assignment.resourceNo(), group, 1,
                            List.of(new ResourcePlanContract.Interval(assignment.startAt().toInstant(),
                                    assignment.endAt().toInstant()))));
                    reconstructedQualifications.add(new ResourcePlanContract.Qualification(assignment.resourceNo(),
                            group, assignment.personnelNo() == null ? null : rule.skillGoodsNo(),
                            assignment.personnelNo() == null ? null : item.skuNo(), assignment.personnelNo() != null));
                }
            }
        }
        var all = ResourcePlanContract.decode(preview.getFrozenPlan());
        require(reconstructed.size() == snapshot.assignments().size()
                && all.equals(new ResourcePlanContract.FrozenPlan(reconstructed, reconstructedQualifications)));
        String prefix = task.getAppointmentItemNo() + ":";
        var demands = all.demands().stream().filter(d -> d.sourceLineRef().startsWith(prefix))
                .sorted(Comparator.comparing(ResourcePlanContract.Demand::sourceLineRef)
                        .thenComparing(ResourcePlanContract.Demand::resourceNo)).toList();
        var qualifications = all.qualifications().stream().filter(q -> q.sourceLineRef().startsWith(prefix))
                .sorted(Comparator.comparing(ResourcePlanContract.Qualification::sourceLineRef)
                        .thenComparing(ResourcePlanContract.Qualification::resourceNo)).toList();
        require(!demands.isEmpty() && demands.size() == execution.assignments().size());
        for (var demand : demands) {
            require(demand.quantity() == 1 && demand.intervals().size() == 1
                    && execution.assignments().stream().anyMatch(a -> a.resourceNo().equals(demand.resourceNo())
                            && a.startAt().toInstant().equals(demand.intervals().getFirst().startAt())
                            && a.endAt().toInstant().equals(demand.intervals().getFirst().endAt())));
        }
        String taskPlan = ResourcePlanContract.encode(demands, qualifications);
        return new ExecutionPlan(
                "BEAUTY_EXECUTION_PLAN_V1",
                appointment.getAppointmentNo(),
                task.getAppointmentItemNo(),
                evidence.arrangementRevision(),
                evidence.arrangementHash(),
                evidence,
                preview.getFrozenPlan(),
                holdBinding.planHash(),
                IdempotencyScope.requestHash(task.getExecutionSnapshot()),
                taskPlan,
                ResourcePlanContract.hash(taskPlan));
    }

    private void authorizeTask(ExecutionBinding binding, Current current) {
        var root = query.root(binding.scope().entityNo(), binding.scope().storeNo(), binding.workOrderNo());
        var task = root.tasks().stream().filter(t -> binding.taskNo().equals(t.getTaskNo())).findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        requireAssigned(task, current);
    }

    private void requireAssigned(BtyServiceTask task, Current current) {
        var snapshot = db.json.readValue(task.getExecutionSnapshot(), WorkOrderCoordinator.TaskExecutionSnapshot.class);
        if (snapshot.schemaVersion() != 1) throw BizException.of(ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION);
        if (!"ASSIGNED".equals(snapshot.assignmentState()) || snapshot.assignments() == null
                || snapshot.assignments().isEmpty()) {
            throw BizException.of(
                    ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, "RESOURCE_PLAN_REQUIRED");
        }
        if (!"ASSIGNED".equals(snapshot.assignmentState())
                || snapshot.assignments() == null || snapshot.assignments().isEmpty()
                || snapshot.assignments().stream().noneMatch(a -> task.getAppointmentItemNo() != null
                        && task.getAppointmentItemNo().equals(a.appointmentItemNo())
                        && current.personnel().personnelNo().equals(a.personnelNo()))) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
    }

    private static void requireTask(BtyServiceTask task) {
        try { ServiceExecutionContract.requireTaskQuantity(task.getQty(), task.getUom()); }
        catch (IllegalArgumentException unsupported) {
            throw BizException.of(
                    ErrorCode.CHECKOUT_UNSUPPORTED_SELECTION, "UNSUPPORTED_TASK_QUANTITY");
        }
        require("PENDING".equals(task.getStatus()) && task.getStartedAt() == null
                && task.getDoneQty().signum() == 0 && task.getVoidedQty().signum() == 0);
    }

    private void requireParty(ServiceSubmissionQuery.Root root, BtySourceObservation observation) {
        var context = root.context();
        // Preserve original guest history even after a later claim; never substitute current customer identity.
        if ("USER".equals(context.getIdentityKind())) {
            require("USER".equals(observation.getCustomerKind())
                    && context.getIdentityRef().equals(observation.getBuyerNo()));
        } else if ("GUEST".equals(observation.getCustomerKind())) {
            require(context.getIdentityRef().equals(observation.getGuestNo()));
        } else {
            var receipt = claims.selectOne(Wrappers.<BtyGuestClaimReceipt>lambdaQuery()
                    .eq(BtyGuestClaimReceipt::getTenantNo, "MAIN")
                    .eq(BtyGuestClaimReceipt::getEntityNo, context.getEntityNo())
                    .eq(BtyGuestClaimReceipt::getStoreNo, context.getStoreNo())
                    .eq(BtyGuestClaimReceipt::getGuestNo, context.getIdentityRef())
                    .eq(BtyGuestClaimReceipt::getUserNo, observation.getBuyerNo())
                    .eq(BtyGuestClaimReceipt::getClaimRevision, 2));
            require(
                    "USER".equals(observation.getCustomerKind())
                            && receipt != null
                            && receipt.getOwnerReceiptHash() != null
                            && receipt.getOwnerReceiptHash().matches("[0-9a-f]{64}"));
        }
    }

    private StartCommand command(BtyServiceSubmission row) {
        require(row != null && "START".equals(row.getAction()));
        var command = db.json.readValue(row.getFrozenCommand(), StartCommand.class);
        require("START_MANUAL_V1".equals(command.schema()) && command.intent() != null
                && command.bindingHash().equals(ServiceExecutionContract.bindingHash(command.intent().binding()))
                && command.intent().binding().submissionNo().equals(row.getSubmissionNo())
                && command.requestKeyHash().equals(row.getRequestKeyHash())
                && row.getPayloadHash().equals(command.intent().binding().payloadHash())
                && command.actionHash().equals(ServiceExecutionContract.actionHash(command.intent().binding(),
                        "PREPARE", command.actionNo(), 0, command.intent().operatorNamespaceHash(),
                        new StartIntentLookup(command.intent().binding()), null)));
        return command;
    }

    private static ExecutionBinding withPayload(ExecutionBinding b, String hash) {
        return new ExecutionBinding(b.scope(), b.caller(), b.sourceOperationNo(), b.orderNo(), b.subOrderNo(),
                b.sourceLineNo(), b.unitOrdinal(), b.workOrderNo(), b.scopeRevision(), b.taskNo(), b.taskRevision(),
                b.bindingNo(), b.bindingRevision(), b.executionNo(), b.attemptNo(), b.submissionNo(), b.sourceFenceNo(),
                b.sourceFenceRevision(), b.sourceEpoch(), b.sourceRevision(), b.sourceHash(), b.definitionVersionNo(),
                b.executionSnapshotHash(), b.planHash(), hash);
    }

    private static String planHash(String canonicalPlan) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(
                                            ("BEAUTY_EXECUTION_PLAN_V1\n" + canonicalPlan)
                                                    .getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    private String requestHash(FreezeStart request, Current current) {
        return IdempotencyScope.requestHash("BEAUTY_EXECUTION_FREEZE_V1", current.namespaceHash(),
                ServiceExecutionContract.canonical(request));
    }
    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC); }
    private static void require(boolean condition) {
        if (!condition) throw BizException.of(ErrorCode.CONFLICT);
    }
}
