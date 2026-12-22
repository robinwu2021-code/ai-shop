package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.APPROVED;
import static ai.neargo.shop.product.policy.GoodsKinds.REJECTED;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.GoodsRevisionService;
import ai.neargo.shop.product.service.OpsGoodsGovernService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdCatalogItem;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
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
    private final MerchantQueryPort merchants;
    private final GoodsDetailReader reader;

    public OpsGoodsGovernServiceImpl(GoodsWriteSupport writes, GoodsMapper goods, StoreShelfRows shelf,
                                     OnSaleEffects effects, GoodsRevisionService revisions, MerchantQueryPort merchants,
                                     GoodsDetailReader reader) {
        this.writes = writes;
        this.goods = goods;
        this.shelf = shelf;
        this.effects = effects;
        this.revisions = revisions;
        this.merchants = merchants;
        this.reader = reader;
    }

    /** 强制下架：置驳回，要重新过审才能回来；门店行全下且不打平台暂停标记（恢复走审核，不走门店解除） */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO forceOff(String goodsNo, String reason) {
        requireReason(reason);
        PrdGoods g = writes.byNo(goodsNo);
        writes.lockOwnership(g.getEntityNo(), g.getStoreNo());
        g.setAuditStatus(REJECTED);
        g.setAuditReason("平台强制下架：" + reason.trim());
        g.setOnSale(0);
        writes.update(g);
        revisions.withdrawSubmitted(g.getGoodsNo());
        shelf.offEverywhere(goodsNo);
        effects.apply(g, false);
        return reader.read(g, null);
    }

    /** 压下架：只压在售的（再压一次只会覆盖上一条更重要的处置原因）；撤池，否则 C 端还搜得到 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO platformSuspendGoods(String goodsNo, String reason) {
        requireReason(reason);
        PrdGoods g = writes.byNo(goodsNo);
        writes.lockOwnership(g.getEntityNo(), g.getStoreNo());
        if (!Integer.valueOf(1).equals(g.getOnSale()) || REJECTED.equals(g.getAuditStatus())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        g.setAuditReason("平台下架：" + reason.trim());
        g.setOnSale(0);
        writes.update(g);
        shelf.offEverywhere(goodsNo);
        effects.apply(g, false);
        return reader.read(g, null);
    }

    /** 门店下线：只压这家店当前在售的并打标记；主体总闸只由 ACTIVE 门店的行决定 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void platformOfflineStore(String entityNo, String storeNo) {
        writes.lockOwnership(entityNo, storeNo);
        List<PrdGoods> all = DataScopeContext.executeWithoutScope(() -> goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .eq(PrdGoods::getEntityNo, entityNo)));
        Set<String> active = new HashSet<>(merchants.activeStoreNos(entityNo));
        for (PrdGoods g : all) {
            List<PrdCatalogItem> rows = shelf.rows(g.getGoodsNo());
            boolean onHere = rows.isEmpty() ? on(g.getOnSale())
                    : rows.stream().anyMatch(r -> storeNo.equals(r.getStoreNo()) && on(r.getEnabled()));
            if (!onHere) {
                continue; // 商家自己下架的不打标记，解除时才不会替他重新上架
            }
            shelf.setOnSale(g, storeNo, false);
            shelf.markSuspended(g.getGoodsNo(), storeNo, true);
            boolean anyOn = shelf.rows(g.getGoodsNo()).stream().filter(r -> active.contains(r.getStoreNo()))
                    .anyMatch(r -> on(r.getEnabled()));
            g.setOnSale(anyOn ? 1 : 0);
            writes.update(g);
            effects.apply(g, anyOn);
        }
    }

    /** 门店恢复：只恢复带平台暂停标记的行；未过审的商品不跟着回来 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void platformRestoreStore(String entityNo, String storeNo) {
        writes.lockOwnership(entityNo, storeNo);
        for (PrdCatalogItem row : shelf.suspended(entityNo, storeNo)) {
            row.setEnabled(1);
            row.setPlatformSuspended(0);
            shelf.update(row);
            PrdGoods g = DataScopeContext.executeWithoutScope(() -> goods.selectOne(Wrappers.<PrdGoods>lambdaQuery()
                    .eq(PrdGoods::getGoodsNo, row.getGoodsNo()).last("limit 1")));
            if (g == null || !APPROVED.equals(g.getAuditStatus())) {
                continue;
            }
            if (!on(g.getOnSale())) {
                g.setOnSale(1);
                writes.update(g);
            }
            effects.apply(g, true);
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
