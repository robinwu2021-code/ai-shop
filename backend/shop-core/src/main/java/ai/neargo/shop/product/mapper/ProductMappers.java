package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.product.entity.PrdGoods;
import ai.neargo.shop.product.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** product 域的 Mapper 集合。 */
public final class ProductMappers {

    private ProductMappers() {
    }

    public interface GoodsMapper extends ProductTableMapper<PrdGoods> {
    }




    /**
     * 商品收藏（V343；第 3 批起在会员营销库的通用收藏 {@code mbr_favorite}，收会员营销句柄）。
     * 取消要真删，理由同 SpecUsageMapper#purgeScope：软删行占着唯一键，再收藏就撞。
     */
    public interface GoodsFavoriteMapper
            extends ai.neargo.shop.common.config.MemberMarketingTableMapper<ai.neargo.shop.product.entity.PrdGoodsFavorite> {

        /** 这个人收藏的商品（只碰 GOODS 那一类，门店收藏不在这里） */
        static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<
                ai.neargo.shop.product.entity.PrdGoodsFavorite> goodsOf(String userNo) {
            return com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<ai.neargo.shop.product.entity.PrdGoodsFavorite>lambdaQuery()
                    .eq(ai.neargo.shop.product.entity.PrdGoodsFavorite::getFavoriteType,
                            ai.neargo.shop.product.entity.PrdGoodsFavorite.TYPE_GOODS)
                    .eq(ai.neargo.shop.product.entity.PrdGoodsFavorite::getUserNo, userNo);
        }

        @org.apache.ibatis.annotations.Delete(
                "DELETE FROM mbr_favorite WHERE user_no = #{userNo} AND favorite_type = '"
                        + ai.neargo.shop.product.entity.PrdGoodsFavorite.TYPE_GOODS + "' AND goods_no = #{goodsNo}")
        int purge(@org.apache.ibatis.annotations.Param("userNo") String userNo,
                  @org.apache.ibatis.annotations.Param("goodsNo") String goodsNo);
    }

    // ---------------------------------------------------------------- 规格库（V195）
    //
    // 规格项 / 规格值 / 使用范围（类目绑定、类目取值子集、商家覆盖并在 prd_spec_usage）。
    // 商家侧的「套用模板」读的是这几张表组装出来的结果，契约形状不变。


    public interface SkuMapper extends ProductTableMapper<PrdSku> {

        /** Load the default stock shown alongside SKU metadata, once per batch across markets. */
        default List<PrdSku> selectWithStock(Wrapper<PrdSku> query) {
            return withStock(selectList(query));
        }

        default List<PrdSku> withStock(List<PrdSku> rows) {
            if (rows.isEmpty()) return rows;
            var numbers = rows.stream().map(PrdSku::getSkuNo).distinct().toList();
            var byEntity = new HashMap<String, Map<String, PrdStoreSku>>();
            for (var row : defaultBalances(numbers)) {
                byEntity.computeIfAbsent(row.getEntityNo(), unused -> new HashMap<>())
                        .putIfAbsent(row.getSkuNo(), row);
            }
            for (var sku : rows) {
                var byNumber = byEntity.get(sku.getEntityNo());
                var balance = byNumber == null ? null : byNumber.get(sku.getSkuNo());
                sku.setStock(balance == null ? 0 : balance.getSellableQty());
                sku.setLockedStock(balance == null ? 0 : balance.getLockedQty());
            }
            return rows;
        }

        @Select("""
                <script>
                SELECT b.* FROM prd_store_sku b
                WHERE b.deleted=0 AND b.sellable_qty IS NOT NULL AND b.sku_no IN
                <foreach collection="numbers" item="no" open="(" separator="," close=")">#{no}</foreach>
                AND (b.store_no='' OR EXISTS (
                    SELECT 1 FROM prd_sku s JOIN prd_goods g ON g.goods_no=s.goods_no AND g.entity_no=s.entity_no
                    WHERE s.sku_no=b.sku_no AND s.entity_no=b.entity_no AND g.store_no=b.store_no
                      AND s.deleted=0 AND g.deleted=0))
                ORDER BY b.store_no,b.id
                </script>
                """)
        List<PrdStoreSku> defaultBalances(@Param("numbers") List<String> numbers);
    }

    /**
     * 专题（第 3 批起在会员营销库，收会员营销句柄）。同一张表还放榜单、楼层、轮播、频道，
     * 专题代码一律从 {@link #topics()} 起手，只碰 TOPIC 那一类。
     */
    public interface TopicMapper
            extends ai.neargo.shop.common.config.MemberMarketingTableMapper<ai.neargo.shop.product.entity.PrdTopic> {
        static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<
                ai.neargo.shop.product.entity.PrdTopic> topics() {
            return com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<ai.neargo.shop.product.entity.PrdTopic>lambdaQuery()
                    .eq(ai.neargo.shop.product.entity.PrdTopic::getTopicType,
                            ai.neargo.shop.product.entity.PrdTopic.TYPE_TOPIC);
        }
    }

    /** 专题下的商品（会员营销库）。移出专题要真删：唯一键不含 deleted，软删行会挡住同一件商品再加回来 */
    public interface TopicGoodsMapper
            extends ai.neargo.shop.common.config.MemberMarketingTableMapper<ai.neargo.shop.product.entity.PrdTopicGoods> {
        @org.apache.ibatis.annotations.Delete("DELETE FROM prd_topic_goods WHERE id = #{id}")
        int purge(@org.apache.ibatis.annotations.Param("id") Long id);
    }

    /** 门店级上架关系。只有增删改查，没有原子扣减那套 —— 它不是并发争抢的资源 */

}
