package ai.neargo.shop.trade.mapper;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.config.TradeSqlMapper;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.service.DeliveryTaskCodes;
import ai.neargo.shop.trade.service.DeliveryTaskCodes.Stage;
import ai.neargo.shop.trade.service.DeliveryTaskCodes.Status;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 商家自送的配送任务（{@code ord_fulfillment} 里自送那一类，TDD-自送配送任务指派）。
 *
 * <p>「一张单同时只有一条进行中」表上没有唯一约束，靠写之前先锁订单行；所以每个写入都要在锁住订单之后调用。
 */
public interface CourierTaskMapper extends TradeSqlMapper {

    /** 认出自送的配送任务，并限定在当前主体、门店之内 */
    String SCOPE = " f.tenant_no='MAIN' AND f.entity_no=#{entity} AND f.store_no=#{store} AND f.deleted=0"
            + " AND f.source_system='" + DeliveryTaskCodes.SOURCE_SYSTEM + "' AND f.source_type='"
            + DeliveryTaskCodes.SOURCE_TYPE + "' AND f.fulfillment_kind='" + DeliveryTaskCodes.KIND + "'";

    /** 任务自己还没走完 */
    String UNFINISHED = " f.status IN ('" + Status.PENDING + "','" + Status.DOING + "')";

    /** 订单还等着送。订单从别的路收尾之后任务就没有必要再做，「待办」与「已收尾」都用这一个条件判 */
    String ORDER_WAITING = " (o.deleted=0 AND o.fulfillment='" + Fulfillments.MERCHANT_DELIVERY
            + "' AND o.status IN ('" + OrdSubOrder.WAIT_FULFILL + "','" + OrdSubOrder.FULFILLING + "'))";

    String FROM_WITH_ORDER = " FROM ord_fulfillment f JOIN ord_store_order o ON o.tenant_no=f.tenant_no"
            + " AND o.entity_no=f.entity_no AND o.store_no=f.store_no AND o.store_order_no=f.store_order_no WHERE"
            + SCOPE;

    String MINE = UNFINISHED + " AND f.rider_ref=CONCAT('" + DeliveryTaskCodes.RIDER_PREFIX + "',#{actor})";

    String VIEW_STATUS = " CASE WHEN" + UNFINISHED + " AND NOT" + ORDER_WAITING + " THEN '" + Status.CLOSED
            + "' ELSE f.status END";

    String STORE_FILTER = "<if test='number!=null'> AND f.store_order_no=#{number}</if>"
            + "<if test='status!=null'> AND" + VIEW_STATUS + "=#{status}</if>";

    /** 查询结果里的一条任务。{@code status} 已按订单状态推导，可能是 {@link Status#CLOSED} */
    record TaskRow(String taskNo, String storeOrderNo, String riderRef, String status, String assignedBy,
                   LocalDateTime assignedAt, LocalDateTime deliveredAt) {}

    @Select("SELECT f.store_order_no,f.status" + FROM_WITH_ORDER + " AND" + MINE + " AND" + ORDER_WAITING
            + " ORDER BY f.id LIMIT 100")
    List<OwnRow> assigned(@Param("entity") String entity, @Param("store") String store, @Param("actor") String actor);

    /** 店员自己的一条待办 */
    record OwnRow(String storeOrderNo, String status) {}

    /** 锁住指派给这个人、订单还等着送的那条任务；没有就是他没有权利动这张单 */
    @Select("SELECT f.id" + FROM_WITH_ORDER + " AND" + MINE + " AND" + ORDER_WAITING
            + " AND f.store_order_no=#{number} FOR UPDATE")
    Long lockAssigned(@Param("entity") String entity, @Param("store") String store,
            @Param("actor") String actor, @Param("number") String number);

    /** 这张单当前没走完的任务，不管订单走到哪一步 */
    @Select("SELECT f.fulfillment_no AS task_no,f.store_order_no,f.rider_ref,f.status,f.created_by AS assigned_by,"
            + "f.created_at AS assigned_at,f.delivered_at FROM ord_fulfillment f WHERE" + SCOPE + " AND" + UNFINISHED
            + " AND f.store_order_no=#{number} ORDER BY f.id DESC LIMIT 1 FOR UPDATE")
    TaskRow lockCurrent(@Param("entity") String entity, @Param("store") String store, @Param("number") String number);

    @Insert("INSERT INTO ord_fulfillment (tenant_no,fulfillment_no,entity_no,store_no,pay_group_no,store_order_no,"
            + "source_system,source_type,source_no,fulfillment_kind,status,stage,rider_ref,deleted,version,created_at,"
            + "created_by,updated_at,updated_by) SELECT o.tenant_no,#{taskNo},o.entity_no,o.store_no,o.pay_group_no,"
            + "o.store_order_no,'" + DeliveryTaskCodes.SOURCE_SYSTEM + "','" + DeliveryTaskCodes.SOURCE_TYPE
            + "',o.store_order_no,'" + DeliveryTaskCodes.KIND + "','" + Status.PENDING + "','" + Stage.ASSIGNED
            + "',CONCAT('" + DeliveryTaskCodes.RIDER_PREFIX + "',#{courier}),0,0,CURRENT_TIMESTAMP,#{operator},"
            + "CURRENT_TIMESTAMP,#{operator} FROM ord_store_order o WHERE o.tenant_no='MAIN' AND o.entity_no=#{entity}"
            + " AND o.store_no=#{store} AND o.store_order_no=#{number} AND o.deleted=0")
    int insert(@Param("entity") String entity, @Param("store") String store, @Param("number") String number,
            @Param("taskNo") String taskNo, @Param("courier") String courier, @Param("operator") String operator);

    @Update("UPDATE ord_fulfillment f SET f.status='" + Status.DOING + "',f.stage='" + Stage.PICKED
            + "',f.actor_no=#{actor},f.version=f.version+1,f.updated_by=#{actor},f.updated_at=CURRENT_TIMESTAMP"
            + " WHERE f.id=#{id} AND" + SCOPE + " AND" + MINE)
    int start(@Param("id") Long id, @Param("entity") String entity, @Param("store") String store,
            @Param("actor") String actor);

    @Update("UPDATE ord_fulfillment f SET f.status='" + Status.DELIVERED + "',f.stage='" + Stage.DELIVERED
            + "',f.delivered_at=CURRENT_TIMESTAMP,f.actor_no=#{actor},f.version=f.version+1,f.updated_by=#{actor},"
            + "f.updated_at=CURRENT_TIMESTAMP WHERE f.id=#{id} AND" + SCOPE + " AND" + MINE)
    int finish(@Param("id") Long id, @Param("entity") String entity,
            @Param("store") String store, @Param("actor") String actor);

    @Update("UPDATE ord_fulfillment f SET f.status='" + Status.CANCELLED + "',f.version=f.version+1,"
            + "f.updated_by=#{operator},f.updated_at=CURRENT_TIMESTAMP WHERE f.fulfillment_no=#{taskNo} AND" + SCOPE
            + " AND" + UNFINISHED)
    int cancel(@Param("entity") String entity, @Param("store") String store, @Param("taskNo") String taskNo,
            @Param("operator") String operator);

    @Select("<script>SELECT f.fulfillment_no AS task_no,f.store_order_no,f.rider_ref," + VIEW_STATUS + " AS status,"
            + "f.created_by AS assigned_by,f.created_at AS assigned_at,f.delivered_at" + FROM_WITH_ORDER
            + STORE_FILTER + " ORDER BY f.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<TaskRow> page(@Param("entity") String entity, @Param("store") String store, @Param("number") String number,
            @Param("status") String status, @Param("size") int size, @Param("offset") long offset);

    @Select("<script>SELECT COUNT(*)" + FROM_WITH_ORDER + STORE_FILTER + "</script>")
    long count(@Param("entity") String entity, @Param("store") String store, @Param("number") String number,
            @Param("status") String status);
}
