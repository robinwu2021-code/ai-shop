package ai.neargo.shop.food.mapper;

import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.food.dto.ListDiningBatchesQuery;
import ai.neargo.shop.food.entity.FnbOrderBatch;


import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One canonical filter is shared by count/page; batched detail reads are bounded and use the same
 * read snapshot.
 */
public interface DiningBatchQueryMapper extends IndustryTableMapper<FnbOrderBatch>, DishOwnership {
    String FILTER =
            " FROM fnb_order_batch b WHERE b.tenant_no='MAIN' AND b.entity_no=#{entity}"
                    + " AND b.store_no=#{store} AND b.deleted=0"
                    + " <if test='query.originalCheckNo != null'> AND b.check_no=#{query.originalCheckNo}</if>"
                    + " <if test='query.status != null'> AND b.status=#{query.status}</if>"
                    + " <if test='query.businessDate != null'> AND b.business_date=#{query.businessDate}</if>"
                    + " <if test='query.orderSource != null'> AND b.source=#{query.orderSource}</if>"
                    + " <if test='numbers != null'> AND b.batch_no IN " + DishOwnership.NUMBERS + "</if>";

    @Select("<script>SELECT COUNT(*)" + FILTER + "</script>")
    long count(@Param("entity") String entity, @Param("store") String store,
            @Param("query") ListDiningBatchesQuery query, @Param("numbers") List<String> numbers);

    @Select("<script>SELECT b.batch_no,b.store_no,b.check_no AS original_check_no,b.status,b.source"
            + " AS order_source,b.business_date,b.fulfillment,b.pay_mode,b.quote_ref AS"
            + " quote_no,b.quote_hash,b.created_at,b.accepted_at,b.scheduled_at,b.version,"
            + "b.frozen_request,b.table_no" + FILTER
            + " ORDER BY b.created_at DESC,b.batch_no DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<SourceRow> page(@Param("entity") String entity, @Param("store") String store,
            @Param("query") ListDiningBatchesQuery query, @Param("numbers") List<String> numbers,
            @Param("offset") long offset, @Param("size") int size);

    @Select("<script>SELECT check_no FROM fnb_check WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND store_no=#{store} AND deleted=0 AND check_no IN " + DishOwnership.NUMBERS + "</script>")
    List<String> liveChecks(@Param("entity") String entity, @Param("store") String store,
            @Param("numbers") List<String> checks);

    /** 已经移走的菜不能回退到原账单，失效或跨店的目标也不能出现在列表里。 */
    default List<MembershipRow> visible(String entity, String store, List<Owner> owners) {
        var pairs = owners.stream().filter(row -> row.foodLineNo() != null && row.checkNo() != null)
                .map(row -> new MembershipRow(row.batchNo(), row.checkNo())).distinct().toList();
        var numbers = pairs.stream().map(MembershipRow::checkNo).toList();
        var live = new HashSet<>(DishOwnership.collect(numbers, group -> liveChecks(entity, store, group)));
        return pairs.stream().filter(row -> live.contains(row.checkNo())).toList();
    }

    /** 未指定当前账单时，只解本页归属。 */
    default List<MembershipRow> currentChecks(String entity, String store, List<String> numbers) {
        return visible(entity, store, batchOwners(entity, store, numbers));
    }

    /** 是否发生归属变化与目标账单是否可见是两件事，已删菜上的有效归属也算。 */
    @Select("<script>SELECT batch_no FROM fnb_check_batch_membership WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND deleted=0 AND detached_at IS NULL AND batch_no IN " + DishOwnership.NUMBERS
            + " UNION SELECT batch_no FROM fnb_check_line_membership WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND deleted=0 AND active_line_no IS NOT NULL AND batch_no IN " + DishOwnership.NUMBERS
            + " UNION SELECT batch_no FROM fnb_order_line_portion WHERE tenant_no='MAIN' AND entity_no=#{entity}"
            + " AND deleted=0 AND status='ACTIVE' AND batch_no IN " + DishOwnership.NUMBERS + "</script>")
    Set<String> authoritative(@Param("entity") String entity, @Param("numbers") List<String> numbers);

    @Select(
            "<script>SELECT b.batch_no,k.binding_no,k.payment_root_no,k.store_order_no,k.status AS"
                + " binding_status FROM fnb_order_batch b JOIN fnb_core_order_binding k ON"
                + " k.tenant_no=b.tenant_no AND k.entity_no=b.entity_no AND k.batch_no=b.batch_no"
                + " AND k.deleted=0 WHERE b.tenant_no='MAIN' AND b.entity_no=#{entity} AND"
                + " b.store_no=#{store} AND b.deleted=0 AND b.batch_no IN "
                    + DishOwnership.NUMBERS
                    + " ORDER BY b.batch_no,k.binding_no LIMIT 10001</script>")
    List<BindingRow> bindings(
            @Param("entity") String entity,
            @Param("store") String store,
            @Param("numbers") List<String> numbers);

    /** 顾客本人下的先付单；店员代下的（actor_realm=MERCHANT）不算本人下单。 */
    String MINE =
            " FROM fnb_order_batch b WHERE b.tenant_no='MAIN' AND b.buyer_no=#{buyer}"
                    + " AND b.pay_mode='PREPAY' AND b.deleted=0"
                    + " AND (b.actor_realm IS NULL OR b.actor_realm<>'MERCHANT')";

    @Select("SELECT COUNT(*)" + MINE)
    long countMine(@Param("buyer") String buyer);

    @Select(
            "SELECT b.batch_no,b.store_no,b.fulfillment,b.status,b.created_at,b.frozen_request,b.table_no,"
                    + "(SELECT MAX(k.payment_root_no) FROM fnb_core_order_binding k WHERE"
                    + " k.tenant_no=b.tenant_no AND k.entity_no=b.entity_no AND k.batch_no=b.batch_no"
                    + " AND k.deleted=0) AS order_no"
                    + MINE
                    + " ORDER BY b.created_at DESC,b.id DESC LIMIT #{size} OFFSET #{offset}")
    List<MineRow> pageMine(@Param("buyer") String buyer, @Param("offset") long offset, @Param("size") int size);

    record MineRow(
            String batchNo,
            String storeNo,
            String fulfillment,
            String status,
            LocalDateTime createdAt,
            String frozenRequest,
            String tableNo,
            String orderNo) {}

    record SourceRow(
            String batchNo,
            String storeNo,
            String originalCheckNo,
            String status,
            String orderSource,
            LocalDate businessDate,
            String fulfillment,
            String payMode,
            String quoteNo,
            String quoteHash,
            LocalDateTime createdAt,
            LocalDateTime acceptedAt,
            LocalDateTime scheduledAt,
            long version,
            String frozenRequest,
            String tableNo) {}

    record MembershipRow(String batchNo, String checkNo) {}

    record BindingRow(
            String batchNo,
            String bindingNo,
            String paymentRootNo,
            String storeOrderNo,
            String bindingStatus) {}
}
