package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.APPROVED;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.product.ProductEvents.GoodsOnSaleChanged;
import ai.neargo.shop.spi.product.ProductEvents.NewGoodsOnSale;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** 主体级上下架之后的三件事（与旧 {@code onSaleSideEffects} 同口径）：播齐门店行、发上下架事件、首次开售通知一次。 */
@Component
public class OnSaleEffects {

    private final StoreShelfRows shelf;
    private final SkuMapper skus;
    private final OutboxEventBus events;
    private final GoodsWriteSupport writes;

    public OnSaleEffects(StoreShelfRows shelf, SkuMapper skus, OutboxEventBus events, GoodsWriteSupport writes) {
        this.shelf = shelf;
        this.skus = skus;
        this.events = events;
        this.writes = writes;
    }

    public void apply(PrdGoods g, boolean onSale) {
        if (onSale) {
            shelf.seedIfMissing(g); // 店级行是真源，不是派生
        }
        publishOnSaleChanged(g, onSale);
        publishNewGoodsOnce(g, onSale);
    }

    /** 库存等下游按 SKU 跟随；SKU 行是 (skuNo × market) 的而库存不分市场，去重 */
    private void publishOnSaleChanged(PrdGoods g, boolean onSale) {
        List<String> skuNos = DataScopeContext.executeWithoutScope(() -> skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                        .eq(PrdSku::getGoodsNo, g.getGoodsNo())))
                .stream().map(PrdSku::getSkuNo).filter(Objects::nonNull).distinct().toList();
        if (!skuNos.isEmpty()) {
            events.publish(new GoodsOnSaleChanged(g.getGoodsNo(), g.getEntityNo(), onSale, skuNos));
        }
    }

    /** 只有过审的才算开售：待审商品买家看不到，这时通知过去是空链接 */
    private void publishNewGoodsOnce(PrdGoods g, boolean onSale) {
        if (!onSale || g.getNewNotifiedAt() != null || !APPROVED.equals(g.getAuditStatus())) {
            return;
        }
        long now = System.currentTimeMillis();
        g.setNewNotifiedAt(now);
        writes.update(g);
        events.publish(new NewGoodsOnSale(g.getGoodsNo(), g.getEntityNo(), g.getTitle(), g.getSubtitle(), now));
    }
}
