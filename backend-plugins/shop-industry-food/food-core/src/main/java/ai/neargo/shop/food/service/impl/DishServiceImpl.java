package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.food.policy.OptionGroupViews;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.food.service.CatalogCurrencyService;
import ai.neargo.shop.food.policy.CatalogCurrencySession;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.DishCatalogItemVO;
import ai.neargo.shop.food.dto.DishDetailResultVO;
import ai.neargo.shop.food.dto.ListDishesQuery;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.GoodsSummary;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.DishPresentation;
import ai.neargo.shop.food.dto.DishPresentation.LocalizedName;
import ai.neargo.shop.food.dto.DishResultVO;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.policy.DiningMeasurementPolicy;
import ai.neargo.shop.food.dto.SaveDishReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.DishService;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.food.DishChanged;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.media.MediaAssetQueryPort;
import java.util.HashSet;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Product facts are read before the local atomic write; the restaurant never updates product price or stock. */
public class DishServiceImpl implements DishService {
    private final CatalogCurrencyService currencies;
    private final DishProfiles dishes;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idempotency;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;
    private final GoodsCatalogQueryPort catalog;
    private final MediaAssetQueryPort media;
    private final OptionSpecPort options;
    private final TransactionTemplate readTransaction;

    public DishServiceImpl(DishProfiles dishes, ConfigReceipts actions, RequestIdempotencyPort idempotency,
            OutboxPublisher publisher, ObjectMapper json, PlatformTransactionManager manager,
            GoodsCatalogQueryPort catalog, OptionSpecPort options) {
        this(dishes, actions, idempotency, publisher, json, manager, catalog, options,
                (entity, store, keys) -> { throw new IllegalStateException("Media ownership authority unavailable"); });
    }

    public DishServiceImpl(DishProfiles dishes, ConfigReceipts actions, RequestIdempotencyPort idempotency,
            OutboxPublisher publisher, ObjectMapper json, PlatformTransactionManager manager,
            GoodsCatalogQueryPort catalog, OptionSpecPort options, MediaAssetQueryPort media) {
        this(dishes, actions, idempotency, publisher, json, manager, catalog, options,
                media, (entity, store) -> CatalogCurrencySession.legacy(catalog, entity, store));
    }

    /** Currency-aware wiring keeps legacy construction and original command semantics available. */
    public DishServiceImpl(DishProfiles dishes, ConfigReceipts actions, RequestIdempotencyPort idempotency,
            OutboxPublisher publisher, ObjectMapper json, PlatformTransactionManager manager,
            GoodsCatalogQueryPort catalog, OptionSpecPort options, MediaAssetQueryPort media,
            CatalogCurrencyService currencies) {
        this.currencies = currencies;
        this.media = media;
        this.dishes = dishes;
        this.actions = actions;
        this.idempotency = ReleasingIdempotency.wrap(idempotency);
        this.publisher = publisher;
        this.json = json;
        this.catalog = catalog;
        this.options = options;
        this.readTransaction = new TransactionTemplate(manager);
        this.readTransaction.setReadOnly(true);
        this.readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public PageData<DishCatalogItemVO> listDishes(String entity, String store, ListDishesQuery query) {
        identifier(entity); identifier(store); noOuterTransaction();
        int page = query == null || query.page() == null ? 1 : query.page();
        int size = query == null || query.size() == null ? 20 : query.size();
        String kind = query == null ? null : query.dishKind();
        String word = query == null || query.keyword() == null ? "" : query.keyword().trim();
        if (page < 1 || size < 1 || size > 100 || word.length() > 128
                || kind != null && !Set.of("SINGLE", "BUNDLE", "ADDON").contains(kind)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String keyword = word.toLowerCase(Locale.ROOT);
        var rows = dishes.all(entity).stream().filter(row -> kind == null || kind.equals(row.dishKind())).toList();
        var records = new ArrayList<DishCatalogItemVO>();
        long count = 0, offset = (long) (page - 1) * size;
        for (int start = 0; start < rows.size(); start += 256) {
            var chunk = rows.subList(start, Math.min(start + 256, rows.size()));
            var numbers = chunk.stream().map(DishProfiles.Dish::goodsNo).toList();
            var facts = catalog.getGoodsBatch(entity, store, numbers);
            var byNumber = new HashMap<String, GoodsSummary>();
            if (facts == null) throw new IllegalStateException("Missing product batch response");
            for (var fact : facts) {
                if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                        || !numbers.contains(fact.goodsNo()) || byNumber.put(fact.goodsNo(), fact) != null) {
                    throw new IllegalStateException("Invalid product batch response");
                }
            }
            for (var row : chunk) {
                var fact = byNumber.get(row.goodsNo());
                if (fact == null) continue; // Only an explicit authoritative omission excludes this candidate.
                var dish = row.view();
                if (!keyword.isEmpty() && !contains(fact.title(), keyword)
                        && !contains(dish.presentation().displayName(), keyword)
                        && dish.presentation().localizedNames().stream().noneMatch(n -> contains(n.name(), keyword))) continue;
                if (count >= offset && records.size() < size) records.add(new DishCatalogItemVO(dish, fact));
                count++;
            }
        }
        return PageData.of(records, count, page, size);
    }

    @Override
    public DishDetailResultVO getDish(String entity, String store, String goods) {
        identifier(entity); identifier(store); identifier(goods); noOuterTransaction();
        var currency = currencies.open(entity, store);
        var fact = currency.goods(goods);
        if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                || !goods.equals(fact.goodsNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        currency.refresh();
        return readTransaction.execute(status -> {
            currency.requireFresh();
            var row = dishes.find(entity, goods, false);
            if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
            return new DishDetailResultVO(row.view(), optionGroups(entity, goods), goods, fact);
        });
    }

    private List<OptionGroupConfigVO> optionGroups(String entity, String goods) {
        var numbers = options.linksOfGoods(entity, goods, false).stream().map(OptionSpecPort.Link::groupNo).toList();
        if (numbers.isEmpty()) return List.of();
        var heads = options.groups(entity, numbers).stream()
                .collect(Collectors.toMap(OptionSpecPort.Group::groupNo, g -> g));
        if (heads.size() != numbers.size()) throw BizException.of(ErrorCode.CONFLICT);
        return OptionGroupViews.of(options, json, entity, numbers.stream().map(heads::get).toList());
    }

    private static boolean contains(String value, String word) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(word);
    }

    private static void noOuterTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Dish query cannot perform remote lookups inside an existing transaction");
        }
    }

    @Override
    public DishResultVO saveDish(String entity, String store, String goods, String actor, SaveDishReq req, String key) {
        identifier(entity);
        identifier(store);
        identifier(goods);
        if (actor == null || actor.isBlank() || actor.length() > 32) throw BizException.of(ErrorCode.FORBIDDEN);
        text(key, 128);
        var normalized = normalize(req);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Dish command cannot join an existing transaction");
        }
        var currency = currencies.open(entity, store);
        var fact = currency.goods(goods);
        if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                || !goods.equals(fact.goodsNo())) throw BizException.of(ErrorCode.FORBIDDEN);
        verifyMedia(entity, store, normalized.presentation().imageRefs());
        currency.refresh();
        // Draft management is allowed before audit/on-sale; it does not grant sellability.
        String scope = FoodCommandFingerprint.scope("SAVE_DISH", entity, store);
        String hash = FoodCommandFingerprint.hash("save-dish:v1", goods, json.writeValueAsString(normalized));
        try {
            return idempotency.execute(key, scope, actor, hash, DishResultVO.class,
                    () -> transaction.execute(status -> {
                        currency.guardTransaction();
                        return save(entity, store, goods, actor, key, normalized);
                    }));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private void verifyMedia(String entity, String store, List<String> keys) {
        if (keys.isEmpty()) return;
        MediaAssetQueryPort.validateLookup(entity, store, keys);
        var facts = media.getAssets(entity, store, keys);
        var seen = new HashSet<String>();
        if (facts == null || facts.size() > keys.size() || facts.stream().anyMatch(fact ->
                !MediaAssetQueryPort.validFact(fact, entity, store, keys) || !seen.add(fact.assetKey()))) {
            throw new IllegalStateException("Invalid media ownership response");
        }
        if (seen.size() != keys.size()) throw BizException.of(ErrorCode.FORBIDDEN);
    }

    private DishResultVO save(String entity, String store, String goods, String actor, String key, SaveDishReq req) {
        var current = dishes.find(entity, goods, true);
        DishVO before = null;
        if (req.version() == null) {
            if (current != null) throw BizException.of(ErrorCode.CONFLICT);
        } else {
            if (current == null) throw BizException.of(ErrorCode.NOT_FOUND);
            if (req.version() != current.version() || current.version() == Long.MAX_VALUE
                    || current.configVersion() == Long.MAX_VALUE) throw BizException.of(ErrorCode.CONFLICT);
            before = current.view();
        }
        var row = new DishProfiles.Dish(entity, goods, req.dishKind(), req.prepSeconds(),
                current == null ? "DRAFT" : current.status(), req.presentation(), req.measurement(),
                current == null ? 1L : current.configVersion() + 1, current == null ? 0 : current.version());
        if (!(current == null ? dishes.create(row) : dishes.update(row))) throw BizException.of(ErrorCode.CONFLICT);
        var after = dishes.find(entity, goods, false).view();
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(entity);
        audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT"));
        audit.setObjectType("DISH");
        audit.setObjectNo(goods);
        audit.setAction(req.version() == null ? "CREATE_DISH" : "SAVE_DISH");
        audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(FoodCommandFingerprint.scope("SAVE_DISH", entity, store), key));
        audit.setRequestHash(before == null ? null : snapshot(before));
        audit.setResultHash(snapshot(after));
        actions.record(audit);
        publisher.publish(new DishChanged(entity, store, goods, audit.getAction(), after.version(),
                audit.getOperationNo(), before, after), new PublishOptions("FOOD_DISH:" + goods, 1));
        return new DishResultVO(after);
    }

    private String snapshot(DishVO value) { return FoodCommandFingerprint.hash(json.writeValueAsString(value)); }

    private static SaveDishReq normalize(SaveDishReq req) {
        if (req == null || req.dishKind() == null || !Set.of("SINGLE", "BUNDLE", "ADDON").contains(req.dishKind())
                || req.prepSeconds() == null || req.prepSeconds() < 0 || req.presentation() == null
                || req.measurement() == null || req.version() != null && req.version() < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var p = req.presentation();
        if (p.localizedNames().size() > 20) throw BizException.of(ErrorCode.BAD_REQUEST);
        var imageRefs = texts(p.imageRefs(), 20, 512);
        if (imageRefs.stream().anyMatch(key -> !MediaAssetQueryPort.validKey(key))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var locales = new HashSet<String>();
        var names = p.localizedNames().stream().map(n -> {
            String locale = text(n.locale(), 35).toLowerCase(Locale.ROOT);
            if (!locale.matches("[a-z]{2,8}(-[a-z0-9]{1,8})*") || !locales.add(locale)) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            return new LocalizedName(locale, text(n.name(), 128));
        }).toList();
        String name = p.displayName() == null || p.displayName().isBlank() ? null : text(p.displayName(), 128);
        var presentation = new DishPresentation(name, names, imageRefs, texts(p.tags(), 20, 32),
                texts(p.allergenNotes(), 20, 255));
        var m = req.measurement();
        DiningMeasurementPolicy.require(m);
        return new SaveDishReq(req.dishKind(), req.prepSeconds(), presentation,
                m, req.version());
    }

    private static List<String> texts(List<String> values, int count, int length) {
        if (values.size() > count) throw BizException.of(ErrorCode.BAD_REQUEST);
        var result = values.stream().map(v -> text(v, length)).toList();
        if (new HashSet<>(result).size() != result.size()) throw BizException.of(ErrorCode.BAD_REQUEST);
        return result;
    }

    private static String text(String value, int max) {
        if (value == null || value.isBlank() || value.trim().length() > max) throw BizException.of(ErrorCode.BAD_REQUEST);
        return value.trim();
    }

    private static void identifier(String value) {
        if (value == null || value.isBlank() || value.length() > 32 || !value.equals(value.trim())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
}
