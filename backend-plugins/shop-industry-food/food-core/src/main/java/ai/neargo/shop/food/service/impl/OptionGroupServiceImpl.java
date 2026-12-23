package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.spi.product.industry.OptionSpecPort;
import ai.neargo.shop.food.policy.ConfigStatusPolicy;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.policy.OptionGroupViews;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.food.service.CatalogCurrencyService;
import ai.neargo.shop.food.policy.CatalogCurrencySession;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CreateOptionGroupReq;
import ai.neargo.shop.food.dto.ReplaceOptionGroupItemsReq;
import ai.neargo.shop.food.dto.OptionGroupMutationVO;
import ai.neargo.shop.food.dto.UpdateOptionGroupReq;
import ai.neargo.shop.food.entity.FnbModifier;
import ai.neargo.shop.food.mapper.FoodMappers.ModifierMapper;
import ai.neargo.shop.food.policy.OptionSelectionPolicy;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.SpecValueCatalogQueryPort;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import ai.neargo.shop.food.dto.CreateOptionGroupResultVO;
import ai.neargo.shop.food.dto.ListOptionGroupsQuery;
import ai.neargo.shop.food.dto.OptionGroupConfigVO;
import ai.neargo.shop.food.dto.OptionGroupResultVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.service.OptionGroupService;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Reuses V1 shared group tables and the platform's atomic command infrastructure. */
public class OptionGroupServiceImpl implements OptionGroupService {
    private final CatalogCurrencyService currencies;
    private final DishProfiles dishes;
    private final ModifierMapper modifiers;
    private final GoodsCatalogQueryPort catalog;
    private final SpecValueCatalogQueryPort specs;
    private final OptionSpecPort options;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idempotency;
    private final ObjectMapper json;
    private final TransactionTemplate writeTransaction;
    private final TransactionTemplate readTransaction;

    public OptionGroupServiceImpl(OptionSpecPort options, ConfigReceipts actions,
            RequestIdempotencyPort idempotency, ObjectMapper json,
            PlatformTransactionManager manager, DishProfiles dishes, ModifierMapper modifiers,
            GoodsCatalogQueryPort catalog, SpecValueCatalogQueryPort specs) {
        this(options, actions, idempotency, json, manager, dishes, modifiers,
                catalog, specs, (entity, store) -> CatalogCurrencySession.legacy(catalog, entity, store));
    }

    /** Currency-aware wiring keeps legacy construction and original command semantics available. */
    public OptionGroupServiceImpl(OptionSpecPort options, ConfigReceipts actions,
            RequestIdempotencyPort idempotency, ObjectMapper json,
            PlatformTransactionManager manager, DishProfiles dishes, ModifierMapper modifiers,
            GoodsCatalogQueryPort catalog, SpecValueCatalogQueryPort specs,
            CatalogCurrencyService currencies) {
        this.currencies = currencies;
        this.dishes = dishes;
        this.modifiers = modifiers;
        this.catalog = catalog;
        this.specs = specs;
        this.options = options;
        this.actions = actions;
        this.idempotency = idempotency;
        this.json = json;
        this.writeTransaction = new TransactionTemplate(manager);
        this.writeTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.readTransaction = new TransactionTemplate(manager);
        this.readTransaction.setReadOnly(true);
        this.readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public OptionGroupMutationVO replaceOptionGroupItems(String entity, String store, String group, String actor,
            ReplaceOptionGroupItemsReq input, String key) {
        identifier(entity);
        identifier(store);
        identifier(group);
        noOuterTransaction();
        if (actor == null || actor.isBlank() || actor.length() > 32 || !actor.equals(actor.trim())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        var req = OptionSelectionPolicy.normalize(input);
        var specNos = req.items().stream().filter(i -> "SPEC_VALUE".equals(i.sourceKind()))
                .map(i -> i.specValueNo()).toList();
        if (!specNos.isEmpty()) {
            var facts = specs.getValues(entity, specNos);
            var seen = new HashSet<String>();
            if (facts == null) throw new IllegalStateException("Missing specification facts");
            for (var fact : facts) {
                if (fact == null || !specNos.contains(fact.valueNo()) || !seen.add(fact.valueNo())
                        || !"ENUM".equals(fact.valueType()) || !visible(entity, fact.valueScope(), fact.valueEntityNo())
                        || !visible(entity, fact.dimScope(), fact.dimEntityNo())) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
            }
            if (seen.size() != specNos.size()) throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var previousLinks = options.linksOfGroup(entity, group, false);
        var requested = new HashSet<>(req.goodsNos());
        var candidates = new ArrayList<String>(previousLinks.stream().map(OptionSpecPort.Link::goodsNo)
                .collect(Collectors.toSet()));
        for (String number : req.goodsNos()) if (!candidates.contains(number)) candidates.add(number);
        var permitted = new HashSet<String>();
        for (int start = 0; start < candidates.size(); start += 256) {
            var chunk = candidates.subList(start, Math.min(start + 256, candidates.size()));
            var facts = catalog.getGoodsBatch(entity, store, chunk);
            if (facts == null) throw new IllegalStateException("Missing product facts");
            for (var fact : facts) {
                if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                        || !chunk.contains(fact.goodsNo()) || !permitted.add(fact.goodsNo())) {
                    throw new IllegalStateException("Invalid product facts");
                }
            }
        }
        if (!permitted.containsAll(requested)) throw BizException.of(ErrorCode.FORBIDDEN);
        var currency = currencies.open(entity, store);
        currency.refresh();
        String scope = FoodCommandFingerprint.scope("REPLACE_OPTION_ITEMS", entity, store);
        String hash = FoodCommandFingerprint.hash("replace-options:v1", group, json.writeValueAsString(req));
        try {
            return writeTransaction.execute(status -> idempotency.execute(key, scope, actor, hash,
                    OptionGroupMutationVO.class, () -> {
                        currency.guardTransaction();
                        return replace(entity, store, group, actor, key, req, permitted);
                    }));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private OptionGroupMutationVO replace(String entity, String store, String group, String actor, String key,
            ReplaceOptionGroupItemsReq req, Set<String> permitted) {
        var row = options.group(entity, group, true);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (req.version() != row.version() || row.version() == Long.MAX_VALUE
                || !("DRAFT".equals(row.status()) || "ACTIVE".equals(row.status()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        BigDecimal defaults = req.items().stream().map(i -> i.defaultQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal minima = req.items().stream().map(i -> i.minQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (defaults.compareTo(row.maxQty()) > 0 || minima.compareTo(row.maxQty()) > 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var before = views(entity, List.of(row)).getFirst();
        var oldItems = before.data().items().stream().collect(Collectors.toMap(i -> i.optionItemNo(), i -> i));
        for (var item : req.items()) {
            var previous = oldItems.get(item.optionItemNo());
            if (previous != null && (!previous.sourceKind().equals(item.sourceKind())
                    || !Objects.equals(previous.specValueNo(), item.specValueNo())
                    || !Objects.equals(previous.modifierNo(), item.modifierNo()))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if ("MODIFIER".equals(item.sourceKind())) {
                var modifier = modifiers.selectOne(Wrappers.<FnbModifier>lambdaQuery()
                        .eq(FnbModifier::getEntityNo, entity).eq(FnbModifier::getModifierNo, item.modifierNo()));
                if (modifier == null || !entity.equals(modifier.getEntityNo())
                        || !item.modifierNo().equals(modifier.getModifierNo())
                        || !("DRAFT".equals(modifier.getStatus()) || "ACTIVE".equals(modifier.getStatus()))
                        || !("ADDON".equals(modifier.getKind()) || "COMBO".equals(modifier.getKind()))) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
            }
        }
        for (String goods : req.goodsNos()) {
            if (dishes.find(entity, goods, false) == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // Delete only mutable definition rows; published revisions and all fact/audit rows remain immutable.
        options.replaceItems(entity, group, req.items().stream().map(item -> new OptionSpecPort.Item(group,
                item.optionItemNo(), item.sourceKind(),
                item.specValueNo() == null ? item.modifierNo() : item.specValueNo(),
                item.minQty(), item.maxQty(), item.defaultQty(), item.sortNo())).toList());
        var links = options.linksOfGroup(entity, group, false);
        var linked = links.stream().map(OptionSpecPort.Link::goodsNo).collect(Collectors.toSet());
        for (var link : links) {
            if (permitted.contains(link.goodsNo()) && !req.goodsNos().contains(link.goodsNo())) {
                options.removeLink(entity, group, link.goodsNo());
            }
        }
        for (String goods : req.goodsNos()) if (!linked.contains(goods)) {
            options.addLink(entity, new OptionSpecPort.Link(goods, group, 0));
        }
        if (!options.updateGroup(new OptionSpecPort.Group(entity, group, row.name(), row.minQty(), row.maxQty(),
                "DRAFT", json.writeValueAsString(req.selectionRules()), row.publishedRevisionNo(), row.version()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        var saved = options.group(entity, group, false);
        var after = views(entity, List.of(saved)).getFirst();
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(entity);
        audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT"));
        audit.setObjectType("OPTION_GROUP");
        audit.setObjectNo(group);
        audit.setAction("REPLACE_OPTION_ITEMS");
        audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(
                FoodCommandFingerprint.scope("REPLACE_OPTION_ITEMS", entity, store), key));
        audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(before)));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(after)));
        actions.record(audit);
        return new OptionGroupMutationVO(group, saved.version());
    }

    @Override
    public OptionGroupMutationVO updateOptionGroup(String entity, String store, String actor,
            UpdateOptionGroupReq req, String key) {
        context(entity, store, actor, key);
        if (req == null || req.version() == null || req.version() < 0 || req.name() == null
                || req.name().isBlank() || req.name().trim().length() > 64) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        identifier(req.configNo());
        var normalized = new UpdateOptionGroupReq(req.configNo(), req.version(), req.name().trim(),
                quantity(req.minQty()), quantity(req.maxQty()));
        if (normalized.minQty().compareTo(normalized.maxQty()) > 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        String scope = FoodCommandFingerprint.scope("UPDATE_OPTION_GROUP", entity, store);
        String hash = FoodCommandFingerprint.hash("update-option-group:v1", json.writeValueAsString(normalized));
        try {
            return writeTransaction.execute(status -> idempotency.execute(key, scope, actor, hash,
                    OptionGroupMutationVO.class, () -> {
                        var row = editable(entity, normalized.configNo(), normalized.version());
                        var before = views(entity, List.of(row)).getFirst();
                        fits(before.data().items(), normalized.maxQty());
                        return save(store, actor, key, "UPDATE_OPTION_GROUP", null, before,
                                new OptionSpecPort.Group(entity, row.groupNo(), normalized.name(),
                                        normalized.minQty(), normalized.maxQty(), "DRAFT", row.selectionRules(),
                                        row.publishedRevisionNo(), row.version()));
                    }));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public OptionGroupMutationVO setStatusOptionGroup(String entity, String store, String actor,
            SetConfigStatusReq req, String key) {
        context(entity, store, actor, key);
        ConfigStatusPolicy.require(req, ConfigStatusPolicy.DISABLED);
        String scope = FoodCommandFingerprint.scope("DISABLE_OPTION_GROUP", entity, store);
        String hash = FoodCommandFingerprint.hash("disable-option-group:v1", json.writeValueAsString(req));
        try {
            return writeTransaction.execute(status -> idempotency.execute(key, scope, actor, hash,
                    OptionGroupMutationVO.class, () -> {
                        var row = editable(entity, req.configNo(), req.version());
                        return save(store, actor, key, "DISABLE_OPTION_GROUP", req.reason(),
                                views(entity, List.of(row)).getFirst(),
                                new OptionSpecPort.Group(entity, row.groupNo(), row.name(), row.minQty(),
                                        row.maxQty(), ConfigStatusPolicy.DISABLED, row.selectionRules(),
                                        row.publishedRevisionNo(), row.version()));
                    }));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 上限调小后，默认带出的和至少要选的都得放得下，否则顾客选不出合法组合。 */
    private static void fits(List<OptionGroupConfigVO.Item> items, BigDecimal maxQty) {
        var defaults = items.stream().map(i -> i.defaultQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        var minima = items.stream().map(i -> i.minQty()).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (defaults.compareTo(maxQty) > 0 || minima.compareTo(maxQty) > 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private OptionSpecPort.Group editable(String entity, String group, long version) {
        var row = options.group(entity, group, true);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (version != row.version() || row.version() == Long.MAX_VALUE
                || !("DRAFT".equals(row.status()) || "ACTIVE".equals(row.status()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return row;
    }

    private OptionGroupMutationVO save(String store, String actor, String key, String action, String reason,
            OptionGroupConfigVO before, OptionSpecPort.Group next) {
        String entity = next.entityNo();
        if (!options.updateGroup(next)) throw BizException.of(ErrorCode.CONFLICT);
        var saved = options.group(entity, next.groupNo(), false);
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(entity);
        audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT"));
        audit.setObjectType("OPTION_GROUP");
        audit.setObjectNo(next.groupNo());
        audit.setAction(action);
        audit.setOperatorNo(actor);
        audit.setReason(reason);
        audit.setRequestNo(FoodCommandFingerprint.hash(FoodCommandFingerprint.scope(action, entity, store), key));
        audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(before)));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(
                views(entity, List.of(saved)).getFirst())));
        actions.record(audit);
        return new OptionGroupMutationVO(next.groupNo(), saved.version());
    }

    private static void context(String entity, String store, String actor, String key) {
        identifier(entity);
        identifier(store);
        if (actor == null || actor.isBlank() || actor.length() > 32 || !actor.equals(actor.trim())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        noOuterTransaction();
    }

    private static boolean visible(String entity, String scope, String owner) {
        return "PLATFORM".equals(scope) || "MERCHANT".equals(scope) && entity.equals(owner);
    }

    @Override
    public CreateOptionGroupResultVO createOptionGroup(String entity, String store, String actor,
            CreateOptionGroupReq req, String key) {
        identifier(entity);
        identifier(store);
        if (actor == null || actor.isBlank() || actor.length() > 32 || !actor.equals(actor.trim())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (req == null || req.name() == null || req.name().isBlank() || req.name().trim().length() > 64) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var normalized = new CreateOptionGroupReq(req.name().trim(), quantity(req.minQty()), quantity(req.maxQty()));
        if (normalized.minQty().compareTo(normalized.maxQty()) > 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        noOuterTransaction();
        var currency = currencies.open(entity, store);
        currency.refresh();
        String scope = FoodCommandFingerprint.scope("CREATE_OPTION_GROUP", entity, store);
        String hash = FoodCommandFingerprint.hash("create-option-group:v1", json.writeValueAsString(normalized));
        try {
            return writeTransaction.execute(status -> idempotency.execute(key, scope, actor, hash,
                    CreateOptionGroupResultVO.class, () -> {
                        currency.guardTransaction();
                        return create(entity, store, actor, key, normalized);
                    }));
        } catch (ConcurrencyFailureException | DuplicateKeyException conflict) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private CreateOptionGroupResultVO create(String entity, String store, String actor, String key,
            CreateOptionGroupReq req) {
        var row = new OptionSpecPort.Group(entity, BizKey.next("FOG"), req.name(), req.minQty(), req.maxQty(),
                "DRAFT", "{}", null, 0);
        options.insertGroup(row);
        var after = views(entity, List.of(row)).getFirst();
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(entity);
        audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT"));
        audit.setObjectType("OPTION_GROUP");
        audit.setObjectNo(row.groupNo());
        audit.setAction("CREATE_OPTION_GROUP");
        audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(
                FoodCommandFingerprint.scope("CREATE_OPTION_GROUP", entity, store), key));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(after)));
        actions.record(audit);
        return new CreateOptionGroupResultVO(row.groupNo(), row.version(), row.status());
    }

    @Override
    public OptionGroupResultVO getOptionGroup(String entity, String store, String config) {
        identifier(entity);
        identifier(store);
        identifier(config);
        noOuterTransaction();
        return readTransaction.execute(status -> {
            var row = options.group(entity, config, false);
            if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
            return new OptionGroupResultVO(views(entity, List.of(row)).getFirst());
        });
    }

    @Override
    public PageData<OptionGroupConfigVO> listOptionGroups(String entity, String store, ListOptionGroupsQuery query) {
        identifier(entity);
        identifier(store);
        noOuterTransaction();
        int page = query == null || query.page() == null ? 1 : query.page();
        int size = query == null || query.size() == null ? 20 : query.size();
        if (page < 1 || size < 1 || size > 100) throw BizException.of(ErrorCode.BAD_REQUEST);
        return readTransaction.execute(status -> {
            var result = options.page(entity, page, size);
            return PageData.of(views(entity, result.rows()), result.total(), page, size);
        });
    }

    private List<OptionGroupConfigVO> views(String entity, List<OptionSpecPort.Group> rows) {
        return OptionGroupViews.of(options, json, entity, rows);
    }

    private static BigDecimal quantity(BigDecimal value) {
        if (value == null || value.signum() < 0) throw BizException.of(ErrorCode.BAD_REQUEST);
        var normalized = value.stripTrailingZeros();
        if (normalized.scale() > 6 || normalized.compareTo(new BigDecimal("999999999999.999999")) > 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return normalized.signum() == 0 ? BigDecimal.ZERO : normalized;
    }

    private static void identifier(String value) {
        if (value == null || value.isBlank() || value.length() > 32 || !value.equals(value.trim())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private static void noOuterTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Option-group operations cannot join an existing transaction");
        }
    }
}
