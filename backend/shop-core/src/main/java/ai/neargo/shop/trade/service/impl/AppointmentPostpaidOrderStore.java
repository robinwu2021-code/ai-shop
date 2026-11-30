package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.numbering.DocumentSource;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.trade.AppointmentPostpaidAdmissionPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Owns unpaid order placement against the original confirmed appointment quote. */
@Component
public final class AppointmentPostpaidOrderStore implements AppointmentPostpaidAdmissionPort {
    private static final String ADMISSION_KIND = "SERVICE_POSTPAY";
    private static final String CALLER = "BEAUTY";
    private static final String USER = "USER";
    private static final String GUEST = "GUEST";
    private static final String COUNT_UNIT = "COUNT";
    private static final String SERVICE_CATEGORY = "SERVICE";
    private static final String STORE_ORDER = "STORE_ORDER";
    private static final String PENDING = "PENDING";
    private static final String PREPARED = "PREPARED";
    private static final String DOING = "DOING";
    private static final String PAYMENT_CONFIRMED = "CONFIRMED";
    private static final long INITIAL_BINDING_REVISION = 1L;
    private static final int POSTPAID_LIFECYCLE = 3;

    private final JdbcTemplate trade;
    private final TransactionTemplate writes;
    private final DocumentNumberCoordinator numbers;
    private final MerchantQueryPort merchants;
    private final MarketPort markets;
    private final MerchantOperatorAccessPort access;
    private final StoreOwnershipWritePort ownership;
    private final ObjectProvider<ResourceBookingPort> resources;
    private final ObjectProvider<PersonnelOperatorFactsPort> personnel;
    private final ObjectMapper json;

    public AppointmentPostpaidOrderStore(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers,
            MerchantQueryPort merchants, MarketPort markets, MerchantOperatorAccessPort access,
            StoreOwnershipWritePort ownership, ObjectProvider<ResourceBookingPort> resources,
            ObjectProvider<PersonnelOperatorFactsPort> personnel, ObjectMapper json) {
        this.trade = new JdbcTemplate(source);
        this.writes = new TransactionTemplate(manager);
        this.numbers = numbers;
        this.merchants = merchants;
        this.markets = markets;
        this.access = access;
        this.ownership = ownership;
        this.resources = resources;
        this.personnel = personnel;
        this.json = json;
    }

    /** The server supplies the current work-order scope and the original arrangement revision. */
    public record Placement(String entityNo, String storeNo, String appointmentNo, String appointmentItemNo,
            String workOrderNo, long arrangementRevision) {
        public Placement {
            for (String value : new String[] {entityNo, storeNo, appointmentNo, appointmentItemNo, workOrderNo}) {
                if (value == null || value.isBlank() || value.length() > 32 || !value.equals(value.strip())) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
            }
            if (arrangementRevision < 1) throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    public record Result(String orderNo, String subOrderNo, String serviceLineNo, long orderItemId,
            long amountMinor, String currency) {}

    /** Facts supplied by the beauty task owner after authorizing the actual assigned operator. */
    public record TaskAdmission(String taskNo, String skuNo, String definitionVersionNo, String executionSnapshot) {
        public TaskAdmission {
            for (String value : new String[] {taskNo, skuNo, definitionVersionNo}) {
                if (!nonblank(value) || value.length() > 32 || !value.equals(value.strip())) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
            }
            if (!nonblank(executionSnapshot) || executionSnapshot.length() > 262144) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        }
    }

    public record Admission(Result order, String unitNo, String bindingNo, long bindingRevision) {}

    public Result place(Placement request) {
        return inPlacement(request, (actor, order) -> order);
    }

    @Override
    public Original admit(Request request) {
        var actor = SecurityUtils.requireUser();
        if (!request.scope().tenantNo().equals(actor.tenantNo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        var result = admit(new Placement(request.scope().entityNo(), request.scope().storeNo(),
                        request.appointmentNo(), request.appointmentItemNo(), request.workOrderNo(),
                        request.arrangementRevision()),
                new TaskAdmission(request.taskNo(), request.skuNo(), request.definitionVersionNo(),
                        request.executionSnapshot()));
        var order = result.order();
        return new Original(order.orderNo(), order.subOrderNo(), order.serviceLineNo(), order.orderItemId(),
                result.unitNo(), result.bindingNo(), result.bindingRevision(), order.amountMinor(), order.currency());
    }

    @Override
    public ExecutionAttempt reserveExecution(Start start) {
        var actor = executionActor(start);
        observeResourceStart(start, actor);
        require(actor.equals(executionActor(start)));
        var scope = start.task().scope();
        return ownership.withStoreLock(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                () -> writes.execute(tx -> {
                    var unit = lockExecutionUnit(start);
                    if (unit.executionNo() != null) return executionAttempt(start, unit).attempt();
                    require(PENDING.equals(unit.state()) && unit.attemptNo() == 0 && unit.startedAt() == null);
                    return insertExecution(start, unit, actor.operatorNo());
                }));
    }

    @Override
    public Started recordStarted(Start start) {
        var actor = executionActor(start);
        var terminal = observeResourceStart(start, actor);
        require("SUCCEEDED".equals(terminal.status()));
        var result = json.readTree(terminal.resultPayload());
        var target = start.accepted().target();
        require("IN_USE".equals(result.path("status").asString())
                && target.holdNo().equals(result.path("holdNo").asString())
                && Math.incrementExact(target.holdVersion()) == result.path("holdVersion").asLong(-1)
                && target.leaseRevision() == result.path("leaseRevision").asLong(-1)
                && Math.incrementExact(terminal.expectedOwnerVersion()) == result.path("ownerRevision").asLong(-1)
                && result.path("actualAt").isString());
        Instant actual = Instant.parse(result.path("actualAt").asString());
        require(actual.getNano() % 1_000_000 == 0);
        require(actor.equals(executionActor(start)));
        var scope = start.task().scope();
        return ownership.withStoreLock(scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                () -> writes.execute(tx -> startExecutionLocked(start, actual, actor.operatorNo())));
    }

    private ResourceBookingPort.Actor executionActor(Start start) {
        var scope = start.task().scope();
        var actor = SecurityUtils.requireUser();
        String realm = actor.realm().name(), kind = actor.subjectKind().name();
        if (!scope.tenantNo().equals(actor.tenantNo()) || !"MERCHANT".equals(realm)
                || !List.of("MCH", "USR").contains(kind)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        var facts = personnel.getIfAvailable();
        if (facts == null) throw BizException.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        var matched = facts.current(new PersonnelOperatorFactsPort.Query(new MerchantOperatorAccessPort.Query(
                scope.tenantNo(), scope.entityNo(), scope.storeNo(), actor.userNo(), realm, kind,
                BizPerms.SERVICE_TASK_SELF)));
        Instant now = Instant.now();
        if (matched == null || matched.personnel() == null || !start.personnelNo().equals(matched.personnel().personnelNo())
                || now.isBefore(matched.personnel().validFrom())
                || matched.personnel().validTo() != null && !now.isBefore(matched.personnel().validTo())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return new ResourceBookingPort.Actor(actor.userNo(), realm, kind);
    }

    private ResourceBookingPort.Receipt observeResourceStart(Start start, ResourceBookingPort.Actor actor) {
        var scope = start.task().scope();
        var accepted = start.accepted();
        var binding = accepted.binding();
        require("ACCEPTED".equals(accepted.status()) && accepted.revision() == 1
                && accepted.resultPayload() == null && accepted.rejectionCode() == null && accepted.target() != null
                && ResourceBookingPort.START_ACTUAL.equals(binding.action())
                && "BEAUTY_APPOINTMENT".equals(binding.sourceType()) && start.task().appointmentNo().equals(binding.sourceNo())
                && scope.tenantNo().equals(binding.tenantNo()) && scope.entityNo().equals(binding.entityNo())
                && scope.storeNo().equals(binding.storeNo()));
        var owner = resources.getIfAvailable();
        if (owner == null || !owner.usesOriginalTargetEvidence()) {
            throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        }
        var observed = owner.queryOriginal(actor, accepted)
                .orElseThrow(() -> BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE));
        require(accepted.equals(observed) || ("SUCCEEDED".equals(observed.status()) && observed.revision() > accepted.revision()
                && accepted.binding().equals(observed.binding()) && accepted.ownerNo().equals(observed.ownerNo())
                && accepted.expectedOwnerVersion() == observed.expectedOwnerVersion()
                && accepted.target().equals(observed.target()) && accepted.frozenPayload().equals(observed.frozenPayload())
                && observed.resultPayload() != null && observed.rejectionCode() == null));
        return observed;
    }

    private ExecutionUnit lockExecutionUnit(Start start) {
        var request = start.task();
        var source = start.admission();
        var scope = request.scope();
        require(source.serviceLineNo().equals(request.appointmentItemNo())
                && source.bindingRevision() == INITIAL_BINDING_REVISION);
        var rows = trade.query("""
                SELECT u.state,u.attempt_no,u.current_execution_no,u.version,u.started_at,u.execution_snapshot
                FROM ord_fulfillment_unit u
                JOIN ord_order o ON o.tenant_no=u.tenant_no AND o.entity_no=u.entity_no
                  AND o.store_no=u.store_no AND o.order_no=u.order_no AND o.deleted=0
                JOIN ord_sub_order s ON s.tenant_no=u.tenant_no AND s.entity_no=u.entity_no AND s.store_no=u.store_no
                  AND s.order_no=u.order_no AND s.sub_order_no=u.sub_order_no AND s.deleted=0
                JOIN ord_item i ON i.tenant_no=u.tenant_no AND i.order_no=u.order_no
                  AND i.sub_order_no=u.sub_order_no AND i.line_no=u.source_line_no
                  AND i.id=u.order_item_id AND i.deleted=0
                JOIN ord_appointment_item ai ON ai.tenant_no=u.tenant_no AND ai.entity_no=u.entity_no
                  AND ai.appointment_item_no=u.appointment_item_no AND ai.sub_order_no=u.sub_order_no AND ai.deleted=0
                JOIN ord_appointment a ON a.tenant_no=u.tenant_no AND a.entity_no=u.entity_no AND a.store_no=u.store_no
                  AND a.appointment_no=ai.appointment_no AND a.work_order_no=u.work_order_no AND a.deleted=0
                WHERE u.tenant_no=? AND u.entity_no=? AND u.store_no=? AND u.unit_no=? AND u.caller=? AND u.deleted=0
                  AND u.order_no=? AND u.sub_order_no=? AND u.source_line_no=? AND u.order_item_id=?
                  AND u.task_no=? AND u.work_order_no=? AND u.binding_no=? AND u.binding_revision=?
                  AND u.sku_no=? AND u.definition_version_no=? AND u.appointment_item_no=?
                  AND u.source_kind=? AND u.unit_ordinal=1 AND u.ordered_units=1 AND u.quantity=1 AND u.uom=?
                  AND u.done_qty=0 AND u.voided_qty=0 AND u.state IN (?,?)
                  AND a.appointment_no=? AND a.hold_no=? AND a.current_revision=? AND a.status='ARRIVED'
                  AND a.checked_in_at IS NOT NULL AND i.sku_no=u.sku_no AND i.qty=1 AND i.amount=?
                  AND o.status=? AND o.paid_at IS NULL AND o.pay_amount=? AND o.currency=? AND o.admission_kind=?
                  AND s.status=? AND s.admission_kind=o.admission_kind AND s.inventory_lifecycle_version=?
                  AND s.pay_mode=? AND s.fulfillment_authority=?
                  AND NOT EXISTS (SELECT 1 FROM ord_payment p WHERE p.tenant_no=u.tenant_no AND p.deleted=0
                       AND p.status=? AND (p.order_no=u.order_no OR p.sub_order_no=u.sub_order_no))
                FOR UPDATE
                """, (rs, n) -> new ExecutionUnit(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getLong(4),
                        rs.getObject(5, LocalDateTime.class), rs.getString(6)),
                scope.tenantNo(), scope.entityNo(), scope.storeNo(), source.unitNo(), CALLER,
                source.orderNo(), source.subOrderNo(), source.serviceLineNo(), source.orderItemId(),
                request.taskNo(), request.workOrderNo(), source.bindingNo(), source.bindingRevision(), request.skuNo(),
                request.definitionVersionNo(), request.appointmentItemNo(), STORE_ORDER, COUNT_UNIT, PENDING, DOING,
                request.appointmentNo(), start.accepted().target().holdNo(), request.arrangementRevision(),
                source.amountMinor(), OrdOrder.WAIT_PAY, source.amountMinor(), source.currency(), ADMISSION_KIND,
                OrdSubOrder.WAIT_PAY, POSTPAID_LIFECYCLE, Mode.POSTPAY.name(), OrdSubOrder.SERVICE_EXECUTION,
                PAYMENT_CONFIRMED);
        require(rows.size() == 1);
        var unit = rows.getFirst();
        require(json.readTree(request.executionSnapshot()).equals(json.readTree(unit.executionSnapshot())));
        return unit;
    }

    private ExecutionAttempt insertExecution(Start start, ExecutionUnit unit, String actor) {
        var scope = start.task().scope();
        var source = start.admission();
        String command = start.accepted().binding().commandNo();
        String number = "EX" + IdempotencyScope.requestHash(ADMISSION_KIND, scope.tenantNo(), source.unitNo(), command)
                .substring(0, 30);
        require(trade.update("""
                INSERT INTO ord_execution (tenant_no,execution_no,unit_no,entity_no,store_no,attempt_no,grant_no,
                    quantity,uom,state,executor_type,executor_no,task_role,work_order_no,source_type,source_no,
                    created_by,updated_by)
                VALUES (?,?,?,?,?,1,?,1,?,?,'PERSON',?,'SERVICE',?,'ORDER',?,?,?)
                """, scope.tenantNo(), number, source.unitNo(), scope.entityNo(), scope.storeNo(), command,
                COUNT_UNIT, PREPARED, start.personnelNo(), start.task().workOrderNo(), source.orderNo(), actor, actor) == 1);
        require(trade.update("""
                UPDATE ord_fulfillment_unit SET current_execution_no=?,attempt_no=1,version=version+1,updated_by=?
                WHERE tenant_no=? AND entity_no=? AND store_no=? AND unit_no=? AND state=? AND version=?
                  AND current_execution_no IS NULL AND attempt_no=0 AND deleted=0
                """, number, actor, scope.tenantNo(), scope.entityNo(), scope.storeNo(), source.unitNo(),
                PENDING, unit.version()) == 1);
        return new ExecutionAttempt(number, source.unitNo(), command);
    }

    private StoredAttempt executionAttempt(Start start, ExecutionUnit unit) {
        var scope = start.task().scope();
        var source = start.admission();
        String command = start.accepted().binding().commandNo();
        require(unit.attemptNo() == 1 && unit.executionNo() != null);
        var rows = trade.query("""
                SELECT execution_no,started_at FROM ord_execution
                WHERE tenant_no=? AND entity_no=? AND store_no=? AND execution_no=? AND unit_no=? AND attempt_no=1
                  AND grant_no=? AND executor_type='PERSON' AND executor_no=? AND task_role='SERVICE'
                  AND work_order_no=? AND source_type='ORDER' AND source_no=? AND quantity=1 AND uom=?
                  AND state=? AND finished_at IS NULL AND deleted=0
                FOR UPDATE
                """, (rs, n) -> new StoredAttempt(new ExecutionAttempt(rs.getString(1), source.unitNo(), command),
                        rs.getObject(2, LocalDateTime.class)), scope.tenantNo(), scope.entityNo(), scope.storeNo(),
                unit.executionNo(), source.unitNo(), command, start.personnelNo(), start.task().workOrderNo(),
                source.orderNo(), COUNT_UNIT, PENDING.equals(unit.state()) ? PREPARED : DOING);
        require(rows.size() == 1 && Objects.equals(unit.startedAt(), rows.getFirst().startedAt()));
        return rows.getFirst();
    }

    private Started startExecutionLocked(Start start, Instant actual, String actor) {
        var unit = lockExecutionUnit(start);
        var original = executionAttempt(start, unit);
        var scope = start.task().scope();
        var at = LocalDateTime.ofInstant(actual, ZoneOffset.UTC);
        if (DOING.equals(unit.state())) {
            require(at.equals(original.startedAt()));
            return new Started(original.attempt(), actual);
        }
        require(original.startedAt() == null);
        require(trade.update("""
                UPDATE ord_execution SET state=?,started_at=?,version=version+1,updated_by=?
                WHERE tenant_no=? AND entity_no=? AND store_no=? AND execution_no=? AND grant_no=?
                  AND state=? AND started_at IS NULL AND deleted=0
                """, DOING, at, actor, scope.tenantNo(), scope.entityNo(), scope.storeNo(), unit.executionNo(),
                original.attempt().commandNo(), PREPARED) == 1);
        require(trade.update("""
                UPDATE ord_fulfillment_unit SET state=?,started_at=?,version=version+1,updated_by=?
                WHERE tenant_no=? AND entity_no=? AND store_no=? AND unit_no=? AND current_execution_no=?
                  AND state=? AND version=? AND started_at IS NULL AND deleted=0
                """, DOING, at, actor, scope.tenantNo(), scope.entityNo(), scope.storeNo(), start.admission().unitNo(),
                unit.executionNo(), PENDING, unit.version()) == 1);
        return new Started(original.attempt(), actual);
    }

    public Admission admit(Placement request, TaskAdmission task) {
        if (!json.readTree(task.executionSnapshot()).isObject()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        try {
            return inPlacement(request, (actor, order) -> admitLocked(request, task, actor, order));
        } catch (DuplicateKeyException collision) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private <T> T inPlacement(Placement request, BiFunction<Actor, Result, T> afterPlacement) {
        var actor = SecurityUtils.requireUser();
        if (!"MAIN".equals(actor.tenantNo()) || !"MERCHANT".equals(actor.realm().name())
                || !List.of("MCH", "USR").contains(actor.subjectKind().name())
                || !access.allowed(new MerchantOperatorAccessPort.Query(actor.tenantNo(), request.entityNo(),
                        request.storeNo(), actor.userNo(), actor.realm().name(), actor.subjectKind().name(),
                        BizPerms.SERVICE_TASK_SELF))) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        var store = merchants.payStoreOf(request.storeNo())
                .filter(s -> request.entityNo().equals(s.entityNo()))
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        String currency = markets.find(store.market()).filter(MarketPort.MarketBrief::enabled)
                .map(MarketPort.MarketBrief::currency)
                .orElseThrow(() -> BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE));
        return numbers.withReservation(Map.of(DocumentType.TRADE_ORDER, 1, DocumentType.TRADE_SUBORDER, 1),
                () -> ownership.withStoreLock(actor.tenantNo(), request.entityNo(), request.storeNo(),
                        () -> writes.execute(status -> {
                            var order = placeLocked(request, actor.tenantNo(), actor.userNo(), store.entityName(), currency);
                            return afterPlacement.apply(new Actor(actor.tenantNo(), actor.userNo()), order);
                        })));
    }

    private Admission admitLocked(Placement p, TaskAdmission task, Actor actor, Result order) {
        String tenant = actor.tenantNo();
        String key = sourceKey(tenant, p);
        var eligible = trade.queryForList("""
                SELECT i.appointment_item_no FROM ord_appointment_item i
                WHERE i.tenant_no=? AND i.entity_no=? AND i.appointment_no=? AND i.appointment_item_no=?
                  AND i.sub_order_no=? AND i.sku_no=? AND i.definition_version_no=? AND i.deleted=0
                  AND NOT EXISTS (SELECT 1 FROM ord_payment r
                     WHERE r.tenant_no=i.tenant_no AND (r.order_no=? OR r.sub_order_no=i.sub_order_no)
                       AND r.status=? AND r.deleted=0)
                """, String.class, tenant, p.entityNo(), p.appointmentNo(), p.appointmentItemNo(),
                order.subOrderNo(), task.skuNo(), task.definitionVersionNo(), order.orderNo(), PAYMENT_CONFIRMED);
        require(eligible.equals(List.of(p.appointmentItemNo())));
        String unitNo = "FU" + key.substring(0, 30);
        String bindingNo = "FB" + IdempotencyScope.requestHash(key, task.taskNo()).substring(0, 30);
        var original = trade.query("""
                SELECT unit_no,binding_no,binding_revision,task_no,order_no,sub_order_no,order_item_id,execution_snapshot
                FROM ord_fulfillment_unit
                WHERE tenant_no=? AND entity_no=? AND store_no=? AND caller=? AND source_line_no=?
                  AND unit_ordinal=1 AND deleted=0
                FOR UPDATE
                """, (rs, n) -> new StoredUnit(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getLong(7), rs.getString(8)),
                tenant, p.entityNo(), p.storeNo(), CALLER, order.serviceLineNo());
        if (!original.isEmpty()) {
            var row = original.getFirst();
            var eligibleUnit = trade.queryForList("""
                    SELECT unit_no FROM ord_fulfillment_unit
                    WHERE tenant_no=? AND entity_no=? AND store_no=? AND unit_no=? AND deleted=0
                      AND state=? AND current_execution_no IS NULL AND attempt_no=0 AND done_qty=0 AND voided_qty=0
                      AND ordered_units=1 AND quantity=1 AND uom=? AND source_kind=? AND source_operation_no=?
                      AND work_order_no=? AND appointment_item_no=? AND sku_no=? AND definition_version_no=?
                    """, String.class, tenant, p.entityNo(), p.storeNo(), row.unitNo(), PENDING, COUNT_UNIT,
                    STORE_ORDER, key.substring(0, 32), p.workOrderNo(), p.appointmentItemNo(), task.skuNo(),
                    task.definitionVersionNo());
            require(row.unitNo().equals(unitNo) && row.bindingNo().equals(bindingNo)
                    && row.bindingRevision() == INITIAL_BINDING_REVISION && row.taskNo().equals(task.taskNo())
                    && row.orderNo().equals(order.orderNo()) && row.subOrderNo().equals(order.subOrderNo())
                    && row.orderItemId() == order.orderItemId()
                    && json.readTree(row.executionSnapshot()).equals(json.readTree(task.executionSnapshot()))
                    && eligibleUnit.equals(List.of(unitNo)));
            return new Admission(order, unitNo, bindingNo, INITIAL_BINDING_REVISION);
        }
        trade.update("""
                INSERT INTO ord_fulfillment_unit (tenant_no,entity_no,store_no,caller,unit_no,
                   source_operation_no,order_no,sub_order_no,source_line_no,order_item_id,
                   unit_ordinal,ordered_units,quantity,uom,task_no,work_order_no,binding_no,binding_revision,
                   state,attempt_no,source_kind,sku_no,definition_version_no,appointment_item_no,
                   execution_snapshot,created_by,updated_by)
                VALUES (?,?,?,?,?,?,?,?,?,?,1,1,1,?,?,?,?,?,?,0,?,?,?,?,?,?,?)
                """, tenant, p.entityNo(), p.storeNo(), CALLER, unitNo, key.substring(0, 32), order.orderNo(),
                order.subOrderNo(), order.serviceLineNo(), order.orderItemId(), COUNT_UNIT, task.taskNo(), p.workOrderNo(),
                bindingNo, INITIAL_BINDING_REVISION, PENDING, STORE_ORDER, task.skuNo(), task.definitionVersionNo(),
                p.appointmentItemNo(), task.executionSnapshot(), actor.userNo(), actor.userNo());
        return new Admission(order, unitNo, bindingNo, INITIAL_BINDING_REVISION);
    }

    private Result placeLocked(Placement p, String tenant, String actor, String entityName, String currency) {
        var rows = trade.query("""
                SELECT a.customer_ref,a.guest_ref,i.sub_order_no,i.sku_no,i.definition_version_no,r.snapshot
                FROM ord_appointment a
                JOIN ord_appointment_item i ON i.tenant_no=a.tenant_no AND i.entity_no=a.entity_no
                  AND i.appointment_no=a.appointment_no AND i.deleted=0
                JOIN ord_appointment_revision r ON r.tenant_no=a.tenant_no AND r.entity_no=a.entity_no
                  AND r.store_no=a.store_no AND r.appointment_no=a.appointment_no
                  AND r.arrangement_revision=a.current_revision AND r.deleted=0
                WHERE a.tenant_no=? AND a.entity_no=? AND a.store_no=? AND a.appointment_no=?
                  AND a.work_order_no=? AND a.current_revision=? AND a.status='ARRIVED'
                  AND a.checked_in_at IS NOT NULL AND a.deleted=0
                  AND r.status='CONFIRMED' AND i.appointment_item_no=? AND i.item_kind='SERVICE'
                  AND i.qty=1 AND i.uom='COUNT' AND i.status IN ('CONFIRMED','CONVERTED')
                FOR UPDATE
                """, (rs, n) -> new AppointmentLine(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getString(5), rs.getString(6)),
                tenant, p.entityNo(), p.storeNo(), p.appointmentNo(), p.workOrderNo(), p.arrangementRevision(),
                p.appointmentItemNo());
        require(rows.size() == 1);
        var line = rows.getFirst();
        String customerKind = line.buyerNo() == null ? GUEST : USER;
        String guestNo = GUEST.equals(customerKind) ? line.guestNo() : null;
        require(nonblank(line.buyerNo()) || nonblank(guestNo));

        var snapshot = json.readTree(line.snapshot());
        var items = snapshot.path("items");
        require(items.isArray() && items.size() == 1);
        var item = items.get(0);
        String goodsNo = item.path("goodsNo").asString();
        long minor = item.path("priceMinor").asLong(-1);
        require(p.appointmentItemNo().equals(item.path("appointmentItemNo").asString())
                && line.skuNo().equals(item.path("skuNo").asString())
                && line.definitionVersionNo().equals(item.path("definitionVersionNo").asString())
                && item.path("qty").isIntegralNumber() && item.path("qty").asInt() == 1
                && goodsNo != null && !goodsNo.isBlank() && goodsNo.length() <= 32
                && item.path("priceMinor").isIntegralNumber() && item.path("priceMinor").canConvertToLong()
                && snapshot.path("priceMinor").isIntegralNumber() && snapshot.path("priceMinor").canConvertToLong()
                && minor >= 0 && minor == snapshot.path("priceMinor").asLong());
        String key = sourceKey(tenant, p);
        if (line.subOrderNo() != null) {
            return read(tenant, p, line, guestNo, customerKind, goodsNo, key, line.subOrderNo(), minor);
        }

        var order = numbers.takeReserved(DocumentType.TRADE_ORDER);
        var sub = numbers.takeReserved(DocumentType.TRADE_SUBORDER);
        trade.update("""
                INSERT INTO ord_order (tenant_no,order_no,user_no,guest_no,customer_kind,identity_revision,
                  entity_no,store_no,caller,operation_no,client_order_no,admission_kind,
                  pay_amount,goods_amount,currency,status,created_by,updated_by)
                VALUES (?,?,?,?,?,1,?,?,?,?,?,?,?,?,?,?,?,?)
                """, tenant, order.value(), line.buyerNo(), guestNo, customerKind,
                p.entityNo(), p.storeNo(), CALLER, key, key, ADMISSION_KIND,
                minor, minor, currency, OrdOrder.WAIT_PAY, actor, actor);
        trade.update("""
                INSERT INTO ord_sub_order (tenant_no,order_no,sub_order_no,user_no,guest_no,customer_kind,
                  identity_revision,entity_no,store_no,entity_name,caller,source_operation_no,admission_kind,
                  fulfillment,fulfillment_authority,inventory_lifecycle_version,pay_mode,traffic_source,
                  goods_amount,pay_amount,status,created_by,updated_by)
                VALUES (?,?,?,?,?,?,1,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, tenant, order.value(), sub.value(), line.buyerNo(), guestNo, customerKind,
                p.entityNo(), p.storeNo(), entityName, CALLER, key.substring(0, 32), ADMISSION_KIND,
                OrdSubOrder.STORE_VERIFY, OrdSubOrder.SERVICE_EXECUTION, POSTPAID_LIFECYCLE,
                Mode.POSTPAY.name(), OrdSubOrder.TRAFFIC_MERCHANT_OWNED, minor, minor, OrdSubOrder.WAIT_PAY,
                actor, actor);
        trade.update("""
                INSERT INTO ord_item (tenant_no,order_no,sub_order_no,line_no,client_line_ref,goods_no,sku_no,
                  supply_store_no,line_kind,qty,sale_quantity,quantity_unit,category_type,price,amount,created_by,updated_by)
                VALUES (?,?,?,?,?,?,?,?,?,1,1,?,?,?,?,?,?)
                """, tenant, order.value(), sub.value(), p.appointmentItemNo(), p.appointmentItemNo(),
                goodsNo, line.skuNo(), p.storeNo(), OrdItem.LINE_SKU, COUNT_UNIT, SERVICE_CATEGORY, minor, minor,
                actor, actor);
        require(trade.update("""
                UPDATE ord_appointment_item SET sub_order_no=?,status='CONVERTED',version=version+1,updated_by=?
                WHERE tenant_no=? AND entity_no=? AND appointment_no=? AND appointment_item_no=?
                  AND sub_order_no IS NULL AND status='CONFIRMED' AND deleted=0
                """, sub.value(), actor, tenant, p.entityNo(), p.appointmentNo(), p.appointmentItemNo()) == 1);
        numbers.bindReserved(new DocumentSource(tenant, "CORE", "TRADE_ORDER", order.value()), order);
        numbers.bindReserved(new DocumentSource(tenant, "CORE", "TRADE_SUBORDER", sub.value()), sub);
        return read(tenant, p, line, guestNo, customerKind, goodsNo, key, sub.value(), minor);
    }

    private Result read(String tenant, Placement p, AppointmentLine line, String guestNo, String customerKind,
            String goodsNo, String key, String subNo, long price) {
        var rows = trade.query("""
                SELECT o.order_no,s.sub_order_no,i.line_no,i.id,i.amount,o.currency,o.user_no,o.guest_no
                FROM ord_order o JOIN ord_sub_order s ON s.tenant_no=o.tenant_no AND s.order_no=o.order_no
                JOIN ord_item i ON i.tenant_no=o.tenant_no AND i.order_no=o.order_no AND i.sub_order_no=s.sub_order_no
                WHERE o.tenant_no=? AND o.entity_no=? AND o.store_no=? AND o.operation_no=? AND o.admission_kind=?
                  AND o.customer_kind=? AND o.deleted=0 AND o.status=?
                  AND o.paid_at IS NULL AND o.pay_deadline_at IS NULL AND o.pay_amount=?
                  AND s.deleted=0 AND s.entity_no=o.entity_no AND s.store_no=o.store_no AND s.sub_order_no=?
                  AND s.admission_kind=o.admission_kind AND s.inventory_lifecycle_version=? AND s.pay_amount=o.pay_amount
                  AND s.status=? AND s.pay_mode=? AND s.fulfillment_authority=? AND s.source_operation_no=?
                  AND (s.user_no <=> o.user_no) AND (s.guest_no <=> o.guest_no) AND s.customer_kind=o.customer_kind
                  AND i.deleted=0 AND i.line_no=? AND i.client_line_ref=i.line_no
                  AND i.supply_store_no=o.store_no AND i.category_type=?
                  AND i.sku_no=? AND i.goods_no=? AND i.qty=1 AND i.price=o.pay_amount AND i.amount=o.pay_amount
                FOR UPDATE
                """, (rs, n) -> {
                    require(Objects.equals(line.buyerNo(), rs.getString(7))
                            && Objects.equals(guestNo, rs.getString(8)));
                    return new Result(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4),
                            rs.getLong(5), rs.getString(6));
                }, tenant, p.entityNo(), p.storeNo(), key, ADMISSION_KIND, customerKind, OrdOrder.WAIT_PAY, price,
                subNo, POSTPAID_LIFECYCLE, OrdSubOrder.WAIT_PAY, Mode.POSTPAY.name(), OrdSubOrder.SERVICE_EXECUTION,
                key.substring(0, 32), p.appointmentItemNo(), SERVICE_CATEGORY, line.skuNo(), goodsNo);
        require(rows.size() == 1);
        return rows.getFirst();
    }

    private static void require(boolean condition) {
        if (!condition) throw BizException.of(ErrorCode.CONFLICT);
    }

    private static boolean nonblank(String number) {
        return number != null && !number.isBlank();
    }

    private static String sourceKey(String tenant, Placement p) {
        return IdempotencyScope.requestHash(ADMISSION_KIND, tenant, p.entityNo(), p.storeNo(),
                p.appointmentNo(), p.appointmentItemNo());
    }

    private record Actor(String tenantNo, String userNo) {}

    private record ExecutionUnit(String state, int attemptNo, String executionNo, long version,
            LocalDateTime startedAt, String executionSnapshot) {}

    private record StoredAttempt(ExecutionAttempt attempt, LocalDateTime startedAt) {}

    private record StoredUnit(String unitNo, String bindingNo, long bindingRevision, String taskNo,
            String orderNo, String subOrderNo, long orderItemId, String executionSnapshot) {}

    private record AppointmentLine(String buyerNo, String guestNo, String subOrderNo,
            String skuNo, String definitionVersionNo, String snapshot) {}
}
