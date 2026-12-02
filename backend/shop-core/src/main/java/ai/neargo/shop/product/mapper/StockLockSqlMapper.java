package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdStockLock;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 库存锁的特例读法（生成的 {@code CatalogMappers.StockLockMapper} 之外）：按锁号、履约引用、SKU 加锁读整组原始行，
 * 以及镜像证据与交付守卫用的只读查询。加锁读一律按 id 排序，所有持有者用同一个锁序。
 */
public interface StockLockSqlMapper extends ProductTableMapper<PrdStockLock> {

    /**
     * Complete original rows, including settled rows, share one deterministic owner lock order.
     */
    @Select(
            "SELECT * FROM prd_stock_lock WHERE tenant_no='MAIN' AND lock_no=#{order} "
                    + "ORDER BY id FOR UPDATE")
    List<PrdStockLock> lockOriginal(@Param("order") String order);

    /** Native current matching set preserves SQL collation and inherited RR semantics without discovery gaps. */
    @Select("SELECT * FROM prd_stock_lock WHERE tenant_no='MAIN' AND fulfillment_ref=#{ref} "
            + "ORDER BY id FOR UPDATE")
    List<PrdStockLock> lockFulfillmentCurrent(@Param("ref") String ref);

    /** Primary physical scan establishes one current complete removal-root set in original-row-id order. */
    @Select("""
            <script>SELECT * FROM prd_stock_lock FORCE INDEX (PRIMARY) WHERE tenant_no='MAIN' AND sku_no IN
            <foreach collection="skus" item="sku" open="(" separator="," close=")">#{sku}</foreach>
            ORDER BY id FOR UPDATE</script>
            """)
    @Select(value = """
            <script>SELECT * FROM prd_stock_lock WHERE tenant_no='MAIN' AND sku_no IN
            <foreach collection="skus" item="sku" open="(" separator="," close=")">#{sku}</foreach>
            ORDER BY id FOR UPDATE</script>
            """, databaseId = "H2")
    List<PrdStockLock> lockSkuOriginalsCurrent(@Param("skus") List<String> skus);

    /** Plain read for mirror evidence: every original row of one fulfillment, settled and deleted included. */
    @Select("SELECT * FROM prd_stock_lock WHERE fulfillment_ref=#{ref} ORDER BY id")
    List<PrdStockLock> fulfillmentOriginals(@Param("ref") String ref);

    /** Which of the given lock numbers hold this SKU; the delivery guard asks without joining outbox. */
    @Select("""
            <script>SELECT DISTINCT lock_no FROM prd_stock_lock WHERE sku_no=#{sku} AND lock_no IN
            <foreach collection="lockNos" item="no" open="(" separator="," close=")">#{no}</foreach></script>
            """)
    List<String> lockNosHoldingSku(@Param("sku") String sku, @Param("lockNos") java.util.Collection<String> lockNos);
}
