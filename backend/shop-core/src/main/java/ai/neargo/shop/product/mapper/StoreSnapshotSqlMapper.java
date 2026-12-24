package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.store.entity.PrdGoods;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 收银机离线快照的商品行（TDD-手持收银机离线同步-第一批）。手写 SQL：增量要带上逻辑删除的行，
 * MyBatis-Plus 的条件查询会自动加 {@code deleted=0}。
 *
 * <p>{@code byKey}：只按 SKU 号翻页（餐饮菜单用，见 {@code StoreGoodsSnapshotPort}），否则按 {@code (changed_at, sku_no)}。
 *
 * <p>一行 = 一个 SKU。门店价（同市场的 {@code prd_store_sku}）与 SKU 价原样带出，用哪个由 {@code SkuListPrices} 定；
 * 变更时间取商品、SKU、门店价三者最大。下架 / 停用 / 删除一律算 {@code gone}，收银端不该再卖。
 */
public interface StoreSnapshotSqlMapper extends ProductTableMapper<PrdGoods> {

    record Row(String skuNo, String goodsNo, String title, Long storePrice, Long skuPrice, String barcode, Integer stock,
               Integer durationMin, String categoryNo, String categoryName, Integer gone, LocalDateTime changedAt) {}

    @Select("""
            <script>
            SELECT x.* FROM (
              SELECT s.sku_no, g.goods_no, g.title, ss.price AS store_price, s.price AS sku_price, s.barcode,
                     ss.sellable_qty AS stock, g.duration_min, g.category_no, c.name AS category_name,
                     CASE WHEN g.deleted=0 AND s.deleted=0 AND g.on_sale=1
                           AND g.audit_status='${@ai.neargo.shop.product.policy.GoodsKinds@APPROVED}'
                           AND s.status='${@ai.neargo.shop.product.policy.GoodsKinds@SKU_ACTIVE}'
                           AND (ss.on_sale IS NULL OR ss.on_sale=1) THEN 0 ELSE 1 END AS gone,
                     GREATEST(g.updated_at, s.updated_at, COALESCE(ss.updated_at, s.updated_at)) AS changed_at
                FROM prd_sku s
                JOIN prd_goods g ON g.tenant_no=s.tenant_no AND g.goods_no=s.goods_no
                LEFT JOIN prd_store_sku ss ON ss.tenant_no=s.tenant_no AND ss.store_no=#{store}
                     AND ss.sku_no=s.sku_no AND ss.market=s.market AND ss.deleted=0
                LEFT JOIN prd_category c ON c.category_no=g.category_no AND c.deleted=0
               WHERE s.tenant_no=#{tenant} AND g.entity_no=#{entity} AND s.market=#{market}
                 AND (g.store_no=#{store} OR ss.sku_no IS NOT NULL)
                 <if test="types != null"> AND g.type IN
                 <foreach collection="types" item="t" open="(" separator="," close=")">#{t}</foreach></if>
                 <if test="goodsNos != null"> AND g.goods_no IN
                 <foreach collection="goodsNos" item="n" open="(" separator="," close=")">#{n}</foreach></if>
            ) x
            WHERE 1=1
            <if test="!includeGone"> AND x.gone=0</if>
            <if test="since != null"> AND x.changed_at &gt;= #{since}</if>
            <if test="!byKey and afterAt != null"> AND (x.changed_at &gt; #{afterAt} OR (x.changed_at = #{afterAt} AND x.sku_no &gt; #{afterKey}))</if>
            <if test="byKey and afterKey != null"> AND x.sku_no &gt; #{afterKey}</if>
            ORDER BY <if test="!byKey">x.changed_at, </if>x.sku_no LIMIT #{limit}
            </script>
            """)
    List<Row> page(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                   @Param("market") String market, @Param("types") List<String> types,
                   @Param("goodsNos") java.util.Collection<String> goodsNos, @Param("includeGone") boolean includeGone,
                   @Param("byKey") boolean byKey,
                   @Param("since") LocalDateTime since, @Param("afterAt") LocalDateTime afterAt,
                   @Param("afterKey") String afterKey, @Param("limit") int limit);
}
