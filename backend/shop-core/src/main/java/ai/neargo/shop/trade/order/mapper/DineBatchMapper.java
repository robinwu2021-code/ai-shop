package ai.neargo.shop.trade.order.mapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.TradeSqlMapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.transaction.annotation.Transactional;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 先吃后付的点菜单（{@code order_kind = DINE_BATCH}）与收它的结帐单。批次号是建点菜单时的幂等键。 */
@Mapper
public interface DineBatchMapper extends TradeSqlMapper {

    /** 还记着未付的点菜单 */
    record Unpaid(Long id, String storeOrderNo, String entityNo, String storeNo, String status, String batchNo,
            LocalDateTime createdAt) { }

    /** 收了某张点菜单的结帐单 */
    record Bill(String batchOrderNo, String billNo) { }

    String COLUMNS = "s.id, s.store_order_no, s.entity_no, s.store_no, s.status, c.idem_key AS batch_no, s.created_at";
    String UNPAID = " s.tenant_no = 'MAIN' AND s.order_kind = 'DINE_BATCH' AND s.pay_state = 'UNPAID' AND s.deleted = 0";

    /** 查 {@code ord_pay_group} 时排除点菜单的支付单：钱由结帐单收，它自己一直是待付款 */
    String NOT_DINE_BATCH_GROUP = "NOT EXISTS (SELECT 1 FROM ord_store_order s"
            + " WHERE s.pay_group_no = ord_pay_group.pay_group_no AND s.order_kind = 'DINE_BATCH')";

    /** 点菜单的合并支付单号，与它的批次号 */
    record BatchRef(String payGroupNo, String batchNo) { }

    /** 这些合并支付单里，自己没收过钱的点菜单 */
    @Select("""
            <script>
            SELECT s.pay_group_no, c.idem_key AS batch_no
              FROM ord_store_order s
              JOIN ord_pay_group g ON g.pay_group_no = s.pay_group_no AND g.paid_at IS NULL
              JOIN ord_create_intent c ON c.pay_no = s.pay_group_no
             WHERE s.tenant_no = 'MAIN' AND s.entity_no = #{entity} AND s.store_no = #{store}
               AND s.order_kind = 'DINE_BATCH' AND s.deleted = 0
               AND s.pay_group_no IN <foreach collection="payGroupNos" item="no" open="(" separator="," close=")">#{no}</foreach>
            </script>
            """)
    List<BatchRef> unpaidBatches(@Param("entity") String entityNo, @Param("store") String storeNo,
            @Param("payGroupNos") Collection<String> payGroupNos);

    /** 这些门店订单里付清过的，退过款的也算 */
    @Select("""
            <script>
            SELECT store_order_no FROM ord_store_order
             WHERE pay_state IN ('PAID','PARTIAL_REFUNDED','REFUNDED')
               AND store_order_no IN <foreach collection="orderNos" item="no" open="(" separator="," close=")">#{no}</foreach>
            </script>
            """)
    List<String> paidOrders(@Param("orderNos") Collection<String> orderNos);

    /** 一张结帐单收的整桌附加费；{@code batchNo} 是它第一行菜的批次 */
    record TableFee(String billNo, String batchNo, String currency, long feeMinor) { }

    /** 这些堂食结帐单里的整桌附加费：没有来源批次的行。没有附加费的不在结果里 */
    @Select("""
            <script>
            SELECT b.store_order_no AS bill_no,
                   (SELECT d.source_batch_no FROM ord_item d WHERE d.store_order_no = b.store_order_no
                     AND d.source_batch_no IS NOT NULL ORDER BY d.id LIMIT 1) AS batch_no,
                   b.currency, SUM(i.amount) AS fee_minor
              FROM ord_store_order b
              JOIN ord_item i ON i.store_order_no = b.store_order_no AND i.source_batch_no IS NULL
             WHERE b.fulfillment = 'DINE_IN'
               AND b.store_order_no IN <foreach collection="billNos" item="no" open="(" separator="," close=")">#{no}</foreach>
             GROUP BY b.store_order_no, b.currency HAVING SUM(i.amount) &gt; 0
             ORDER BY b.store_order_no
            </script>
            """)
    List<TableFee> tableFees(@Param("billNos") Collection<String> billNos);

    /** 结帐单收的那几次点菜里还记着未付的（结帐单的行记着批次号） */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    default List<Unpaid> unpaidOf(String billNo) {
        String store = billStore(billNo);
        return store == null ? List.of() : unpaidForBill(billNo, store);
    }

    @Select("SELECT store_no FROM ord_store_order WHERE store_order_no=#{no} AND tenant_no='MAIN'")
    String billStore(@Param("no") String billNo);

    // 批次号按原表列的排序规则核对，一张单的多行菜只返回一张点菜单。
    @Select("SELECT DISTINCT " + COLUMNS + " FROM ord_store_order s"
            + " JOIN ord_create_intent c ON c.pay_no=s.pay_group_no"
            + " JOIN ord_item i ON i.source_batch_no=c.idem_key WHERE" + UNPAID
            + " AND s.store_no=#{store} AND i.store_order_no=#{no}")
    List<Unpaid> unpaidForBill(@Param("no") String billNo, @Param("store") String store);

    /** 按编号往后取一段 */
    @Select("SELECT " + COLUMNS + " FROM ord_store_order s JOIN ord_create_intent c ON c.pay_no = s.pay_group_no"
            + " WHERE s.id > #{after} AND" + UNPAID + " ORDER BY s.id LIMIT #{limit}")
    List<Unpaid> unpaidAfter(@Param("after") long afterId, @Param("limit") int limit);

    /** 这些点菜单由哪几张已付清的结帐单收（堂食整桌、后付外带） */
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, readOnly = true)
    default List<Bill> paidBillsOf(Collection<String> batchOrderNos) {
        if (batchOrderNos.isEmpty()) return List.of();
        var batches = batchKeys(batchOrderNos);
        if (batches.isEmpty()) return List.of();
        var byKey = batches.stream().collect(Collectors.groupingBy(BatchKey::scope));
        var bills = new LinkedHashSet<Bill>();
        for (var paid : paidKeys(batches.stream().map(BatchKey::batchNo).distinct().toList(),
                batches.stream().map(BatchKey::storeNo).distinct().toList(),
                batches.stream().map(BatchKey::tenantNo).distinct().toList(),
                batches.stream().mapToLong(BatchKey::id).min().orElseThrow())) {
            for (var batch : byKey.getOrDefault(paid.scope(), List.of())) {
                if (paid.id() > batch.id()) bills.add(new Bill(batch.storeOrderNo(), paid.storeOrderNo()));
            }
        }
        return List.copyOf(bills);
    }

    record Scope(String tenant, String store, String batch) {}
    record BatchKey(long id, String storeOrderNo, String tenantNo, String storeNo, String batchNo) {
        Scope scope() { return new Scope(tenantNo, storeNo, batchNo); }
    }

    @Select("""
            <script>
            SELECT s.id,s.store_order_no,s.tenant_no,s.store_no,c.idem_key AS batch_no
              FROM ord_store_order s JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
             WHERE s.store_order_no IN <foreach collection="orderNos" item="no" open="(" separator="," close=")">#{no}</foreach>
               AND s.tenant_no IS NOT NULL AND s.store_no IS NOT NULL AND c.idem_key IS NOT NULL
            </script>
            """)
    List<BatchKey> batchKeys(@Param("orderNos") Collection<String> orderNos);

    @Select("""
            <script>
            SELECT DISTINCT b.id,b.store_order_no,b.tenant_no,b.store_no,i.source_batch_no AS batch_no
              FROM ord_item i JOIN ord_store_order b ON b.store_order_no=i.store_order_no
             WHERE b.id &gt; #{first} AND b.tenant_no IN
               <foreach collection="tenants" item="no" open="(" separator="," close=")">#{no}</foreach>
               AND b.store_no IN <foreach collection="stores" item="no" open="(" separator="," close=")">#{no}</foreach>
               AND b.order_channel='STORE' AND b.order_kind='NORMAL' AND b.fulfillment IN ('DINE_IN','STORE_PICKUP')
               AND b.pay_state IN ('PAID','PARTIAL_REFUNDED','REFUNDED')
               AND i.source_batch_no IN <foreach collection="batches" item="no" open="(" separator="," close=")">#{no}</foreach>
             ORDER BY b.store_order_no
            </script>
            """)
    List<BatchKey> paidKeys(@Param("batches") List<String> batches, @Param("stores") List<String> stores,
            @Param("tenants") List<String> tenants, @Param("first") long first);

    /**
     * 这些点菜单的支付单里，已经由这几张结帐单收的（一批只收了一部分也算）
     *
     * @param currentRead 锁定读，理由见 {@code PurchaseLimitGuard#requireForCreate}
     */
    @Select("""
            <script>
            SELECT c.pay_no FROM ord_create_intent c JOIN ord_item i ON i.source_batch_no = c.idem_key
             WHERE c.pay_no IN <foreach collection="payGroupNos" item="no" open="(" separator="," close=")">#{no}</foreach>
               AND i.store_order_no IN <foreach collection="billNos" item="no" open="(" separator="," close=")">#{no}</foreach>
            <if test="currentRead">FOR UPDATE</if>
            </script>
            """)
    Set<String> billedGroups(@Param("payGroupNos") Collection<String> payGroupNos,
            @Param("billNos") Collection<String> billNos, @Param("currentRead") boolean currentRead);

    /** 只改还记着未付的，所以重复处理时只有第一次算数 */
    @Update("UPDATE ord_store_order SET pay_state = #{state}"
            + " WHERE store_order_no = #{no} AND order_kind = 'DINE_BATCH' AND pay_state = 'UNPAID'")
    int conclude(@Param("no") String batchOrderNo, @Param("state") String payState);
}
