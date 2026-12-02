package ai.neargo.shop.product.mapper;

import ai.neargo.shop.common.config.ProductTableMapper;
import ai.neargo.shop.product.entity.PrdExecutionRetention;
import ai.neargo.shop.product.entity.PrdGoods;
import ai.neargo.shop.product.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** product 域的 Mapper 集合。 */
public final class ProductMappers {

    private ProductMappers() {
    }

    public interface GoodsMapper extends ProductTableMapper<PrdGoods> {
    }

    /** 门店线上可售规则（V346）。稀疏，只改不删 */
    public interface SellRuleMapper extends ProductTableMapper<ai.neargo.shop.product.entity.PrdSellRule> {
    }

    /** 门店库存同步开关与期初对齐（V346）。每店一行 */
    public interface StoreStockSyncMapper extends BaseMapper<ai.neargo.shop.product.entity.PrdStoreStockSync> {
    }

    /** 写回明细（V346）。唯一键即幂等键 */
    public interface StockSyncLogMapper extends BaseMapper<ai.neargo.shop.product.entity.PrdStockSyncLog> {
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

    public interface GoodsRevisionMapper
            extends ProductTableMapper<ai.neargo.shop.product.entity.PrdGoodsRevision> {

        /**
         * 下一个版本号。**用 MAX+1 而不是 count+1**：行不会删，但逻辑删过的行
         * count 不到，而 uk_goods_revision(goods_no, revision_no) 照样挡 ——
         * count 的写法会在第一次逻辑删之后开始撞唯一键。
         */
        @org.apache.ibatis.annotations.Select(
                "SELECT COALESCE(MAX(revision_no), 0) + 1 FROM prd_goods_revision WHERE goods_no = #{goodsNo}")
        int nextRevisionNo(@org.apache.ibatis.annotations.Param("goodsNo") String goodsNo);
    }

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
    /**
     * 门店级上下架（{@code prd_catalog_item} 里目录版本号为空串的那一类，批次 2-g）。
     * 查询与按条件更新一律从 {@link #storeLevel()} / {@link #storeLevelUpdate()} 起手：
     * 漏了条件就会把餐饮菜单条目当成门店上下架读进来，而那不报错。
     */
    public interface StoreGoodsMapper extends ProductTableMapper<ai.neargo.shop.product.entity.PrdStoreGoods> {
        static com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<
                ai.neargo.shop.product.entity.PrdStoreGoods> storeLevel() {
            return com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<ai.neargo.shop.product.entity.PrdStoreGoods>lambdaQuery()
                    .eq(ai.neargo.shop.product.entity.PrdStoreGoods::getCatalogVersionNo,
                            ai.neargo.shop.product.entity.PrdStoreGoods.STORE_LEVEL);
        }

        static com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<
                ai.neargo.shop.product.entity.PrdStoreGoods> storeLevelUpdate() {
            return com.baomidou.mybatisplus.core.toolkit.Wrappers
                    .<ai.neargo.shop.product.entity.PrdStoreGoods>lambdaUpdate()
                    .eq(ai.neargo.shop.product.entity.PrdStoreGoods::getCatalogVersionNo,
                            ai.neargo.shop.product.entity.PrdStoreGoods.STORE_LEVEL);
        }
    }

    /** Links are queried under existing stock roots; deleted identity conflicts are never hidden. */
    public interface ExecutionRetentionMapper extends BaseMapper<PrdExecutionRetention> {
        @Select("""
                SELECT * FROM prd_execution_retention WHERE tenant_no='MAIN' AND retention_no=#{retentionNo}
                ORDER BY original_row_id FOR UPDATE
                """)
        List<PrdExecutionRetention> findExactOriginalSet(@Param("retentionNo") String retentionNo);

        @Select("""
                <script>SELECT * FROM prd_execution_retention WHERE tenant_no='MAIN' AND original_row_id IN
                <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
                ORDER BY original_row_id,retention_no FOR UPDATE</script>
                """)
        List<PrdExecutionRetention> lockOriginalLinks(@Param("ids") List<Long> ids);

        @Insert("""
                INSERT INTO prd_execution_retention (
                    tenant_no, created_at, created_by, updated_at,
                    updated_by, version, deleted, entity_no,
                    store_no, retention_no, execution_no, unit_no,
                    grant_no, attempt_no, reference_schema, reference_json,
                    reference_hash, original_binding_bytes_hash, prepared_grant_revision, original_row_id,
                    original_lock_no, stock_original_json, original_hash, original_manifest_hash,
                    confirmation_operation_no, source_confirmation_no, original_row_version, original_disposition,
                    original_row_json, owner_set_hash, owner_set_count, request_hash,
                    resource_command_no, resource_command_hash, plan_hash, creator_namespace_hash,
                    creator_personnel_hash, accepted_authority_json, accepted_authority_hash, state,
                    issue_observation_json, issue_observation_hash, no_effect_seal_json, no_effect_seal_no,
                    no_effect_seal_revision, no_effect_seal_hash
                ) VALUES (
                    #{row.tenantNo}, #{row.createdAt}, #{row.createdBy}, #{row.updatedAt},
                    #{row.updatedBy}, #{row.version}, #{row.deleted}, #{row.entityNo},
                    #{row.storeNo}, #{row.retentionNo}, #{row.executionNo}, #{row.unitNo},
                    #{row.grantNo}, #{row.attemptNo}, #{row.referenceSchema}, #{row.referenceJson},
                    #{row.referenceHash}, #{row.originalBindingBytesHash}, #{row.preparedGrantRevision}, \
                #{row.originalRowId},
                    #{row.originalLockNo}, #{row.stockOriginalJson}, #{row.originalHash}, #{row.originalManifestHash},
                    #{row.confirmationOperationNo}, #{row.sourceConfirmationNo}, #{row.originalRowVersion}, \
                #{row.originalDisposition},
                    #{row.originalRowJson}, #{row.ownerSetHash}, #{row.ownerSetCount}, #{row.requestHash},
                    #{row.resourceCommandNo}, #{row.resourceCommandHash}, #{row.planHash}, #{row.creatorNamespaceHash},
                    #{row.creatorPersonnelHash}, #{row.acceptedAuthorityJson}, #{row.acceptedAuthorityHash}, \
                #{row.state},
                    #{row.issueObservationJson}, #{row.issueObservationHash}, #{row.noEffectSealJson}, \
                #{row.noEffectSealNo},
                    #{row.noEffectSealRevision}, #{row.noEffectSealHash}
                )
                """)
        int insertRetained(@Param("row") PrdExecutionRetention row);

        /** Immutable issue observation changes only the link revision and never its RETAINED protection state. */
        @Update("""
                UPDATE prd_execution_retention SET issue_observation_json=#{observation}, \
                issue_observation_hash=#{hash},
                    version=version+1, updated_at=CURRENT_TIMESTAMP(3)
                WHERE tenant_no=#{row.tenantNo} AND id=#{row.id} AND entity_no=#{row.entityNo} AND \
                store_no=#{row.storeNo}
                    AND execution_no=#{row.executionNo} AND original_row_id=#{row.originalRowId}
                    AND retention_no=#{row.retentionNo} AND reference_hash=#{row.referenceHash}
                    AND original_hash=#{row.originalHash} AND request_hash=#{row.requestHash}
                    AND confirmation_operation_no=#{row.confirmationOperationNo}
                    AND version=#{row.version} AND version < 9223372036854775807 AND deleted=0
                    AND state='RETAINED' AND issue_observation_hash IS NULL AND issue_observation_json IS NULL
                """)
        int recordIssuedObservation(@Param("row") PrdExecutionRetention row,
                @Param("observation") String observation, @Param("hash") String hash);

    }
}
