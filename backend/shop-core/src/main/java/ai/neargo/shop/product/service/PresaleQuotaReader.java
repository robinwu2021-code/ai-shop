package ai.neargo.shop.product.service;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;

/** 预售额度的读法，只此一份：还剩几件、这家店能不能用。占用见 {@link SkuSqlMapper#lockPresale}。 */
public final class PresaleQuotaReader {

    private final SkuSqlMapper skus;
    /** 可以为空：那时认不出所属门店，只有不带门店的调用能用预售 */
    private final GoodsMapper goods;

    public PresaleQuotaReader(SkuSqlMapper skus, GoodsMapper goods) {
        this.skus = skus;
        this.goods = goods;
    }

    /** 余量，与 lockPresale 的 WHERE 条件逐条对应；没开预售或已截单为 0 */
    public int remaining(String skuNo) {
        PrdSku sku = DataScopeContext.executeWithoutScope(() -> skus.selectOne(
                Wrappers.<PrdSku>lambdaQuery().eq(PrdSku::getSkuNo, skuNo).last("limit 1")));
        if (sku == null || nz(sku.getPresaleQuota()) <= 0
                || (sku.getCutoffAt() != null && !sku.getCutoffAt().isAfter(LocalDateTime.now()))) {
            return 0;
        }
        return Math.max(nz(sku.getPresaleQuota()) - nz(sku.getSoldCount()), 0);
    }

    /**
     * 这家店能不能用预售额度（额度是主体级的，记在 prd_sku 上）。
     *
     * <p>能：没有门店上下文，或这家店就是商品所属门店 —— 建品的库存写在所属门店那一行，它就是原来的主体级库存。
     * 不能：其他分店。没设过库存的店视为 0，叠主体额度上去等于开后门。
     */
    public boolean usableAt(String skuNo, String storeNo) {
        return storeNo == null || storeNo.isBlank() || storeNo.equals(ownerStoreOf(skuNo));
    }

    /** 商品所属门店；查不到返回空 */
    public String ownerStoreOf(String skuNo) {
        if (goods == null) {
            return null;
        }
        PrdSku sku = DataScopeContext.executeWithoutScope(() -> skus.selectOne(Wrappers.<PrdSku>lambdaQuery()
                .select(PrdSku::getGoodsNo).eq(PrdSku::getSkuNo, skuNo).last("limit 1")));
        if (sku == null || sku.getGoodsNo() == null) {
            return null;
        }
        PrdGoods row = DataScopeContext.executeWithoutScope(() -> goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                .select(PrdGoods::getStoreNo).eq(PrdGoods::getGoodsNo, sku.getGoodsNo()).last("limit 1")));
        return row == null ? null : row.getStoreNo();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
