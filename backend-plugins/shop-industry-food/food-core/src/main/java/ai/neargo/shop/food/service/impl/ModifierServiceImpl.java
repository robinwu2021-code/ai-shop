package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.policy.ConfigStatusPolicy;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.service.CatalogCurrencyService;
import ai.neargo.shop.food.policy.CatalogCurrencySession;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CreateModifierReq;
import ai.neargo.shop.food.dto.CreateModifierResultVO;
import ai.neargo.shop.food.dto.ListModifiersQuery;
import ai.neargo.shop.food.dto.ModifierComponentInput;
import ai.neargo.shop.food.dto.ModifierConfigVO;
import ai.neargo.shop.food.dto.ModifierMutationVO;
import ai.neargo.shop.food.dto.UpdateModifierReq;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.CommandBusinessKey;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.ProductDraftViews;
import ai.neargo.shop.food.service.ModifierService;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.industry.ModifierPort;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Owns editable serving composition, while original product services retain SKU and financial authority. */
public class ModifierServiceImpl implements ModifierService {
    private final CatalogCurrencyService currencies;
    private final ModifierPort modifiers;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idem;
    private final ObjectMapper json;
    private final GoodsCatalogQueryPort catalog;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public ModifierServiceImpl(ModifierPort modifiers, ConfigReceipts actions,
            RequestIdempotencyPort idem, ObjectMapper json,
            PlatformTransactionManager manager, GoodsCatalogQueryPort catalog) {
        this(modifiers, actions, idem, json, manager, catalog, (entity, store) ->
                CatalogCurrencySession.legacy(catalog, entity, store));
    }

    /** Currency-aware wiring keeps legacy construction and original command semantics available. */
    public ModifierServiceImpl(ModifierPort modifiers, ConfigReceipts actions,
            RequestIdempotencyPort idem, ObjectMapper json,
            PlatformTransactionManager manager, GoodsCatalogQueryPort catalog,
            CatalogCurrencyService currencies) {
        this.currencies = currencies;
        this.modifiers = modifiers;
        this.actions = actions;
        this.idem = ReleasingIdempotency.wrap(idem);
        this.json = json;
        this.catalog = catalog;
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    @Override
    public CreateModifierResultVO createModifier(String entity, String store, String actor,
            CreateModifierReq input, String key) {
        context(entity, store, actor, key);
        var req = normalize(input);
        var currency = currencies.open(entity, store);
        sku(entity, store, req.salesSkuNo(), currency);
        currency.refresh();
        String scope = FoodCommandFingerprint.scope("CREATE_MODIFIER", entity, store);
        String hash = FoodCommandFingerprint.hash("create-modifier:v1", json.writeValueAsString(req));
        try {
            return idem.execute(key, scope, actor, hash, CreateModifierResultVO.class, () -> write.execute(tx -> {
                currency.guardTransaction();
                validateMembers(entity, req);
                var number = CommandBusinessKey.derive("FMOD", "CREATE_MODIFIER", entity, store, actor, key);
                modifiers.insert(new ModifierPort.Modifier(entity, number, req.name(), req.kind(), req.salesSkuNo(),
                        req.inventoryMode(), "DRAFT", null, 0L));
                replaceMembers(entity, number, req.components());
                var after = view(entity, number);
                record(entity, store, actor, key, "CREATE_MODIFIER", null, after);
                return new CreateModifierResultVO(number, after.version(), after.status());
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public ModifierMutationVO updateModifier(String entity, String store, String number, String actor,
            UpdateModifierReq input, String key) {
        context(entity, store, actor, key);
        identifier(number);
        if (input == null || input.version() == null || input.version() < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var req = normalize(new CreateModifierReq(input.name(), input.kind(), input.salesSkuNo(), input.components(), input.inventoryMode()));
        var currency = currencies.open(entity, store);
        sku(entity, store, req.salesSkuNo(), currency);
        currency.refresh();
        String scope = FoodCommandFingerprint.scope("UPDATE_MODIFIER", entity, store);
        String hash = FoodCommandFingerprint.hash("update-modifier:v1", number, input.version().toString(),
                json.writeValueAsString(req));
        try {
            return idem.execute(key, scope, actor, hash, ModifierMutationVO.class, () -> write.execute(tx -> {
                currency.guardTransaction();
                var row = modifiers.modifier(entity, number, true);
                if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
                if (input.version() != row.version() || row.version() == Long.MAX_VALUE
                        || !req.kind().equals(row.kind()) || !editable(row.status())) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                var before = views(entity, List.of(row)).getFirst();
                String mode = req.inventoryMode() == null ? row.inventoryMode() : req.inventoryMode();
                try {
                    ai.neargo.shop.food.policy.ModifierInventoryMode.resolve(req.kind(), req.salesSkuNo(), mode);
                } catch (IllegalArgumentException invalid) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
                validateMembers(entity, req);
                if (!modifiers.update(new ModifierPort.Modifier(entity, number, req.name(), row.kind(),
                        req.salesSkuNo(), mode, "DRAFT", row.publishedRevisionNo(), row.version()))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                replaceMembers(entity, number, req.components());
                var after = view(entity, number);
                record(entity, store, actor, key, "UPDATE_MODIFIER", before, after);
                return new ModifierMutationVO(number, after.version());
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public ModifierMutationVO setStatusModifier(String entity, String store, String actor,
            SetConfigStatusReq req, String key) {
        context(entity, store, actor, key);
        ConfigStatusPolicy.require(req, ConfigStatusPolicy.DISABLED);
        String scope = FoodCommandFingerprint.scope("DISABLE_MODIFIER", entity, store);
        String hash = FoodCommandFingerprint.hash("disable-modifier:v1", json.writeValueAsString(req));
        try {
            return idem.execute(key, scope, actor, hash, ModifierMutationVO.class, () -> write.execute(tx -> {
                var row = modifiers.modifier(entity, req.configNo(), true);
                if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
                if (req.version() != row.version() || !editable(row.status())) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                var before = views(entity, List.of(row)).getFirst();
                if (!modifiers.update(new ModifierPort.Modifier(entity, row.modifierNo(), row.name(), row.kind(),
                        row.salesSkuNo(), row.inventoryMode(), ConfigStatusPolicy.DISABLED,
                        row.publishedRevisionNo(), row.version()))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                var after = view(entity, row.modifierNo());
                record(entity, store, actor, key, "DISABLE_MODIFIER", before, after, req.reason());
                return new ModifierMutationVO(row.modifierNo(), after.version());
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public PageData<ModifierConfigVO> listModifiers(String entity, String store, ListModifiersQuery query) {
        identifier(entity);
        identifier(store);
        noOuterTransaction();
        int page = query == null || query.page() == null ? 1 : query.page();
        int size = query == null || query.size() == null ? 20 : query.size();
        if (page < 1 || size < 1 || size > 100) throw BizException.of(ErrorCode.BAD_REQUEST);
        return read.execute(tx -> {
            var result = modifiers.page(entity, page, size);
            return PageData.of(views(entity, result.rows()), result.total(), page, size);
        });
    }

    private void validateMembers(String entity, CreateModifierReq req) {
        for (var part : req.components()) {
            var member = modifiers.modifier(entity, part.memberNo(), true);
            if (member == null || !"ADDON".equals(member.kind()) || !editable(member.status())) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        }
    }

    private void replaceMembers(String entity, String number, List<ModifierComponentInput> inputs) {
        modifiers.replaceMembers(entity, number, inputs.stream().map(input -> new ModifierPort.Member(number,
                BizKey.next("FMCP"), input.memberNo(), input.quantity())).toList());
    }

    private void sku(String entity, String store, String number, CatalogCurrencySession currency) {
        if (number == null) return;
        var fact = currency.sku(number);
        if (fact == null || !entity.equals(fact.entityNo()) || !store.equals(fact.storeNo())
                || !number.equals(fact.skuNo()) || fact.goodsNo() == null || fact.goodsNo().isBlank()
                || fact.goodsNo().length() > 32 || !fact.goodsNo().equals(fact.goodsNo().trim())
                || fact.version() < 0) {
            throw new IllegalStateException("Invalid original SKU identity");
        }
    }

    private ModifierConfigVO view(String entity, String number) {
        return views(entity, List.of(modifiers.modifier(entity, number, false))).getFirst();
    }

    private List<ModifierConfigVO> views(String entity, List<ModifierPort.Modifier> rows) {
        if (rows.isEmpty()) return List.of();
        var members = modifiers.members(entity, rows.stream().map(ModifierPort.Modifier::modifierNo).toList())
                .stream().collect(Collectors.groupingBy(ModifierPort.Member::comboNo));
        return rows.stream().map(row -> ProductDraftViews.modifier(row,
                members.getOrDefault(row.modifierNo(), List.of()))).toList();
    }

    private void record(String entity, String store, String actor, String key, String action,
            ModifierConfigVO before, ModifierConfigVO after) {
        record(entity, store, actor, key, action, before, after, null);
    }

    private void record(String entity, String store, String actor, String key, String action,
            ModifierConfigVO before, ModifierConfigVO after, String reason) {
        var audit = new FnbOperationReceipt();
        audit.setEntityNo(entity);
        audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT"));
        audit.setObjectType("MODIFIER");
        audit.setObjectNo(after.configNo());
        audit.setAction(action);
        audit.setOperatorNo(actor);
        audit.setReason(reason);
        audit.setRequestNo(FoodCommandFingerprint.hash(FoodCommandFingerprint.scope(action, entity, store), key));
        if (before != null) audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(before)));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(after)));
        actions.record(audit);
    }

    private static CreateModifierReq normalize(CreateModifierReq input) {
        if (input == null || input.name() == null || input.name().isBlank() || input.name().trim().length() > 64
                || !("ADDON".equals(input.kind()) || "COMBO".equals(input.kind()))
                || input.components() == null || input.components().size() > 100) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (input.salesSkuNo() != null) identifier(input.salesSkuNo());
        if ("ADDON".equals(input.kind()) != input.components().isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        var seen = new HashSet<String>();
        var parts = input.components().stream().map(p -> {
            if (p == null) throw BizException.of(ErrorCode.BAD_REQUEST);
            identifier(p.memberNo());
            if (!seen.add(p.memberNo()) || p.quantity() == null || p.quantity().signum() <= 0) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            var qty = p.quantity().stripTrailingZeros();
            if (qty.scale() > 3 || qty.compareTo(new BigDecimal("999999999.999")) > 0) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            return new ModifierComponentInput(p.memberNo(), qty);
        }).sorted(Comparator.comparing(ModifierComponentInput::memberNo)).toList();
        if (input.inventoryMode() != null) {
            try {
                ai.neargo.shop.food.policy.ModifierInventoryMode.resolve(
                        input.kind(), input.salesSkuNo(), input.inventoryMode());
            } catch (IllegalArgumentException invalid) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
        }
        return new CreateModifierReq(input.name().trim(), input.kind(), input.salesSkuNo(), parts,
                input.inventoryMode());
    }

    private static boolean editable(String status) { return "DRAFT".equals(status) || "ACTIVE".equals(status); }

    private static void context(String entity, String store, String actor, String key) {
        identifier(entity);
        identifier(store);
        identifier(actor);
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
        noOuterTransaction();
    }

    private static void identifier(String value) {
        if (value == null || value.isBlank() || value.length() > 32 || !value.equals(value.trim())) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    private static void noOuterTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Modifier operations cannot join an existing transaction");
        }
    }
}
