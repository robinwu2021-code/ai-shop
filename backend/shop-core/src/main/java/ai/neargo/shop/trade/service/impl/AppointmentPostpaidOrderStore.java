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
import javax.sql.DataSource;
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
    private final ObjectMapper json;

    public AppointmentPostpaidOrderStore(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) DataSource source,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier("coreDocumentNumberCoordinator") DocumentNumberCoordinator numbers,
            MerchantQueryPort merchants, MarketPort markets, MerchantOperatorAccessPort access,
            StoreOwnershipWritePort ownership, ObjectMapper json) {
        this.trade = new JdbcTemplate(source);
        this.writes = new TransactionTemplate(manager);
        this.numbers = numbers;
        this.merchants = merchants;
        this.markets = markets;
        this.access = access;
        this.ownership = ownership;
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

    private record StoredUnit(String unitNo, String bindingNo, long bindingRevision, String taskNo,
            String orderNo, String subOrderNo, long orderItemId, String executionSnapshot) {}

    private record AppointmentLine(String buyerNo, String guestNo, String subOrderNo,
            String skuNo, String definitionVersionNo, String snapshot) {}
}
