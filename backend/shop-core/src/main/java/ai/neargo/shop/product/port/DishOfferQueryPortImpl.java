package ai.neargo.shop.product.port;

import java.util.Locale;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.policy.GoodsKinds;
import ai.neargo.shop.store.entity.PrdGoods;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import ai.neargo.shop.store.mapper.GoodsMappers.SkuMapper;
import ai.neargo.shop.product.service.SkuListPrices;
import ai.neargo.shop.product.service.StoreStockReader;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.product.DishOfferQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.InvManagedPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** Uses original price and stock readers, with explicit ownership before any unscoped legacy lookup. */
@Component
public class DishOfferQueryPortImpl implements DishOfferQueryPort {
    /**
     * 本市场：SKU 以这个市场的那一行为准。按部署配置 {@code shop.merchant.default-market}（正式环境 TW），
     * 不写死；没配时与 {@code StoreMarkets} 一样回落 CN。手工构造（单测）时也是 CN。
     */
    private String homeMarket = "CN";

    @Value("${shop.merchant.default-market:CN}")
    void setHomeMarket(String market) {
        this.homeMarket = market.trim().toUpperCase(Locale.ROOT);
    }

    private MarketPort markets;

    @Autowired(required = false)
    void setMarkets(MarketPort markets) {
        this.markets = markets;
    }

    /** 价格取的是本市场那一行，币别就是本市场的币别；市场主数据里没有这个市场时报错，不冒充人民币。 */
    private String homeCurrency() {
        if (markets == null && "CN".equals(homeMarket)) return "CNY";
        return Optional.ofNullable(markets).flatMap(port -> port.find(homeMarket))
                .map(MarketPort.MarketBrief::currency)
                .orElseThrow(() -> new IllegalStateException("Unknown home market currency: " + homeMarket));
    }

    private final SkuMapper skus;
    private final GoodsMapper goods;
    private final GoodsQueryPort prices;
    private final SkuListPrices listPrices;
    private final StoreStockReader stock;
    private final InvManagedPort managed;
    private final String authority;

    public DishOfferQueryPortImpl(SkuMapper skus, GoodsMapper goods, GoodsQueryPort prices,
            SkuListPrices listPrices, StoreStockReader stock, InvManagedPort managed,
            @Value("${shop.inventory.stock-authority:PLATFORM}") String authority) {
        this.skus = skus; this.goods = goods; this.prices = prices; this.listPrices = listPrices;
        this.stock = stock; this.managed = managed; this.authority = authority;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public List<Offer> getOffers(String entity, String store, List<String> numbers) {
        DishOfferQueryPort.validateLookup(entity, store, numbers);
        return DataScopeContext.executeWithoutScope(() -> read(entity, store, numbers));
    }

    private List<Offer> read(String entity, String store, List<String> numbers) {
        var owned = skus.selectList(Wrappers.<PrdSku>lambdaQuery()
                .select(PrdSku::getSkuNo, PrdSku::getGoodsNo, PrdSku::getEntityNo, PrdSku::getPrice)
                .eq(PrdSku::getEntityNo, entity).eq(PrdSku::getMarket, homeMarket).in(PrdSku::getSkuNo, numbers));
        if (owned.isEmpty()) return List.of();
        var heads = goods.selectList(Wrappers.<PrdGoods>lambdaQuery()
                .select(PrdGoods::getGoodsNo).eq(PrdGoods::getEntityNo, entity).eq(PrdGoods::getStoreNo, store)
                .eq(PrdGoods::getOnSale, 1).eq(PrdGoods::getAuditStatus, GoodsKinds.APPROVED)
                .in(PrdGoods::getGoodsNo, owned.stream().map(PrdSku::getGoodsNo).distinct().toList()))
                .stream().map(PrdGoods::getGoodsNo).collect(Collectors.toSet());
        var bySku = owned.stream().filter(s -> heads.contains(s.getGoodsNo()))
                .collect(Collectors.toMap(PrdSku::getSkuNo, Function.identity()));
        if (bySku.isEmpty()) return List.of();
        var authorized = bySku.keySet().stream().sorted().toList();
        var snapshots = prices.snapshot(authorized, Map.of(entity, store));
        var listed = listPrices.of(homeMarket, bySku.values(),
                authorized.stream().collect(Collectors.toMap(Function.identity(), n -> store)));
        if (snapshots == null) throw new IllegalStateException("Missing original offer facts");
        // Legacy stock readers iterate all markets. Ambiguous identities cannot provide scoped availability.
        var variants = skus.selectList(Wrappers.<PrdSku>lambdaQuery().select(PrdSku::getSkuNo)
                .in(PrdSku::getSkuNo, authorized)).stream()
                .collect(Collectors.groupingBy(PrdSku::getSkuNo, Collectors.counting()));
        // 不记库存的菜不看商城库存，与库存归库存服务管时一样显示为不计数；看了会读到 0，被当成售完
        var tracked = "PLATFORM".equals(authority) ? managed.managedSkus(authorized) : Set.<String>of();
        var safeStock = authorized.stream()
                .filter(n -> tracked.contains(n) && variants.getOrDefault(n, 0L) == 1L).toList();
        var quantities = safeStock.isEmpty() ? Map.<String,Integer>of() : stock.available(safeStock, store);
        if (quantities == null) throw new IllegalStateException("Missing original stock response");
        String currency = homeCurrency();
        var result = new ArrayList<Offer>();
        for (String number : authorized) {
            var source = bySku.get(number);
            var snapshot = snapshots.get(number);
            if (snapshot == null) throw new IllegalStateException("Missing original price snapshot");
            if (!number.equals(snapshot.skuNo()) || !source.getGoodsNo().equals(snapshot.goodsNo())
                    || !entity.equals(snapshot.merchantNo()) || !store.equals(snapshot.storeNo())) {
                throw new IllegalStateException("Original offer ownership changed");
            }
            if (!snapshot.onSale()) continue;
            // 三层都没标价时快照给的是 0，不能当成 0 元；标了价才认快照的价（已叠限时特价）
            boolean knownPrice = snapshot.price() >= 0 && listed.get(number).known();
            Integer available = safeStock.contains(number) ? quantities.get(number) : null;
            if (available != null && available < 0) throw new IllegalStateException("Invalid original stock quantity");
            result.add(new Offer(number, source.getGoodsNo(), entity, store,
                    knownPrice ? snapshot.price() : null, knownPrice ? currency : null,
                    knownPrice ? "KNOWN" : "UNAVAILABLE", available, available == null ? "UNKNOWN" : "KNOWN", true));
        }
        return List.copyOf(result);
    }
}
