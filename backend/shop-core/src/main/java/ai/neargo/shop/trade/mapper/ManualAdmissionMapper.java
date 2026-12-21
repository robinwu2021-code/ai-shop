package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.spi.trade.ManualServiceAdmissionPort;
import ai.neargo.shop.trade.entity.OrdManualServiceAdmission;
import ai.neargo.shop.trade.entity.OrdManualServiceAdmissionAction;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdCheckoutLine;
import ai.neargo.shop.trade.entity.OrdCheckoutOperation;
import ai.neargo.shop.trade.service.ServiceExecutionService.ExecutionCoordinates;
import ai.neargo.shop.trade.entity.OrdSubOrder;


import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/** Every original receipt lookup is scoped; absence is serialized by the existing order root. */
public interface ManualAdmissionMapper extends TradeTableMapper<OrdManualServiceAdmission> {
    /** Include deleted or duplicate source facts so return routing cannot silently fall back to legacy retail. */
    @Select("SELECT * FROM ord_manual_service_admission WHERE tenant_no='MAIN' AND order_no=#{order} ORDER BY id")
    List<OrdManualServiceAdmission> stockReturnOriginal(@Param("order") String order);

    /** A saved tracked creation intent forbids guessing a missing/nonmanual original owner after a config switch. */
    @Select("SELECT COUNT(*) FROM ord_create_intent WHERE tenant_no='MAIN' AND pay_no=#{order}"
            + " AND reservation_operation_no IS NOT NULL")
    int trackedStockReturnIntent(@Param("order") String order);

    /** Caller already holds this operation after canonical quantity roots; no second source observation is created. */
    @Select("""
            SELECT * FROM ord_checkout_operation WHERE tenant_no='MAIN' AND deleted=0 AND caller='BEAUTY'
              AND operation_no=#{coordinates.sourceOperationNo} AND order_no=#{coordinates.orderNo}
              AND sub_order_no=#{coordinates.subOrderNo} AND entity_no=#{coordinates.scope.entityNo}
              AND store_no=#{coordinates.scope.storeNo}
            """)
    OrdCheckoutOperation executionOperation(@Param("coordinates") ExecutionCoordinates coordinates);

    /** Existing source-line roots serialize absence before any permanent execution rows can be accepted. */
    @Select("""
            SELECT l.* FROM ord_checkout_line l
            WHERE l.tenant_no='MAIN' AND l.caller='BEAUTY' AND l.operation_no=#{coordinates.sourceOperationNo}
              AND l.order_no=#{coordinates.orderNo} AND l.sub_order_no=#{coordinates.subOrderNo} AND l.deleted=0
              AND EXISTS (SELECT 1 FROM ord_checkout_operation o
                WHERE o.tenant_no=l.tenant_no AND o.caller=l.caller AND o.operation_no=l.operation_no
                  AND o.entity_no=#{coordinates.scope.entityNo} AND o.store_no=#{coordinates.scope.storeNo}
                  AND o.order_no=l.order_no AND o.sub_order_no=l.sub_order_no AND o.deleted=0)
            ORDER BY l.source_line_no FOR UPDATE
            """)
    List<OrdCheckoutLine> lockExecutionSourceLines(@Param("coordinates") ExecutionCoordinates coordinates);

    @Select(
            "SELECT * FROM ord_manual_service_admission WHERE tenant_no='MAIN' AND"
                    + " entity_no=#{entity} AND store_no=#{store} AND order_no=#{order} AND deleted=0"
                    + " FOR UPDATE")
    OrdManualServiceAdmission lockByOrder(
            @Param("entity") String entity,
            @Param("store") String store,
            @Param("order") String order);

    @Select(
            "SELECT * FROM ord_manual_service_admission WHERE tenant_no='MAIN' AND"
                    + " entity_no=#{entity} AND store_no=#{store} AND operation_no=#{operation} AND"
                    + " request_key_hash=#{key} AND deleted=0")
    OrdManualServiceAdmission findKey(
            @Param("entity") String entity,
            @Param("store") String store,
            @Param("operation") String operation,
            @Param("key") String key);

    @Select(
            "SELECT * FROM ord_manual_service_admission WHERE tenant_no='MAIN' AND"
                    + " phase='" + ManualServiceAdmissionPort.STOCK_PENDING + "' AND (next_retry_at IS NULL OR"
                    + " next_retry_at<=CURRENT_TIMESTAMP(3)) AND deleted=0 ORDER BY next_retry_at,id"
                    + " LIMIT #{limit}")
    List<OrdManualServiceAdmission> pending(@Param("limit") int limit);

    /** 门店订单已退完、美业那笔收款还没反转的（订单领域 E4，兜底用） */
    @Select("SELECT s.store_order_no FROM ord_store_order s JOIN ord_manual_service_admission d"
            + " ON d.tenant_no=s.tenant_no AND d.sub_order_no=s.store_order_no AND d.deleted=0"
            + " WHERE s.tenant_no='MAIN' AND s.caller='BEAUTY' AND s.status='REFUNDED' AND s.deleted=0"
            + " AND d.phase IN ('" + ManualServiceAdmissionPort.STOCK_PENDING + "','ADMITTED') ORDER BY s.id LIMIT #{limit}")
    List<String> refundedUnreversed(@Param("limit") int limit);

    @Select(
            "SELECT * FROM ord_pay_group WHERE tenant_no='MAIN' AND pay_group_no=#{order} AND deleted=0 FOR"
                    + " UPDATE")
    OrdOrder lockParent(@Param("order") String order);

    @Select(
            "SELECT * FROM ord_store_order WHERE tenant_no='MAIN' AND pay_group_no=#{order} AND deleted=0"
                    + " ORDER BY store_order_no FOR UPDATE")
    List<OrdSubOrder> lockChildren(@Param("order") String order);

    @Select(
            "SELECT * FROM ord_manual_service_admission WHERE tenant_no='MAIN' AND caller=#{caller}"
                    + " AND operation_no=#{operation} AND entity_no=#{entity} AND store_no=#{store} AND"
                    + " deleted=0")
    OrdManualServiceAdmission snapshot(
            @Param("caller") String caller,
            @Param("operation") String operation,
            @Param("entity") String entity,
            @Param("store") String store);

    @Select(
            "SELECT (SELECT COUNT(*) FROM ord_checkout_payment_request WHERE tenant_no='MAIN' AND"
                    + " order_no=#{order} AND deleted=0)+(SELECT COUNT(*) FROM ord_payment_resolution"
                    + " WHERE tenant_no='MAIN' AND pay_no=#{order} AND deleted=0)")
    int financialConflicts(@Param("order") String order);

    /**
     * 订单改造 V4：门店订单上已有的收款（现金流水、出码/链接收款、终端收款，含进行中的）。
     * 出码/链接收款记在 {@code ord_payment}（{@code source='STORE_COLLECT'}），已含在第一项里；旧表 ord_store_collection 已退役。
     */
    @Select(
            "SELECT (SELECT COUNT(*) FROM ord_payment WHERE store_order_no=#{sub} AND deleted=0)"
                    + "+(SELECT COUNT(*) FROM ord_terminal_payment WHERE store_order_no=#{sub} AND deleted=0)")
    int storeOrderMoney(@Param("sub") String sub);

    @Select(
            "SELECT (SELECT COUNT(*) FROM ord_after_sale WHERE tenant_no='MAIN' AND"
                    + " store_order_no=#{sub} AND deleted=0)+(SELECT COUNT(*) FROM ord_store_order WHERE"
                    + " tenant_no='MAIN' AND store_order_no=#{sub} AND open_after_sale_no IS NOT NULL AND"
                    + " deleted=0)")
    int afterSaleConflicts(@Param("sub") String sub);

    /**
     * The exact durable manual declaration, owner mode and expected root version are the transition
     * authority.
     */
    @Update(
            "UPDATE ord_pay_group o SET"
                    + " status='PAID',paid_at=#{received},receipt_provenance='MANUAL_DECLARATION',"
                    + " offline_confirmed_by=#{actor},offline_confirmed_at=#{recorded},"
                    + "updated_at=CURRENT_TIMESTAMP(3),version=version+1"
                    + " WHERE o.tenant_no='MAIN' AND o.pay_group_no=#{order} AND o.deleted=0 AND"
                    + " o.version=#{revision} AND (o.status='" + OrdOrder.WAIT_OFFLINE_PAY + "' OR (o.status='"
                    + OrdOrder.WAIT_PAY + "' AND o.caller='BEAUTY')) AND"
                    + " o.admission_kind='MANUAL_OFFLINE' AND o.pay_channel IS NULL AND o.pay_trade_no"
                    + " IS NULL AND o.points_integrated=0 AND EXISTS (SELECT 1 FROM"
                    + " ord_manual_service_admission d WHERE d.tenant_no=o.tenant_no AND"
                    + " d.order_no=o.pay_group_no AND d.declaration_no=#{declaration} AND"
                    + " d.payload_hash=#{payload} AND d.admission_kind='MANUAL_OFFLINE' AND"
                    + " d.phase='" + ManualServiceAdmissionPort.STOCK_PENDING + "' AND d.order_revision=#{revision} AND"
                    + " d.declared_minor=o.pay_amount AND d.currency=o.currency AND d.deleted=0) AND"
                    + " NOT EXISTS (SELECT 1 FROM ord_checkout_payment_request p WHERE"
                    + " p.tenant_no=o.tenant_no AND p.order_no=o.pay_group_no AND p.deleted=0) AND NOT"
                    + " EXISTS (SELECT 1 FROM ord_payment_resolution p WHERE p.tenant_no=o.tenant_no"
                    + " AND p.pay_no=o.pay_group_no AND p.deleted=0)")
    int confirmParent(
            @Param("order") String order,
            @Param("revision") long revision,
            @Param("declaration") String declaration,
            @Param("payload") String payload,
            @Param("received") long received,
            @Param("recorded") long recorded,
            @Param("actor") String actor);

    /**
     * 订单改造 V4：美业柜台结帐建的门店订单（合并支付单 WAIT_PAY）经通用收款收齐后，按自动记的那笔收款转已付。
     * 条件与 {@link #confirmParent} 相同，只是起点是 WAIT_PAY（不再有 WAIT_OFFLINE_PAY）、只认美业柜台单。
     */
    @Update(
            "UPDATE ord_pay_group o SET"
                    + " status='PAID',paid_at=#{received},receipt_provenance='MANUAL_DECLARATION',"
                    + " offline_confirmed_by=#{actor},offline_confirmed_at=#{recorded},"
                    + "updated_at=CURRENT_TIMESTAMP(3),version=version+1"
                    + " WHERE o.tenant_no='MAIN' AND o.pay_group_no=#{order} AND o.deleted=0 AND"
                    + " o.version=#{revision} AND o.status='" + OrdOrder.WAIT_PAY + "' AND"
                    + " o.admission_kind='MANUAL_OFFLINE' AND o.caller='BEAUTY' AND o.pay_channel IS NULL AND"
                    + " o.pay_trade_no IS NULL AND o.points_integrated=0 AND EXISTS (SELECT 1 FROM"
                    + " ord_manual_service_admission d WHERE d.tenant_no=o.tenant_no AND"
                    + " d.order_no=o.pay_group_no AND d.declaration_no=#{declaration} AND"
                    + " d.payload_hash=#{payload} AND d.admission_kind='MANUAL_OFFLINE' AND"
                    + " d.phase='" + ManualServiceAdmissionPort.STOCK_PENDING + "' AND d.order_revision=#{revision} AND"
                    + " d.declared_minor=o.pay_amount AND d.currency=o.currency AND d.deleted=0) AND"
                    + " NOT EXISTS (SELECT 1 FROM ord_checkout_payment_request p WHERE"
                    + " p.tenant_no=o.tenant_no AND p.order_no=o.pay_group_no AND p.deleted=0) AND NOT"
                    + " EXISTS (SELECT 1 FROM ord_payment_resolution p WHERE p.tenant_no=o.tenant_no"
                    + " AND p.pay_no=o.pay_group_no AND p.deleted=0)")
    int admitStoreOrderParent(
            @Param("order") String order,
            @Param("revision") long revision,
            @Param("declaration") String declaration,
            @Param("payload") String payload,
            @Param("received") long received,
            @Param("recorded") long recorded,
            @Param("actor") String actor);

    @Update(
            "UPDATE ord_store_order s SET"
                    + " status='FULFILLING',updated_at=CURRENT_TIMESTAMP(3),version=version+1 WHERE"
                    + " s.tenant_no='MAIN' AND s.store_order_no=#{sub} AND s.pay_group_no=#{order} AND"
                    + " s.deleted=0 AND s.version=#{revision} AND s.status='WAIT_PAY' AND"
                    + " s.admission_kind='MANUAL_OFFLINE' AND"
                    + " s.fulfillment_authority='SERVICE_EXECUTION' AND s.fulfillment='STORE_VERIFY'"
                    + " AND s.source_operation_no=#{operation} AND s.open_after_sale_no IS NULL AND"
                    + " s.group_no IS NULL AND s.period_no IS NULL AND s.points_deduct=0 AND"
                    + " s.points_deduct_minor=0 AND EXISTS (SELECT 1 FROM ord_manual_service_admission"
                    + " d WHERE d.tenant_no=s.tenant_no AND d.order_no=s.pay_group_no AND"
                    + " d.sub_order_no=s.store_order_no AND d.declaration_no=#{declaration} AND"
                    + " d.payload_hash=#{payload} AND d.phase='" + ManualServiceAdmissionPort.STOCK_PENDING + "' AND"
                    + " d.admission_kind='MANUAL_OFFLINE' AND d.deleted=0)")
    int confirmChild(
            @Param("order") String order,
            @Param("sub") String sub,
            @Param("revision") long revision,
            @Param("operation") String operation,
            @Param("declaration") String declaration,
            @Param("payload") String payload);

    /** A stock observation cannot cross the receipt/order version inspected before owner IO. */
    @Update(
            "UPDATE ord_manual_service_admission d SET"
                    + " phase=#{row.phase},admission_revision=#{row.admissionRevision},"
                    + " stock_outcome=#{row.stockOutcome},stock_state=#{row.stockState},"
                    + "stock_observation_hash=#{row.stockObservationHash},"
                    + " reason_code=#{row.reasonCode},next_retry_at=#{row.nextRetryAt},"
                    + "updated_at=#{row.updatedAt},version=version+1"
                    + " WHERE d.id=#{row.id} AND d.tenant_no='MAIN' AND d.version=#{expected} AND"
                    + " d.order_revision=#{row.orderRevision} AND d.declaration_no=#{row.declarationNo}"
                    + " AND d.payload_hash=#{row.payloadHash} AND d.deleted=0 AND EXISTS (SELECT 1 FROM"
                    + " ord_pay_group o WHERE o.tenant_no=d.tenant_no AND o.pay_group_no=d.order_no AND"
                    + " o.version=d.order_revision AND o.status='PAID' AND"
                    + " o.admission_kind='MANUAL_OFFLINE' AND o.receipt_provenance='MANUAL_DECLARATION'"
                    + " AND o.deleted=0)")
    int advanceAdmission(
            @Param("row") OrdManualServiceAdmission row, @Param("expected") long expected);

    /** Append-only action evidence has no general update API. */
    interface ActionMapper extends TradeTableMapper<OrdManualServiceAdmissionAction> {}
}
