package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.service.CatalogCurrencyService;
import ai.neargo.shop.food.policy.CatalogCurrencySession;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.BundleConfigVO;
import ai.neargo.shop.food.dto.BundleMutationVO;
import ai.neargo.shop.food.dto.CreateBundleReq;
import ai.neargo.shop.food.dto.CreateBundleResultVO;
import ai.neargo.shop.food.dto.GetBundleVO;
import ai.neargo.shop.food.dto.ListBundlesQuery;
import ai.neargo.shop.food.dto.ReplaceBundleDefinitionReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.food.policy.BundleDefinitionPolicy;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.ProductDraftViews;
import ai.neargo.shop.food.service.BundleService;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.industry.BundlePort;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Original SKUs remain authoritative; editable serving composition is kept by the product module. */
public class BundleServiceImpl implements BundleService {
    private final CatalogCurrencyService currencies;
    private final BundlePort bundles;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private final GoodsCatalogQueryPort catalog;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public BundleServiceImpl(BundlePort bundles, ConfigReceipts actions, RequestIdempotencyPort idem, ObjectMapper json,
            PlatformTransactionManager manager, GoodsCatalogQueryPort catalog) {
        this(bundles, actions, idem, json, manager, catalog, (entity, store) ->
                CatalogCurrencySession.legacy(catalog, entity, store));
    }

    /** Currency-aware wiring keeps legacy construction and original command semantics available. */
    public BundleServiceImpl(BundlePort bundles, ConfigReceipts actions, RequestIdempotencyPort idem, ObjectMapper json,
            PlatformTransactionManager manager, GoodsCatalogQueryPort catalog,
            CatalogCurrencyService currencies) {
        this.currencies = currencies;
        this.bundles = bundles; this.actions = actions;
        this.idem = ReleasingIdempotency.wrap(idem); this.json = json; this.catalog = catalog;
        write = new TransactionTemplate(manager);
        // 套餐头与商家自定义规格同表：串行化下查不到的编号会锁住空档，商家新建规格要等本事务结束。
        // 改用读已提交，嵌套检查放在写入之后：两边同时进行时，后查的一方要么等到对方提交再看见，要么死锁退出一方。
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public CreateBundleResultVO createBundle(String entity, String store, String actor,
            CreateBundleReq req, String key) {
        context(entity, store, actor, key);
        if (req == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        BundleDefinitionPolicy.identifier(req.skuNo());
        String scope = FoodCommandFingerprint.scope("CREATE_BUNDLE", entity, store);
        String hash = FoodCommandFingerprint.hash("create-bundle:v1", req.skuNo());
        var replay = completed(key, scope, actor, hash, CreateBundleResultVO.class);
        if (replay.isPresent()) return replay.get();
        var currency = currencies.open(entity, store);
        sku(entity, store, req.skuNo(), currency);
        currency.refresh();
        try {
            return write.execute(tx -> idem.execute(key, scope, actor, hash, CreateBundleResultVO.class, () -> {
                currency.guardTransaction();
                bundles.insertHead(new BundlePort.Head(entity, req.skuNo(), 0L, "DRAFT", null, 0L));
                if (bundles.usedAsMember(entity, req.skuNo())) throw BizException.of(ErrorCode.BAD_REQUEST);
                var after = view(entity, head(entity, req.skuNo(), false));
                record(entity, store, actor, key, "CREATE_BUNDLE", null, after);
                return new CreateBundleResultVO(after.configNo(), after.version(), after.status());
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public BundleMutationVO replaceDefinition(String entity, String store, String number, String actor,
            ReplaceBundleDefinitionReq input, String key) {
        context(entity, store, actor, key);
        BundleDefinitionPolicy.identifier(number);
        var req = BundleDefinitionPolicy.normalize(input);
        String scope = FoodCommandFingerprint.scope("REPLACE_BUNDLE_DEFINITION", entity, store);
        String hash = FoodCommandFingerprint.hash("replace-bundle:v1", number, json.writeValueAsString(req));
        var replay = completed(key, scope, actor, hash, BundleMutationVO.class);
        if (replay.isPresent()) return replay.get();
        var skus = new HashSet<String>(); skus.add(number);
        req.choices().forEach(c -> skus.add(c.skuNo()));
        req.groups().forEach(g -> { if (g.baseSkuNo() != null) skus.add(g.baseSkuNo()); });
        var currency = currencies.open(entity, store);
        for (var sku : skus.stream().sorted().toList()) sku(entity, store, sku, currency);
        currency.refresh();
        try {
            return write.execute(tx -> idem.execute(key, scope, actor, hash, BundleMutationVO.class, () -> {
                currency.guardTransaction();
                var row = head(entity, number, true);
                if (req.version() != row.version() || row.version() == Long.MAX_VALUE
                        || row.configVersion() == Long.MAX_VALUE
                        || !("DRAFT".equals(row.status()) || "ACTIVE".equals(row.status()))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                var before = view(entity, row);
                skus.remove(number);
                if (req.choices().stream().anyMatch(c -> number.equals(c.skuNo()))
                        || req.groups().stream().anyMatch(g -> number.equals(g.baseSkuNo()))) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
                keepsIdentity(before, req);
                bundles.replaceDefinition(entity, number, new BundlePort.Definition(
                        req.groups().stream().map(g -> new BundlePort.Group(g.groupNo(), g.name(), g.minQty(),
                                g.maxQty(), g.baseSkuNo(), g.sortNo())).toList(),
                        req.choices().stream().map(c -> new BundlePort.Choice(c.choiceNo(), c.groupNo(), c.skuNo(),
                                c.unitsPerPick(), c.priceMode(), c.defaultQty(), c.minQty(), c.maxQty(),
                                c.sortNo())).toList()));
                if (!bundles.heads(entity, skus, true).isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
                if (!bundles.updateHead(new BundlePort.Head(entity, number, row.configVersion() + 1, "DRAFT",
                        row.publishedRevisionNo(), row.version()))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                var after = view(entity, head(entity, number, false));
                record(entity, store, actor, key, "REPLACE_BUNDLE_DEFINITION", before, after);
                return new BundleMutationVO(number, after.version());
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 可选项编号认定了就不能换组或换 SKU；编号被别的套餐占用由唯一键挡住。 */
    private static void keepsIdentity(BundleConfigVO before, ReplaceBundleDefinitionReq req) {
        for (var choice : req.choices()) {
            if (before.data().choices().stream().anyMatch(old -> old.choiceNo().equals(choice.choiceNo())
                    && !(old.groupNo().equals(choice.groupNo()) && old.skuNo().equals(choice.skuNo())))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
    }

    @Override
    public GetBundleVO getBundle(String entity, String store, String number) {
        queryContext(entity, store); BundleDefinitionPolicy.identifier(number);
        return read.execute(tx -> new GetBundleVO(view(entity, head(entity, number, false))));
    }

    @Override
    public PageData<BundleConfigVO> listBundles(String entity, String store, ListBundlesQuery query) {
        queryContext(entity, store);
        int page = query == null || query.page() == null ? 1 : query.page();
        int size = query == null || query.size() == null ? 20 : query.size();
        if (page < 1 || size < 1 || size > 100) throw BizException.of(ErrorCode.BAD_REQUEST);
        return read.execute(tx -> {
            var result = bundles.page(entity, page, size);
            return PageData.of(result.rows().stream().map(row -> view(entity, row)).toList(),
                    result.total(), page, size);
        });
    }

    private BundlePort.Head head(String entity, String number, boolean lock) {
        var row = bundles.head(entity, number, lock);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private BundleConfigVO view(String entity, BundlePort.Head row) {
        var definition = bundles.definition(entity, row.skuNo());
        return ProductDraftViews.bundle(row, ProductDraftViews.groups(definition),
                ProductDraftViews.choices(definition));
    }

    private void sku(String entity, String store, String number, CatalogCurrencySession currency) {
        var fact = currency.sku(number);
        if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                || !number.equals(fact.skuNo()) || fact.goodsNo() == null || fact.goodsNo().isBlank()
                || fact.goodsNo().length() > 32 || !fact.goodsNo().equals(fact.goodsNo().trim()) || fact.version() < 0) {
            throw new IllegalStateException("Invalid original SKU identity");
        }
    }

    private <T> Optional<T> completed(String key, String scope, String actor, String hash, Class<T> type) {
        return read.execute(tx -> idem.findCompleted(key, scope, actor, hash, type));
    }

    private void record(String entity, String store, String actor, String key, String action,
            BundleConfigVO before, BundleConfigVO after) {
        var audit = new FnbOperationReceipt(); audit.setEntityNo(entity); audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT")); audit.setObjectType("BUNDLE"); audit.setObjectNo(after.configNo());
        audit.setAction(action); audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(FoodCommandFingerprint.scope(action, entity, store), key));
        if (before != null) audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(before)));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(after))); actions.record(audit);
    }

    private static void context(String entity, String store, String actor, String key) {
        queryContext(entity, store); BundleDefinitionPolicy.identifier(actor);
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
    }
    private static void queryContext(String entity, String store) {
        BundleDefinitionPolicy.identifier(entity); BundleDefinitionPolicy.identifier(store);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Bundle operations cannot join an existing transaction");
        }
    }
}
