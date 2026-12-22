package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.REJECTED;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.OpsGoodsGovernService;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 平台处置（与旧 {@code forceOff / platformSuspendGoods / platformOfflineStore / platformRestoreStore} 同口径）。 */
@Service
public class OpsGoodsGovernServiceImpl implements OpsGoodsGovernService {

    private final GoodsWriteSupport writes;
    private final GoodsMapper goods;
    private final StoreShelfRows shelf;
    private final OnSaleEffects effects;
    private final GoodsRevisionService revisions;
    private final GoodsDetailReader reader;

    public OpsGoodsGovernServiceImpl(GoodsWriteSupport writes, GoodsMapper goods, StoreShelfRows shelf,
                                     OnSaleEffects effects, GoodsRevisionService revisions,
                                     GoodsDetailReader reader) {
        this.writes = writes;
        this.goods = goods;
        this.shelf = shelf;
        this.effects = effects;
        this.revisions = revisions;
        this.reader = reader;
    }

    /** 强制下架：置驳回，要重新过审才能回来；与审核驳回靠商品上的平台标记区分 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO forceOff(String goodsNo, String reason) {
        requireReason(reason);
        PrdGoods g = writes.lockByNo(goodsNo);
        g.setAuditStatus(REJECTED);
        g.setAuditReason("平台强制下架：" + reason.trim());
        shelf.suspendGoods(g);
        writes.update(g);
        revisions.withdrawSubmitted(g.getGoodsNo());
        effects.apply(g, false);
        return reader.read(g, null);
    }

    /** 压下架：只压在售的（再压一次只会覆盖上一条更重要的处置原因）；撤池，否则 C 端还搜得到 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO platformSuspendGoods(String goodsNo, String reason) {
        requireReason(reason);
        PrdGoods g = writes.lockByNo(goodsNo);
        if (!Integer.valueOf(1).equals(g.getOnSale()) || REJECTED.equals(g.getAuditStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        g.setAuditReason("平台下架：" + reason.trim());
        shelf.suspendGoods(g);
        writes.update(g);
        effects.apply(g, false);
        return reader.read(g, null);
    }

    /** 门店下线：只压这家店当前在售的并打标记 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void platformOfflineStore(String entityNo, String storeNo) {
        writes.lockOwnership(entityNo, storeNo);
        List<PrdGoods> all = DataScopeContext.executeWithoutScope(() -> goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getEntityNo, entityNo)));
        for (PrdGoods each : all) {
            if (!shelf.sellsAt(each, storeNo)) {
                continue; // 商家自己下架的不打标记，解除时才不会替他重新上架
            }
            PrdGoods g = writes.mine(entityNo, each.getGoodsNo(), true);
            shelf.suspendStore(g, storeNo);
            writes.update(g);
            effects.apply(g, on(g.getOnSale()));
        }
    }

    /** 门店恢复：只恢复带平台暂停标记的行；未过审的商品不跟着回来 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void platformRestoreStore(String entityNo, String storeNo) {
        writes.lockOwnership(entityNo, storeNo);
        for (String goodsNo : shelf.suspendedGoodsNos(entityNo, storeNo)) {
            PrdGoods g = writes.mine(entityNo, goodsNo, true);
            shelf.restoreStore(g, storeNo);
            writes.update(g);
            if (on(g.getOnSale())) {
                effects.apply(g, true);
            }
        }
    }

    /** 没有原因的处置在申诉时站不住 */
    private static void requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private static boolean on(Integer flag) {
        return Integer.valueOf(1).equals(flag);
    }
}
