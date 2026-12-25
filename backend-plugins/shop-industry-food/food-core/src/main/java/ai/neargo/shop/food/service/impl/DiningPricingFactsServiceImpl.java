package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.CatalogQuery;
import ai.neargo.shop.food.dto.CatalogVO;
import ai.neargo.shop.food.dto.DiningDeliveryContracts.DeliverySnapshot;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.DiningPriceFacts.DependencyRef;
import ai.neargo.shop.food.dto.DiningPriceFacts.MenuRef;
import ai.neargo.shop.food.dto.DiningPriceFacts.Payload;
import ai.neargo.shop.food.dto.DiningPriceFacts.Restriction;
import ai.neargo.shop.food.dto.MenuPublicationSnapshot;
import ai.neargo.shop.food.dto.SalesQuotaClaimVO;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.DiningPriceFactsPolicy;
import ai.neargo.shop.food.policy.DiningPriceSourcePolicy;
import ai.neargo.shop.food.policy.MenuPublicationDocuments;
import ai.neargo.shop.food.policy.PublicationDocuments;
import ai.neargo.shop.food.service.CatalogService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.DiningDeliveryService;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.food.lifecycle.FoodFeeSourceLifecycle;
import ai.neargo.shop.food.service.SalesRestrictionService;
import ai.neargo.shop.food.service.support.OwnQuotaClaims;
import ai.neargo.shop.food.service.support.PriceFactsReuse;
import ai.neargo.shop.spi.product.DishOfferFacts;
import ai.neargo.shop.spi.product.DishOfferQueryPort;
import ai.neargo.shop.spi.product.DishOfferQueryPort.Offer;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.SkuIdentityFact;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Two independent authorized reads detect drift; this is neither a reservation nor an atomic
 * checkout.
 */
public class DiningPricingFactsServiceImpl implements DiningPricingFactsService {
    private FoodFeeSourceLifecycle feeSources;
    private OrderBatchMapper batches;

    /** 送单途中重算要认得出自己占的限量 */
    @Autowired(required = false)
    public void setBatches(OrderBatchMapper batches) {
        this.batches = batches;
    }

    @Autowired(required = false)
    public void setFeeSources(FoodFeeSourceLifecycle fees) {
        this.feeSources = fees;
    }

    private final CheckCartService carts;
    private final CatalogService catalog;
    private final ConfigRevisionService revisions;
    private final DishOfferQueryPort offers;
    private final SalesRestrictionService restrictions;
    private final StoreCardQueryPort stores;
    private final ObjectMapper json;
    private DiningDeliveryService delivery;

    @Autowired
    public void setDiningDelivery(DiningDeliveryService delivery) {
        this.delivery = delivery;
    }

    public DiningPricingFactsServiceImpl(
            CheckCartService carts,
            CatalogService catalog,
            ConfigRevisionService revisions,
            DishOfferQueryPort offers,
            SalesRestrictionService restrictions,
            StoreCardQueryPort stores,
            ObjectMapper json) {
        this.carts = carts;
        this.catalog = catalog;
        this.revisions = revisions;
        this.offers = offers;
        this.restrictions = restrictions;
        this.stores = stores;
        this.json = json;
    }

    @Override
    public DiningPriceFacts staff(String entity, String store, String cart, long expectedVersion) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(cart);
        CartInputPolicy.version(expectedVersion);
        return stable(
                Arrays.asList("STAFF", entity, store, cart, expectedVersion),
                () ->
                        read(
                                evidence(carts.getCart(entity, store, cart).cart()),
                                entity,
                                store,
                                cart,
                                expectedVersion,
                                null));
    }

    @Override
    public DiningPriceFacts customer(String cart, CartAccess access, long expectedVersion) {
        CartInputPolicy.key(cart);
        CartInputPolicy.version(expectedVersion);
        if (access == null) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return stable(
                Arrays.asList("CUSTOMER", cart, access, expectedVersion),
                () ->
                        read(
                                evidence(carts.customerGetCart(cart, access).cart()),
                                null,
                                null,
                                cart,
                                expectedVersion,
                                access));
    }

    /** 报价、送单的一次请求里问过同一辆车的，接着用；零售占好库存后的最后核对会重新读。 */
    private DiningPriceFacts stable(List<Object> key, Supplier<DiningPriceFacts> read) {
        return PriceFactsReuse.once(key, () -> stable(read));
    }

    private DiningPriceFacts stable(Supplier<DiningPriceFacts> read) {
        var first = read.get();
        var second = read.get();
        if (!first.sourceHash().equals(second.sourceHash())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return second;
    }

    /** 下单先锁车（提交中）再重算价。锁不改版本与内容，按开着的车取证，才与顾客确认过的报价对得上。 */
    private static CartVO evidence(CartVO cart) {
        return cart == null || !"SUBMITTING".equals(cart.status()) ? cart
                : new CartVO(cart.cartNo(), cart.storeNo(), cart.checkNo(), cart.sessionNo(), cart.buyerNo(), "OPEN",
                        cart.orderSource(), cart.fulfillment(), cart.scheduledAt(), cart.version(), cart.lines());
    }

    private DiningPriceFacts read(
            CartVO cart,
            String expectedEntity,
            String expectedStore,
            String cartNo,
            long version,
            CartAccess access) {
        if (cart == null
                || !cartNo.equals(cart.cartNo())
                || expectedStore != null && !expectedStore.equals(cart.storeNo())) {
            throw blocked();
        }
        if (cart.version() == null || cart.version() != version) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        var cards = stores.cards(List.of(cart.storeNo()));
        var card = cards == null ? null : cards.get(cart.storeNo());
        if (card == null || !cart.storeNo().equals(card.storeNo()) || !card.active()) {
            throw blocked();
        }
        String entity = card.entityNo();
        CartInputPolicy.key(entity);
        if (expectedEntity != null && !expectedEntity.equals(entity)) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        String subject =
                access == null
                        ? null
                        : access.sessionNo() != null
                                ? access.sessionNo()
                                : cart.sessionNo() != null ? cart.sessionNo() : access.buyerNo();
        if (access != null && subject == null) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return OwnQuotaClaims.during(ownQuota(entity, cartNo),
                () -> compose(cart, entity, cartNo, version, access, subject));
    }

    /** 这辆车正在送的那一批占下的限量；没在送就是空的 */
    private List<SalesQuotaClaimVO> ownQuota(String entity, String cartNo) {
        if (batches == null) return List.of();
        return DataScopeContext.executeWithoutScope(() -> batches.selectList(Wrappers.<FnbOrderBatch>lambdaQuery()
                        .select(FnbOrderBatch::getQuotaClaimRefs)
                        .eq(FnbOrderBatch::getEntityNo, entity).eq(FnbOrderBatch::getCartNo, cartNo)
                        .in(FnbOrderBatch::getStatus, "PREPARED", "PLACING", "UNKNOWN")).stream()
                .map(FnbOrderBatch::getQuotaClaimRefs).filter(Objects::nonNull)
                .flatMap(refs -> Arrays.stream(json.readValue(refs, SalesQuotaClaimVO[].class))).toList());
    }

    private DiningPriceFacts compose(CartVO cart, String entity, String cartNo, long version, CartAccess access,
            String subject) {
        CatalogVO display =
                access != null && "QR".equals(cart.orderSource())
                        ? catalog.guest(
                                cart.storeNo(), subject, access.accessToken(), access.buyerNo())
                        : catalog.read(
                                entity,
                                cart.storeNo(),
                                new CatalogQuery(cart.orderSource(), cart.fulfillment(), null));
        if (cart.scheduledAt() != null) {
            display = catalog.scheduledCart(entity, cart.storeNo(), cartNo);
        }
        var required = DiningPriceSourcePolicy.requiredSkus(cart, display, json);
        var identities = new TreeMap<String, SkuIdentityFact>();
        var menus = frozenMenus(entity, cart, display, required, identities);
        var live = liveOffers(entity, cart.storeNo(), required, identities);
        var units = DiningPriceSourcePolicy.compose(cart, display, live, json);
        var consumed = new TreeMap<String, BigDecimal>();
        for (var unit : units) {
            consumed.merge(unit.skuNo(), unit.quantity(), BigDecimal::add);
        }
        var decisions = new ArrayList<Restriction>();
        var limits = restrictions.evaluateAll(
                entity, cart.storeNo(), consumed.keySet(), cart.orderSource(), cart.fulfillment());
        for (var entry : consumed.entrySet()) {
            var offer = live.get(entry.getKey());
            if (DiningPriceSourcePolicy.finishedStock(entry.getKey(), units, display.menus())
                    && "KNOWN".equals(offer.stockStatus())
                    && entry.getValue().compareTo(BigDecimal.valueOf(offer.available())) > 0) {
                throw blocked();
            }
            var result = limits.get(entry.getKey());
            if (result == null
                    || !Boolean.FALSE.equals(result.blocked())
                    || result.restrictions() == null
                    || result.originalStockKnown() == null
                    || result.remainingQuota() != null
                            && entry.getValue().compareTo(result.remainingQuota()) > 0) {
                throw blocked();
            }
            decisions.add(
                    new Restriction(
                            entry.getKey(),
                            result.blocked(),
                            result.remainingQuota(),
                            result.originalStockKnown(),
                            result.restrictions().stream()
                                    .sorted(Comparator.comparing(r -> r.restrictionNo()))
                                    .toList()));
        }
        long amount = 0;
        for (var unit : units) {
            amount = Math.addExact(amount, unit.amountMinor());
        }
        var currencies = live.values().stream().map(Offer::currency).distinct().toList();
        if (currencies.size() != 1) throw blocked();
        String currency = currencies.getFirst();
        new MoneyMinor(currency, amount).requireNonNegative().requireJsonSafe();
        var payload =
                new Payload(
                        entity,
                        subject,
                        cart,
                        menus,
                        List.copyOf(identities.values()),
                        required.stream().map(live::get).toList(),
                        decisions,
                        units,
                        new DiningPriceFacts.Composition(
                                display.menus().stream()
                                        .filter(
                                                m ->
                                                        menus.stream()
                                                                .anyMatch(
                                                                        ref ->
                                                                                ref.menuNo()
                                                                                        .equals(
                                                                                                m
                                                                                                        .menuNo())))
                                        .sorted(Comparator.comparing(m -> m.menuNo()))
                                        .toList(),
                                display.items().stream()
                                        .filter(
                                                i ->
                                                        cart.lines().stream()
                                                                .anyMatch(
                                                                        l ->
                                                                                l.menuNo()
                                                                                                .equals(
                                                                                                        i
                                                                                                                .menuNo())
                                                                                        && l.menuItemNo()
                                                                                                .equals(
                                                                                                        i
                                                                                                                .menuItemNo())))
                                        .sorted(
                                                Comparator.comparing(
                                                        i -> i.menuNo() + ":" + i.menuItemNo()))
                                        .toList()),
                        currency,
                        amount,
                        delivery(cart, entity));
        var base =
                DiningPriceFactsPolicy.validate(
                        new DiningPriceFacts(2, payload, PricingSnapshotHash.of(payload)),
                        entity,
                        cart.storeNo(),
                        cartNo,
                        version,
                        subject);
        return feeSources == null ? base : feeSources.attach(entity, cart.storeNo(), cart, base);
    }

    private List<MenuRef> frozenMenus(
            String entity,
            CartVO cart,
            CatalogVO display,
            List<String> required,
            Map<String, SkuIdentityFact> identities) {
        var used = cart.lines().stream().map(line -> line.menuNo()).distinct().sorted().toList();
        var result = new ArrayList<MenuRef>();
        for (String number : used) {
            var menu =
                    display.menus().stream()
                            .filter(m -> number.equals(m.menuNo()))
                            .findFirst()
                            .orElseThrow(DiningPricingFactsServiceImpl::blocked);
            var content = revisions.getRevision(entity, cart.storeNo(), menu.revisionNo());
            if (content == null
                    || content.publication() == null
                    || content.definitionSnapshot() == null) {
                throw blocked();
            }
            var pub = content.publication();
            if (!"MENU".equals(pub.configKind())
                    || !number.equals(pub.configNo())
                    || !menu.revisionNo().equals(pub.revisionNo())
                    || menu.revision() != pub.revision()
                    || !"EFFECTIVE".equals(pub.status())
                    || !PublicationDocuments.hash(json, content.definitionSnapshot())
                            .equals(pub.contentHash())) {
                throw blocked();
            }
            MenuPublicationSnapshot body;
            try {
                MenuPublicationDocuments.validate(json, number, content.definitionSnapshot());
                body = json.readValue(content.definitionSnapshot(), MenuPublicationSnapshot.class);
            } catch (RuntimeException invalid) {
                throw blocked();
            }
            if (!entity.equals(body.menu().entityNo())
                    || !cart.storeNo().equals(body.menu().storeNo())) {
                throw blocked();
            }
            for (var identity : body.skuFacts()) {
                if (!required.contains(identity.skuNo())) {
                    continue;
                }
                var prior = identities.putIfAbsent(identity.skuNo(), identity);
                if (prior != null && !prior.equals(identity)) {
                    throw blocked();
                }
            }
            var deps =
                    body.menu().dependencies().stream()
                            .map(
                                    d ->
                                            new DependencyRef(
                                                    d.configKind(),
                                                    d.configNo(),
                                                    d.revisionNo(),
                                                    d.revision(),
                                                    d.contentHash()))
                            .sorted(Comparator.comparing(DependencyRef::revisionNo))
                            .toList();
            result.add(
                    new MenuRef(
                            number, menu.revisionNo(), menu.revision(), pub.contentHash(), deps));
        }
        if (!identities.keySet().equals(new HashSet<>(required))) {
            throw blocked();
        }
        return List.copyOf(result);
    }

    private Map<String, Offer> liveOffers(
            String entity,
            String store,
            List<String> required,
            Map<String, SkuIdentityFact> identities) {
        var result = new HashMap<String, Offer>();
        for (int from = 0; from < required.size(); from += 100) {
            var batch = required.subList(from, Math.min(from + 100, required.size()));
            var found = offers.getOffers(entity, store, batch);
            if (found == null) {
                throw blocked();
            }
            for (var offer : found) {
                if (!DishOfferFacts.valid(offer, entity, store, batch)
                        || !"KNOWN".equals(offer.pricingStatus())
                        || !offer.onSale()
                        || !offer.goodsNo().equals(identities.get(offer.skuNo()).goodsNo())
                        || result.putIfAbsent(offer.skuNo(), offer) != null) {
                    throw blocked();
                }
            }
        }
        if (!result.keySet().equals(identities.keySet())) {
            throw blocked();
        }
        return Map.copyOf(result);
    }

    private static BizException blocked() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    private DeliverySnapshot delivery(CartVO cart, String entity) {
        if (!"DELIVERY".equals(cart.fulfillment())) {
            return null;
        }
        if (delivery == null) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return delivery.get(entity, cart.storeNo(), cart.cartNo());
    }
}
