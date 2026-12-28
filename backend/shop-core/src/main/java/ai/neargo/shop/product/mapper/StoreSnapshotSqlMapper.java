package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.store.entity.PrdGoods;
import com.baomidou.mybatisplus.core.MybatisXMLLanguageDriver;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import org.apache.ibatis.annotations.Lang;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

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
               Integer durationMin, String categoryNo, String categoryName, Integer gone, LocalDateTime changedAt) {
        Row withName(String name) {
            return new Row(skuNo, goodsNo, title, storePrice, skuPrice, barcode, stock, durationMin,
                    categoryNo, name, gone, changedAt);
        }
    }

    String ACTIVE = " AND g.audit_status='" + GoodsKinds.APPROVED + "' AND s.status='" + GoodsKinds.SKU_ACTIVE + "' ";

    /** 快照每页有大量同构行，按列序直接映射，避免逐列反射查找构造参数。 */
    final class SnapshotDriver extends MybatisXMLLanguageDriver {
        @Override
        public SqlSource createSqlSource(Configuration config, String script, Class<?> parameterType) {
            config.getTypeHandlerRegistry().register(Row.class, new RowReader());
            return super.createSqlSource(config, script, parameterType);
        }
    }

    final class RowReader extends BaseTypeHandler<Row> {
        @Override
        public Row getNullableResult(ResultSet rs, String column) throws SQLException {
            return getNullableResult(rs, 1);
        }

        @Override
        public Row getNullableResult(ResultSet rs, int index) throws SQLException {
            // 列顺序与 pageRows 和 bySku 的投影一致，保留未定价和未设置库存的 NULL。
            return new Row(rs.getString(1), rs.getString(2), rs.getString(3),
                    price(rs, 4), price(rs, 5), rs.getString(6),
                    quantity(rs, 7), quantity(rs, 8), rs.getString(9), rs.getString(12),
                    rs.getInt(10), rs.getObject(11, LocalDateTime.class));
        }

        private static Long price(ResultSet rs, int index) throws SQLException {
            long value = rs.getLong(index);
            return rs.wasNull() ? null : value;
        }

        private static Integer quantity(ResultSet rs, int index) throws SQLException {
            int value = rs.getInt(index);
            return rs.wasNull() ? null : value;
        }

        @Override
        public Row getNullableResult(CallableStatement cs, int index) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void setNonNullParameter(PreparedStatement ps, int i, Row row, JdbcType jdbcType) {
            throw new UnsupportedOperationException();
        }
    }

    /** 仅 SKU 号游标。过程在同一快照中按门店是否存在覆盖行选择第三张表。 */
    @Lang(SnapshotDriver.class)
    @Select("""
            <script>
            CALL prd_snapshot_by_key(#{tenant},#{entity},#{store},#{market},
              <choose><when test="goodsNos == null">NULL</when><otherwise>
                JSON_ARRAY(<foreach collection="goodsNos" item="n" separator=",">RTRIM(#{n})</foreach>)
              </otherwise></choose>,#{includeGone},#{afterKey},#{limit})
            </script>
            """)
    List<Row> bySku(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
            @Param("market") String market, @Param("goodsNos") Collection<String> goodsNos,
            @Param("includeGone") boolean includeGone, @Param("afterKey") String afterKey, @Param("limit") int limit);

    @Lang(SnapshotDriver.class)
    @Select("""
            <script>
            SELECT x.* FROM (
              SELECT s.sku_no AS sku_no, g.goods_no, g.title, ss.price AS store_price, s.price AS sku_price, s.barcode,
                     ss.sellable_qty AS stock, g.duration_min, g.category_no,
                     CASE WHEN g.deleted=0 AND s.deleted=0 AND g.on_sale=1
            """ + ACTIVE + """
                           AND (ss.on_sale IS NULL OR ss.on_sale=1) THEN 0 ELSE 1 END AS gone,
                     GREATEST(g.updated_at, s.updated_at, COALESCE(ss.updated_at, s.updated_at)) AS changed_at,
                     NULL AS category_name
                FROM prd_sku s
                JOIN prd_goods g ON g.tenant_no=s.tenant_no AND g.goods_no=s.goods_no
                LEFT JOIN prd_store_sku ss ON ss.tenant_no=s.tenant_no AND ss.store_no=#{store}
                     AND ss.sku_no=s.sku_no AND ss.market=s.market AND ss.deleted=0
               WHERE s.tenant_no=#{tenant} AND g.entity_no=#{entity} AND s.market=#{market}
                 AND (g.store_no=#{store} OR ss.sku_no IS NOT NULL)
                 <if test="types != null"> AND g.type IN
                 <foreach collection="types" item="t" open="(" separator="," close=")">#{t}</foreach></if>
                 <if test="goodsNos != null"> AND g.goods_no IN
                 <foreach collection="goodsNos" item="n" open="(" separator="," close=")">#{n}</foreach></if>
                 <if test="byKey and afterKey != null"> AND s.sku_no &gt; #{afterKey}</if>
            ) x
            WHERE 1=1
            <if test="!includeGone"> AND x.gone=0</if>
            <if test="since != null"> AND x.changed_at &gt;= #{since}</if>
            <if test="!byKey and afterAt != null"> AND (x.changed_at &gt; #{afterAt} OR (x.changed_at = #{afterAt} AND x.sku_no &gt; #{afterKey}))</if>
            ORDER BY <if test="!byKey">x.changed_at, </if>x.sku_no LIMIT #{limit}
            </script>
            """)
    List<Row> pageRows(@Param("tenant") String tenant, @Param("entity") String entity, @Param("store") String store,
                   @Param("market") String market, @Param("types") List<String> types,
                   @Param("goodsNos") Collection<String> goodsNos, @Param("includeGone") boolean includeGone,
                   @Param("byKey") boolean byKey,
                   @Param("since") LocalDateTime since, @Param("afterAt") LocalDateTime afterAt,
                   @Param("afterKey") String afterKey, @Param("limit") int limit);

    @Select("SELECT name FROM prd_category WHERE deleted=0 AND category_no=#{no}")
    String category(@Param("no") String no);

    record Category(String categoryNo, String name) {}

    @Select("""
            <script>
            SELECT category_no, name FROM prd_category WHERE deleted=0 AND category_no IN
            <foreach collection="nos" item="no" open="(" separator="," close=")">#{no}</foreach>
            </script>
            """)
    List<Category> categories(@Param("nos") List<String> nos);

    // 平台类目号全局唯一。先按原游标确定整页，再批读这一页用到的类目，缺失或已删保留空名。
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, readOnly = true,
            isolation = Isolation.REPEATABLE_READ)
    default List<Row> page(String tenant, String entity, String store, String market, List<String> types,
            Collection<String> goodsNos, boolean includeGone, boolean byKey, LocalDateTime since,
            LocalDateTime afterAt, String afterKey, int limit) {
        if (goodsNos != null && goodsNos.isEmpty()) return List.of();
        // 长清单使用原来的 IN 索引路径。类型与时间游标仍由 pageRows 在截页前过滤。
        boolean keyPage = byKey && types == null && since == null && (goodsNos == null || goodsNos.size() <= 128);
        var rows = keyPage
                ? bySku(tenant, entity, store, market, goodsNos, includeGone, afterKey, limit)
                : pageRows(tenant, entity, store, market, types, goodsNos, includeGone, byKey,
                        since, afterAt, afterKey, limit);
        // 同一次 CALL 的所有行走同一分支。有任何类目名说明整页已关联类目，其余空名保持为空。
        if (keyPage && rows.stream().anyMatch(row -> row.categoryName() != null)) return rows;
        var nos = rows.stream().map(Row::categoryNo).filter(Objects::nonNull).distinct().toList();
        if (nos.isEmpty()) return rows;
        if (nos.size() == 1) {
            var name = category(nos.getFirst());
            if (name == null) return rows;
            return rows.stream().map(r -> r.categoryNo() == null ? r : r.withName(name)).toList();
        }
        var names = new HashMap<String, String>();
        for (var category : categories(nos)) names.put(category.categoryNo(), category.name());
        return rows.stream().map(r -> r.withName(names.get(r.categoryNo()))).toList();
    }
}
