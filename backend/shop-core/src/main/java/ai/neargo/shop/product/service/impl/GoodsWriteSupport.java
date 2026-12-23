package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

/**
 * 商家写商品的共用三步（门店交易库生成的 Mapper）：核归属、锁门店归属、带版本号写回。
 * 与旧 {@code MerchantGoodsServiceImpl} 的 mine / lockOwnership / updateGoods 同一口径。
 */
@Component
public class GoodsWriteSupport {

    private static final String TENANT = "MAIN";

    private final GoodsMapper goods;
    private final StoreOwnershipWritePort ownership;

    public GoodsWriteSupport(GoodsMapper goods, StoreOwnershipWritePort ownership) {
        this.goods = goods;
        this.ownership = ownership;
    }

    /** 取自己的商品；不是自己的按 404（403 等于告诉对方这个编号存在，可拿来枚举别家商品） */
    public PrdGoods mine(String merchantNo, String goodsNo, boolean forUpdate) {
        PrdGoods g = DataScopeContext.executeWithoutScope(() -> goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getGoodsNo, goodsNo).eq(PrdGoods::getEntityNo, merchantNo)
                .last(forUpdate ? "LIMIT 1 FOR UPDATE" : "LIMIT 1")));
        if (g == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return g;
    }

    /** 平台侧按编号取（不核主体、不走数据域）；没有按 404 */
    private PrdGoods byNo(String goodsNo) {
        PrdGoods g = DataScopeContext.executeWithoutScope(() -> goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getGoodsNo, goodsNo).last("limit 1")));
        if (g == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return g;
    }

    /**
     * 平台侧要写商品时用：先按编号定出主体，再锁归属、锁商品行，与商家侧同一顺序。
     * 平台处置先写门店行再写商品，不先锁商品会与商家上下架互相等待。
     */
    public PrdGoods lockByNo(String goodsNo) {
        PrdGoods found = byNo(goodsNo);
        lockOwnership(found.getEntityNo(), found.getStoreNo());
        return mine(found.getEntityNo(), goodsNo, true);
    }

    /** 锁住主体（与门店）的归属关系直到事务结束：写的过程中门店不能被转走 */
    public void lockOwnership(String entityNo, String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            ownership.lockEntityAndCheck(TENANT, entityNo);
        } else {
            ownership.lockAndCheck(TENANT, entityNo, storeNo);
        }
    }

    /** 写回商品行；带版本号的更新 0 行 = 别人先改了，报冲突让整个事务回滚 */
    public void update(PrdGoods g) {
        lockOwnership(g.getEntityNo(), g.getStoreNo());
        // 行业档案由行业自己定向更新，整行写回会盖掉别人刚存的那份；空值不参与更新
        g.setIndustryExt(null);
        Integer n = DataScopeContext.executeWithoutScope(() -> goods.updateById(g));
        if (n == null || n == 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}
