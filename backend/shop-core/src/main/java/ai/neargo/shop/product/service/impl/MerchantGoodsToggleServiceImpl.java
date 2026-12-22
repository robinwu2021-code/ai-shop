package ai.neargo.shop.product.service.impl;

import static ai.neargo.shop.product.policy.GoodsKinds.APPROVED;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.product.service.MerchantGoodsToggleService;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.store.entity.PrdGoods;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantGoodsToggleServiceImpl implements MerchantGoodsToggleService {

    private final GoodsWriteSupport writes;
    private final ListingGate gate;
    private final SpecBaker baker;
    private final StoreShelfRows shelf;
    private final OnSaleEffects effects;
    private final MerchantQueryPort merchants;
    private final MerchantGoodsQueryService query;

    public MerchantGoodsToggleServiceImpl(GoodsWriteSupport writes, ListingGate gate, SpecBaker baker,
                                          StoreShelfRows shelf, OnSaleEffects effects, MerchantQueryPort merchants,
                                          MerchantGoodsQueryService query) {
        this.writes = writes;
        this.gate = gate;
        this.baker = baker;
        this.shelf = shelf;
        this.effects = effects;
        this.merchants = merchants;
        this.query = query;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO toggle(String merchantNo, String goodsNo, boolean onSale) {
        String storeNo = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, storeNo);
        PrdGoods g = writes.mine(merchantNo, goodsNo, true);
        // 未过审不能上架：能把 AUDITING 推到 C 端的话审核就形同虚设
        if (onSale && !APPROVED.equals(g.getAuditStatus())) {
            throw BizException.of(ErrorCode.GOODS_NOT_APPROVED);
        }
        if (onSale) {
            gate.requireListable(merchantNo, storeNo, g.getCategoryNo());
            baker.bakeForPublish(g);
        }
        boolean entityOn = onSale;
        if (shelf.perStore(merchantNo, storeNo, goodsNo)) {
            shelf.setOnSale(g, storeNo, onSale);
            // 主体级是总闸：任一营业中的门店在售就得开着；只数 ACTIVE 门店，停业门店的行不能把总闸顶着
            Set<String> active = new HashSet<>(merchants.activeStoreNos(g.getEntityNo()));
            entityOn = (onSale && active.contains(storeNo)) || shelf.rows(goodsNo).stream()
                    .filter(r -> active.contains(r.getStoreNo())).anyMatch(r -> Integer.valueOf(1).equals(r.getEnabled()));
        }
        g.setOnSale(entityOn ? 1 : 0);
        writes.update(g);
        effects.apply(g, entityOn);
        return query.detail(merchantNo, goodsNo, storeNo);
    }
}
