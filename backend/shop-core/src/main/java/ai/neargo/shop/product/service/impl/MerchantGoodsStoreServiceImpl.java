package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsQueryService;
import ai.neargo.shop.product.service.MerchantGoodsStoreService;
import ai.neargo.shop.spi.product.OnlineQuotaPort;
import ai.neargo.shop.spi.product.ProductEvents.CatalogSourceChanged;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MerchantGoodsStoreServiceImpl implements MerchantGoodsStoreService {

    private static final String STOCK_REASON = "OTHER";
    private static final String PRICE_CHANGED = "STORE_PRICE_CHANGED";

    private final GoodsWriteSupport writes;
    private final StoreSkuWrites storeSkus;
    private final SkuMapper skus;
    private final GoodsSkuStock stock;
    private final StockPort stockPort;
    private final ObjectProvider<OnlineQuotaPort> quota;
    private final OutboxEventBus events;
    private final MerchantGoodsQueryService query;

    public MerchantGoodsStoreServiceImpl(GoodsWriteSupport writes, StoreSkuWrites storeSkus, SkuMapper skus,
                                         GoodsSkuStock stock, StockPort stockPort, ObjectProvider<OnlineQuotaPort> quota,
                                         OutboxEventBus events, MerchantGoodsQueryService query) {
        this.writes = writes;
        this.storeSkus = storeSkus;
        this.skus = skus;
        this.stock = stock;
        this.stockPort = stockPort;
        this.quota = quota;
        this.events = events;
        this.query = query;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO saveStorePrice(String merchantNo, String storeNo, String goodsNo, String skuNo, Long price,
                                  Long originPrice) {
        writes.lockOwnership(merchantNo, storeNo);
        writes.mine(merchantNo, goodsNo, true);
        if (storeNo == null || storeNo.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        requireSku(goodsNo, skuNo);
        PrdStoreSku existing = storeSkus.find(storeNo, skuNo, stock.homeMarket());
        if (price == null) {
            // 取消本店定价：只清价格两列不删行，店级库存与以后重新定价复用同一个唯一键
            if (existing != null && existing.getPrice() != null) {
                storeSkus.setPrice(existing.getId(), null, null);
                events.publish(new CatalogSourceChanged(merchantNo, storeNo, goodsNo, PRICE_CHANGED));
            }
            return query.detail(merchantNo, goodsNo, storeNo);
        }
        if (price < 0 || (originPrice != null && originPrice < 0)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (existing == null) {
            PrdStoreSku row = new PrdStoreSku();
            row.setStoreNo(storeNo);
            row.setSkuNo(skuNo);
            row.setEntityNo(merchantNo);
            row.setMarket(stock.homeMarket());
            row.setLockedQty(0);
            row.setPrice(price);
            row.setOriginPrice(originPrice);
            storeSkus.insertReviving(row);
        } else {
            storeSkus.setPrice(existing.getId(), price, originPrice);
        }
        events.publish(new CatalogSourceChanged(merchantNo, storeNo, goodsNo, PRICE_CHANGED));
        return query.detail(merchantNo, goodsNo, storeNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO saveStock(String merchantNo, String goodsNo, String skuNo, int qty) {
        String current = BizContext.current().currentStoreNo();
        writes.lockOwnership(merchantNo, current);
        PrdGoods g = writes.mine(merchantNo, goodsNo, false);
        if (qty < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 接入进销存且同步开着时，这个数是线上额度（门店由实现解析）
        OnlineQuotaPort q = quota.getIfAvailable();
        if (q != null && q.setOnlineQuota(merchantNo, null, goodsNo, skuNo, qty)) {
            return query.detail(merchantNo, goodsNo, current);
        }
        // SKU 已按店管理时写到当前门店：主体总量与分店库存是两笔账，写主体的话读回的数纹丝不动
        if (storeSkus.storeManaged(skuNo)) {
            String storeNo = current == null || current.isBlank() ? g.getStoreNo() : current;
            if (storeNo != null && !storeNo.isBlank()) {
                return saveStoreStock(merchantNo, storeNo, goodsNo, skuNo, qty);
            }
        }
        requireSku(goodsNo, skuNo);
        // 走 StockPort 不自己 update：账只能有一本，且那边是带条件的 UPDATE；补货不触发重审
        stockPort.setOnHand(skuNo, null, qty, STOCK_REASON);
        return query.detail(merchantNo, goodsNo, current);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public GoodsVO saveStoreStock(String merchantNo, String storeNo, String goodsNo, String skuNo, int qty) {
        writes.lockOwnership(merchantNo, storeNo);
        writes.mine(merchantNo, goodsNo, true);
        if (qty < 0 || storeNo == null || storeNo.isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        requireSku(goodsNo, skuNo);
        // StockPort 的 setOnHand 只改不建：这家店还没有店级库存先建出来
        storeSkus.startStoreStock(merchantNo, storeNo, skuNo, stock.homeMarket());
        // 接入进销存且本店开了同步：改的是线上放多少，实物只由单据改，直写会被下一次写回盖掉
        OnlineQuotaPort q = quota.getIfAvailable();
        if (q == null || !q.setOnlineQuota(merchantNo, storeNo, goodsNo, skuNo, qty)) {
            stockPort.setOnHand(skuNo, storeNo, qty, STOCK_REASON);
        }
        return query.detail(merchantNo, goodsNo, storeNo);
    }

    private void requireSku(String goodsNo, String skuNo) {
        long n = DataScopeContext.executeWithoutScope(() -> skus.selectCount(Wrappers.<PrdSku>lambdaQuery()
                .eq(PrdSku::getGoodsNo, goodsNo).eq(PrdSku::getSkuNo, skuNo)));
        if (n == 0) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }
}
