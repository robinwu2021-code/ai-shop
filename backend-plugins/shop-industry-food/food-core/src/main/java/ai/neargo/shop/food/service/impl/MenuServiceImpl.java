package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.dto.SetConfigStatusReq;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeMapper;
import ai.neargo.shop.food.entity.FnbRecipe;
import ai.neargo.shop.food.policy.ConfigStatusPolicy;
import ai.neargo.shop.food.service.CatalogCurrencyService;
import ai.neargo.shop.food.policy.CatalogCurrencySession;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.MenuContextsResultVO;
import ai.neargo.shop.food.dto.MenuContextInput;
import ai.neargo.shop.food.dto.ReplaceMenuContextsReq;
import ai.neargo.shop.food.dto.DisableMenuReq;
import ai.neargo.shop.food.mapper.FoodMappers.MenuChannelBindingMapper;
import ai.neargo.shop.food.entity.FnbMenuChannelBinding;
import ai.neargo.shop.food.policy.MenuContextDefinitions;
import ai.neargo.shop.food.spi.MenuChannelAuthorityPort;
import java.util.function.Supplier;
import ai.neargo.shop.food.dto.CreateMenuReq;
import ai.neargo.shop.food.dto.CreateMenuResultVO;
import ai.neargo.shop.food.dto.ListMenusQuery;
import ai.neargo.shop.food.dto.MenuConfigResultVO;
import ai.neargo.shop.food.dto.MenuResultVO;
import ai.neargo.shop.food.dto.MenuPublicationSnapshot;
import ai.neargo.shop.food.dto.MenuVO;
import ai.neargo.shop.food.dto.UpdateMenuReq;
import ai.neargo.shop.food.dto.MenuScheduleVO;
import ai.neargo.shop.food.dto.MenuCompositionVO;
import ai.neargo.shop.food.dto.MenuCompositionResultVO;
import ai.neargo.shop.food.dto.ReplaceMenuCompositionReq;
import ai.neargo.shop.food.policy.MenuCompositionSource;
import ai.neargo.shop.food.policy.MenuCompositionDefinitions;
import ai.neargo.shop.food.dto.MenuScheduleResultVO;
import ai.neargo.shop.food.dto.ReplaceMenuScheduleReq;
import ai.neargo.shop.food.dto.WeekScheduleInput;
import ai.neargo.shop.food.dto.ExceptionInput;
import ai.neargo.shop.food.policy.MenuScheduleDefinitions;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.support.CommandBusinessKey;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.MenuDefinitionPolicy;
import ai.neargo.shop.food.policy.MenuDrafts;
import ai.neargo.shop.food.service.MenuService;
import ai.neargo.shop.food.policy.MenuWorkingDefinitionAccess;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.food.MenuChanged;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Single-store editing cannot silently mutate shared menus or reinterpret their published snapshots. */
public class MenuServiceImpl implements MenuService, MenuWorkingDefinitionAccess {
    private final CatalogCurrencyService currencies;
    private final MenuChannelBindingMapper channels;
    private final Supplier<MenuChannelAuthorityPort> channelAuthority;
    private final MenuCompositionSource composition;
    private final MenuDrafts menus;
    private final StoreMenuPort port;
    private final StorePolicyMapper policies;
    private final ConfigReceipts actions;
    private final RequestIdempotencyPort idem;
    private final OutboxPublisher publisher;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private RecipeMapper recipes;
    private ConfigRevisionMapper revisions;
    private boolean channelsOpen = true;

    public MenuServiceImpl(StoreMenuPort port, StorePolicyMapper policies, ConfigReceipts actions,
            RequestIdempotencyPort idem, OutboxPublisher publisher, ObjectMapper json,
            PlatformTransactionManager manager, Clock clock, MenuCompositionSource composition,
            MenuChannelBindingMapper channels, Supplier<MenuChannelAuthorityPort> channelAuthority) {
        this(port, policies, actions, idem, publisher, json, manager, clock, composition, channels,
                channelAuthority, composition::legacySession);
    }

    /** Currency-aware wiring keeps legacy construction and original command semantics available. */
    public MenuServiceImpl(StoreMenuPort port, StorePolicyMapper policies, ConfigReceipts actions,
            RequestIdempotencyPort idem, OutboxPublisher publisher, ObjectMapper json,
            PlatformTransactionManager manager, Clock clock, MenuCompositionSource composition,
            MenuChannelBindingMapper channels, Supplier<MenuChannelAuthorityPort> channelAuthority,
            CatalogCurrencyService currencies) {
        this.currencies = currencies;
        this.channels = channels; this.channelAuthority = channelAuthority;
        this.composition = composition;
        this.port = port; this.menus = new MenuDrafts(port, json);
        this.policies = policies; this.actions = actions;
        this.idem = ReleasingIdempotency.wrap(idem); this.publisher = publisher; this.json = json; this.clock = clock;
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 渠道餐牌绑定的表没建时，菜单照常能设，只是不能绑外卖渠道。 */
    public MenuServiceImpl withChannelTables(boolean present) {
        channelsOpen = present;
        return this;
    }

    @Override
    public CreateMenuResultVO createMenu(String entity, String store, String actor, CreateMenuReq req, String key) {
        context(entity, store, actor, key); MenuDefinitionPolicy.create(req);
        String scope = FoodCommandFingerprint.scope("CREATE_MENU", entity, store);
        String hash = FoodCommandFingerprint.hash("create-menu:v1", json.writeValueAsString(req));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, CreateMenuResultVO.class));
        if (replay.isPresent()) return replay.get();
        String number = CommandBusinessKey.derive("FMNU", "CREATE_MENU", entity, store, actor, key);
        try {
            return idem.execute(key, scope, actor, hash, CreateMenuResultVO.class, () -> {
                // 草稿没有版本号，表上的唯一键挡不住第二张同号草稿；上一次其实写成了就在这里回冲突
                if (read.execute(tx -> menus.find(entity, store, number, false)) != null) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                return write.execute(tx -> {
                    timezone(entity, store, req.timezone());
                    var row = new MenuDrafts.Menu(entity, store, number, req.name(), req.menuType(),
                            req.timezone(), null, null, req.priority(), req.exclusiveGroup(), StoreMenuPort.DRAFT, 0,
                            List.of(), Map.of(), null, 0);
                    menus.insert(row);
                    record(entity, store, actor, key, "CREATE_MENU", null, row.view());
                    return new CreateMenuResultVO(row.menuNo(), 0L, "DRAFT");
                });
            });
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public MenuResultVO updateMenu(String entity, String store, String number, String actor,
            UpdateMenuReq req, String key) {
        context(entity, store, actor, key); MenuDefinitionPolicy.key(number); MenuDefinitionPolicy.update(req);
        String scope = FoodCommandFingerprint.scope("UPDATE_MENU", entity, store);
        String hash = FoodCommandFingerprint.hash("update-menu:v1", number, json.writeValueAsString(req));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, MenuResultVO.class));
        if (replay.isPresent()) return replay.get();
        try {
            return idem.execute(key, scope, actor, hash, MenuResultVO.class, () -> write.execute(tx -> {
                var row = head(entity, store, number, true);
                editable(row, req.version());
                timezone(entity, store, req.timezone());
                var before = row.view();
                var after = save(row.edited().withName(req.name()).withMenuType(req.menuType())
                        .withTimezone(req.timezone()).withPriority(req.priority())
                        .withExclusiveGroup(req.exclusiveGroup()), actor).view();
                record(entity, store, actor, key, "UPDATE_MENU", before, after);
                return new MenuResultVO(after);
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public MenuScheduleResultVO replaceSchedule(String entity, String store, String number, String actor,
            ReplaceMenuScheduleReq req, String key) {
        context(entity, store, actor, key); MenuDefinitionPolicy.key(number);
        var definition = MenuScheduleDefinitions.normalize(req);
        String scope = FoodCommandFingerprint.scope("REPLACE_MENU_SCHEDULE", entity, store);
        String hash = FoodCommandFingerprint.hash("menu-schedule:v1", number, req.version().toString(),
                json.writeValueAsString(definition));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, MenuScheduleResultVO.class));
        if (replay.isPresent()) return replay.get();
        try {
            return idem.execute(key, scope, actor, hash, MenuScheduleResultVO.class, () -> write.execute(tx -> {
                var row = head(entity, store, number, true);
                editable(row, req.version());
                var before = row.view();
                timezone(entity, store, row.timezone());
                var beforeRules = schedule(row);
                port.replaceRules(entity, number, rules(definition));
                var after = save(row.edited().withValidFrom(date(definition.validFrom()))
                        .withValidTo(date(definition.validTo())), actor).view();
                record(entity, store, actor, key, "REPLACE_MENU_SCHEDULE", before, after, beforeRules, definition);
                return new MenuScheduleResultVO(after, definition);
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public MenuCompositionResultVO replaceComposition(String entity, String store, String number, String actor,
            ReplaceMenuCompositionReq req, String key) {
        context(entity, store, actor, key); MenuDefinitionPolicy.key(number);
        var canonical = MenuCompositionDefinitions.normalizeStructure(req);
        String scope = FoodCommandFingerprint.scope("REPLACE_MENU_COMPOSITION", entity, store);
        String hash = FoodCommandFingerprint.hash("menu-composition:v1", number, req.version().toString(),
                json.writeValueAsString(canonical));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, MenuCompositionResultVO.class));
        if (replay.isPresent()) return replay.get();
        var currency = currencies.open(entity, store);
        var definition = MenuCompositionDefinitions.normalizeForCurrency(canonical, currency.currency());
        var previous = read.execute(tx -> {
            var row = head(entity, store, number, false);
            return currency.managed() ? composition.readStructure(row)
                    : composition.read(row, currency.currency());
        });
        var facts = composition.facts(entity, store, definition, currency);
        currency.refresh();
        try {
            return idem.execute(key, scope, actor, hash, MenuCompositionResultVO.class, () -> write.execute(tx -> {
                currency.guardTransaction();
                var row = head(entity, store, number, true);
                editable(row, req.version()); timezone(entity, store, row.timezone());
                var before = row.view();
                var locked = currency.managed() ? composition.readStructure(row)
                        : composition.read(row, currency.currency());
                if (!previous.equals(locked)) throw BizException.of(ErrorCode.CONFLICT);
                rejectDisabledRecipes(entity, store, definition);
                var result = composition.replace(entity, store, number, definition, locked, facts);
                var after = save(row.edited().withPriceCurrencies(
                        MenuCompositionSource.priceCurrencies(result)), actor).view();
                recordComposition(entity, store, actor, key, before, after, locked, result);
                return new MenuCompositionResultVO(after, result);
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 只用来核对编排里的配方是否停用；没有配方表的部署不注入。 */
    @Autowired(required = false)
    public void setRecipes(RecipeMapper recipes) {
        this.recipes = recipes;
    }

    /** 只在重新启用时查已有的发布序号。 */
    @Autowired(required = false)
    public void setRevisions(ConfigRevisionMapper revisions) {
        this.revisions = revisions;
    }

    /** 停用的配方不能再被新的编排引用。 */
    private void rejectDisabledRecipes(String entity, String store, MenuCompositionVO definition) {
        var numbers = definition.categories().stream().flatMap(c -> c.items().stream())
                .flatMap(i -> i.skuRecipes().stream()).map(r -> r.recipeNo()).distinct().toList();
        if (numbers.isEmpty() || recipes == null) return;
        if (recipes.exists(Wrappers.<FnbRecipe>lambdaQuery().eq(FnbRecipe::getEntityNo, entity)
                .eq(FnbRecipe::getStoreNo, store).in(FnbRecipe::getRecipeNo, numbers)
                .eq(FnbRecipe::getStatus, ConfigStatusPolicy.DISABLED))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    @Override
    public MenuContextsResultVO replaceContexts(String entity, String store, String number, String actor,
            ReplaceMenuContextsReq req, String key) {
        context(entity, store, actor, key); MenuDefinitionPolicy.key(number);
        var definition = MenuContextDefinitions.normalize(req);
        String scope = FoodCommandFingerprint.scope("REPLACE_MENU_CONTEXTS", entity, store);
        String hash = FoodCommandFingerprint.hash("menu-context:v1", number, req.version().toString(),
                json.writeValueAsString(definition));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, MenuContextsResultVO.class));
        if (replay.isPresent()) return replay.get();
        var previous = read.execute(tx -> head(entity, store, number, false).contextInputs());
        // Bindings remain explicitly unverified drafts until their real authority is connected.
        for (var input : definition) if (input.channelBindingNo() != null) {
            if (!channelsOpen) throw BizException.of(ErrorCode.FOOD_FEATURE_NOT_OPEN);
            var binding = channels.selectOne(Wrappers.<FnbMenuChannelBinding>lambdaQuery()
                    .eq(FnbMenuChannelBinding::getEntityNo, entity).eq(FnbMenuChannelBinding::getStoreNo, store)
                    .eq(FnbMenuChannelBinding::getMenuNo, number)
                    .eq(FnbMenuChannelBinding::getBindingNo, input.channelBindingNo()));
            if (binding == null) throw BizException.of(ErrorCode.BAD_REQUEST);
            var authority = channelAuthority.get();
            if (authority == null || !authority.authorized(entity, store, binding.getProvider(),
                    binding.getChannelAccountRef(), binding.getExternalStoreRef())
                    || !authority.pricePolicyAuthorized(entity, store, binding.getBindingNo(),
                            input.pricePolicyRef())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        }
        try {
            return idem.execute(key, scope, actor, hash, MenuContextsResultVO.class, () -> write.execute(tx -> {
                var row = head(entity, store, number, true);
                editable(row, req.version());
                var before = row.contextInputs();
                if (!previous.equals(before)) throw BizException.of(ErrorCode.CONFLICT);
                var beforeHead = row.view();
                for (var input : definition) if (input.channelBindingNo() != null) {
                    var binding = channels.selectOne(Wrappers.<FnbMenuChannelBinding>lambdaQuery()
                            .eq(FnbMenuChannelBinding::getEntityNo, entity)
                            .eq(FnbMenuChannelBinding::getStoreNo, store)
                            .eq(FnbMenuChannelBinding::getMenuNo, number)
                            .eq(FnbMenuChannelBinding::getBindingNo, input.channelBindingNo()).last("FOR UPDATE"));
                    if (binding == null || !"ACTIVE".equals(binding.getStatus())) {
                        throw BizException.of(ErrorCode.CONFLICT);
                    }
                }
                var after = save(row.edited().withContexts(definition.stream().map(input -> new MenuDrafts.Context(
                        BizKey.next("FMCT"), input.orderSource(), input.fulfillment(), input.channelBindingNo(),
                        input.channelBindingNo() == null ? "LOCAL" : input.channelBindingNo(),
                        input.pricePolicyRef())).toList()), actor).view();
                recordContext(entity, store, actor, key, beforeHead, after, before, definition);
                return new MenuContextsResultVO(after, definition);
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    public MenuResultVO disableMenu(String entity, String store, String number, String actor,
            DisableMenuReq req, String key) {
        context(entity, store, actor, key); MenuDefinitionPolicy.key(number);
        if (req == null || req.version() == null || req.version() < 0 || req.version() == Long.MAX_VALUE
                || req.reason() == null || req.reason().isBlank() || req.reason().length() > 255
                || req.reason().codePoints().anyMatch(Character::isISOControl)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String scope = FoodCommandFingerprint.scope("DISABLE_MENU", entity, store);
        String hash = FoodCommandFingerprint.hash("disable-menu:v1", number, json.writeValueAsString(req));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, MenuResultVO.class));
        if (replay.isPresent()) return replay.get();
        try {
            return idem.execute(key, scope, actor, hash, MenuResultVO.class, () -> write.execute(tx -> {
                var row = head(entity, store, number, true);
                editable(row, req.version());
                var before = row.view();
                var after = save(row.edited().withStatus(StoreMenuPort.DISABLED), actor).view();
                record(entity, store, actor, key, "DISABLE_MENU", before, after, null, null, req.reason());
                return new MenuResultVO(after);
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 重新启用：停用 → 草稿。发布过的旧版本记为不再生效，顾客要等下一次发布才看得到。 */
    @Override
    public MenuResultVO setStatusMenu(String entity, String store, String actor, SetConfigStatusReq req,
            String key) {
        context(entity, store, actor, key);
        ConfigStatusPolicy.require(req, StoreMenuPort.DRAFT);
        String scope = FoodCommandFingerprint.scope("ENABLE_MENU", entity, store);
        String hash = FoodCommandFingerprint.hash("enable-menu:v1", json.writeValueAsString(req));
        var replay = read.execute(tx -> idem.findCompleted(key, scope, actor, hash, MenuResultVO.class));
        if (replay.isPresent()) return replay.get();
        try {
            return idem.execute(key, scope, actor, hash, MenuResultVO.class, () -> write.execute(tx -> {
                var row = head(entity, store, req.configNo(), true);
                if (row.version() != req.version() || !row.disabled() || row.configVersion() == Long.MAX_VALUE) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                var before = row.view();
                // 停用期间发布不了，锁住草稿行后读到的就是最大序号
                Long floor = revisions.menuTimeline(entity, List.of(row.menuNo())).stream()
                        .map(FnbConfigRevision::getRevision).max(Long::compare).orElse(row.revisionFloor());
                var after = save(row.edited().withRevisionFloor(floor), actor).view();
                record(entity, store, actor, key, "ENABLE_MENU", before, after, null, null, req.reason());
                return new MenuResultVO(after);
            }));
        } catch (ConcurrencyFailureException | DuplicateKeyException failure) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private MenuDrafts.Menu save(MenuDrafts.Menu menu, String actor) {
        if (!menus.update(menu, actor)) throw BizException.of(ErrorCode.CONFLICT);
        return menu.withVersion(menu.version() + 1);
    }

    private void recordContext(String entity, String store, String actor, String key, MenuVO before,
            MenuVO after, List<MenuContextInput> previous, List<MenuContextInput> definition) {
        var audit = new FnbOperationReceipt(); audit.setEntityNo(entity); audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT")); audit.setObjectType("MENU"); audit.setObjectNo(after.menuNo());
        audit.setAction("REPLACE_MENU_CONTEXTS"); audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(
                FoodCommandFingerprint.scope("REPLACE_MENU_CONTEXTS", entity, store), key));
        audit.setRequestHash(FoodCommandFingerprint.hash(
                json.writeValueAsString(new MenuContextsResultVO(before, previous))));
        audit.setResultHash(FoodCommandFingerprint.hash(
                json.writeValueAsString(new MenuContextsResultVO(after, definition))));
        actions.record(audit);
        publisher.publish(new MenuChanged(entity, store, after.menuNo(), "REPLACE_MENU_CONTEXTS", after.version(),
                audit.getOperationNo(), after, null, null, definition),
                new PublishOptions("FOOD_MENU:" + after.menuNo(), 1));
    }

    private void recordComposition(String entity, String store, String actor, String key, MenuVO before,
            MenuVO after, MenuCompositionVO previous, MenuCompositionVO definition) {
        var audit = new FnbOperationReceipt(); audit.setEntityNo(entity); audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT")); audit.setObjectType("MENU"); audit.setObjectNo(after.menuNo());
        audit.setAction("REPLACE_MENU_COMPOSITION"); audit.setOperatorNo(actor);
        audit.setRequestNo(FoodCommandFingerprint.hash(
                FoodCommandFingerprint.scope("REPLACE_MENU_COMPOSITION", entity, store), key));
        audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(
                new MenuCompositionResultVO(before, previous))));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(
                new MenuCompositionResultVO(after, definition)))); actions.record(audit);
        publisher.publish(new MenuChanged(entity, store, after.menuNo(), "REPLACE_MENU_COMPOSITION", after.version(),
                audit.getOperationNo(), after, null, definition), new PublishOptions("FOOD_MENU:" + after.menuNo(), 1));
    }

    private static void editable(MenuDrafts.Menu row, long version) {
        if (row.version() != version || row.configVersion() < 0 || row.configVersion() == Long.MAX_VALUE
                || row.disabled()) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private MenuScheduleVO schedule(MenuDrafts.Menu row) {
        var rules = port.rules(row.entityNo(), row.menuNo());
        try {
            return MenuScheduleDefinitions.normalize(new MenuScheduleVO(text(row.validFrom()), text(row.validTo()),
                    rules.stream().filter(r -> r.localDate() == null).map(r -> new WeekScheduleInput(r.weekday(),
                            r.startTime().toString(), r.endTime().toString(), r.endDayOffset())).toList(),
                    rules.stream().filter(r -> r.localDate() != null).map(r -> new ExceptionInput(
                            r.localDate().toString(), r.mode(), text(r.startTime()), text(r.endTime()),
                            r.endDayOffset())).toList()));
        } catch (RuntimeException invalid) { throw new IllegalStateException("Invalid stored menu schedule", invalid); }
    }

    private static List<StoreMenuPort.Rule> rules(MenuScheduleVO definition) {
        return Stream.concat(
                definition.weekSchedules().stream().map(r -> new StoreMenuPort.Rule(BizKey.next("FSCH"), r.weekday(),
                        null, null, time(r.startTime()), time(r.endTime()), r.endDayOffset())),
                definition.exceptions().stream().map(r -> new StoreMenuPort.Rule(BizKey.next("FMEX"), null,
                        LocalDate.parse(r.localDate()), r.mode(), time(r.startTime()), time(r.endTime()),
                        r.endDayOffset()))).toList();
    }

    private static String text(Object value) { return value == null ? null : value.toString(); }
    private static LocalDate date(String value) { return value == null ? null : LocalDate.parse(value); }
    private static LocalTime time(String value) { return value == null ? null : LocalTime.parse(value); }

    @Override
    public MenuConfigResultVO capture(String entity, String store, String number, boolean lock) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Menu publication capture requires an owning local transaction");
        }
        var row = head(entity, store, number, lock);
        if (lock) editable(row, row.version());
        return new MenuConfigResultVO(row.view(), schedule(row), composition.readStructure(row),
                row.contextInputs());
    }

    @Override
    public long currentVersion(String entity, String store, String number, boolean lock) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Menu publication version requires an owning local transaction");
        }
        var row = head(entity, store, number, lock);
        if (row.disabled()) throw BizException.of(ErrorCode.CONFLICT);
        if (lock) editable(row, row.version());
        return row.version();
    }

    @Override
    public void advance(String entity, String store, String number, long version, FnbConfigRevision revision) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Menu publication advance requires an owning local transaction");
        }
        var row = head(entity, store, number, true); editable(row, version);
        boolean effective = "EFFECTIVE".equals(revision.getStatus());
        var snapshot = json.readValue(revision.getDefinitionSnapshot(), MenuPublicationSnapshot.class);
        boolean matchesWorkingVersion = snapshot.sourceVersion() == version;
        save(row.withStatus(effective && matchesWorkingVersion ? StoreMenuPort.PUBLISHED : StoreMenuPort.DRAFT),
                revision.getCreatedBy());
        // 排期发布到点才生效，这里不提前换已发布行；生效版本一律以发布修订为准
        if (effective) {
            menus.release(frozen(row, snapshot.menu().definition()), new StoreMenuPort.Release(
                    revision.getRevisionNo(), revision.getRevision(),
                    revision.getEffectiveAt(), revision.getDefinitionSnapshot(), revision.getContentHash()));
        }
    }

    /** 重新发布旧版时，草稿已经改过；已发布行的可查询列要与它自己的内容一致。 */
    private static MenuDrafts.Menu frozen(MenuDrafts.Menu row, MenuConfigResultVO definition) {
        var config = definition.config();
        return row.withName(config.name()).withMenuType(config.menuType()).withTimezone(config.timezone())
                .withPriority(config.priority()).withExclusiveGroup(config.exclusiveGroup())
                .withValidFrom(date(definition.schedule().validFrom()))
                .withValidTo(date(definition.schedule().validTo()))
                .withContexts(definition.contexts().stream().map(c -> new MenuDrafts.Context(null, c.orderSource(),
                        c.fulfillment(), c.channelBindingNo(), null, c.pricePolicyRef())).toList());
    }

    @Override
    public MenuConfigResultVO getMenu(String entity, String store, String number) {
        queryContext(entity, store); MenuDefinitionPolicy.key(number);
        var currency = currencies.open(entity, store);
        return read.execute(tx -> {
            currency.requireFresh();
            var row = head(entity, store, number, false);
            return new MenuConfigResultVO(row.view(), schedule(row), composition.read(row, currency.currency()),
                    row.contextInputs());
        });
    }

    @Override
    public PageData<MenuVO> listMenus(String entity, String store, ListMenusQuery query) {
        queryContext(entity, store); MenuDefinitionPolicy.query(query);
        int page = query == null || query.page() == null ? 1 : query.page();
        int size = query == null || query.size() == null ? 20 : query.size();
        return read.execute(tx -> {
            var result = menus.page(entity, store, query == null ? null : query.status(),
                    query == null ? null : query.keyword(), page, size);
            return PageData.of(result.rows().stream().map(MenuDrafts.Menu::view).toList(), result.total(),
                    page, size);
        });
    }

    private MenuDrafts.Menu head(String entity, String store, String number, boolean lock) {
        var row = menus.find(entity, store, number, lock);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        return row;
    }

    private void timezone(String entity, String store, String timezone) {
        // 菜单（主库事务）只读门店策略核对时区，不锁行业库的策略行（TDD-餐饮域迁移新库 §8-Q3 方案 A）。
        var policy = policies.current(entity, store);
        if (policy == null || !timezone.equals(policy.getTimezone())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private void record(String entity, String store, String actor, String key, String action, MenuVO before,
            MenuVO after) {
        record(entity, store, actor, key, action, before, after, null, null);
    }

    private void record(String entity, String store, String actor, String key, String action, MenuVO before,
            MenuVO after, MenuScheduleVO beforeRules, MenuScheduleVO afterRules) {
        record(entity, store, actor, key, action, before, after, beforeRules, afterRules, null);
    }

    private void record(String entity, String store, String actor, String key, String action, MenuVO before,
            MenuVO after, MenuScheduleVO beforeRules, MenuScheduleVO afterRules, String reason) {
        var audit = new FnbOperationReceipt(); audit.setEntityNo(entity); audit.setStoreNo(store);
        audit.setOperationNo(BizKey.next("FACT")); audit.setObjectType("MENU"); audit.setObjectNo(after.menuNo());
        audit.setAction(action); audit.setOperatorNo(actor); audit.setReason(reason);
        audit.setRequestNo(FoodCommandFingerprint.hash(FoodCommandFingerprint.scope(action, entity, store), key));
        if (before != null) audit.setRequestHash(FoodCommandFingerprint.hash(json.writeValueAsString(
                beforeRules == null ? before : new MenuScheduleResultVO(before, beforeRules))));
        audit.setResultHash(FoodCommandFingerprint.hash(json.writeValueAsString(
                afterRules == null ? after : new MenuScheduleResultVO(after, afterRules)))); actions.record(audit);
        publisher.publish(new MenuChanged(entity, store, after.menuNo(), action, after.version(), audit.getOperationNo(),
                after, afterRules), new PublishOptions("FOOD_MENU:" + after.menuNo(), 1));
    }

    private static void context(String entity, String store, String actor, String key) {
        queryContext(entity, store); MenuDefinitionPolicy.key(actor);
        if (key == null || key.isBlank() || key.length() > 128) throw BizException.of(ErrorCode.BAD_REQUEST);
    }
    private static void queryContext(String entity, String store) {
        MenuDefinitionPolicy.key(entity); MenuDefinitionPolicy.key(store);
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Menu operations cannot join an existing transaction");
        }
    }
}
