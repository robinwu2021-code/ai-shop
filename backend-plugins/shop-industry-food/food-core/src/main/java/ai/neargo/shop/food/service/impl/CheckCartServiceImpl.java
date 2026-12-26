package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishOptions;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.CartVersionReq;
import ai.neargo.shop.food.dto.CartVersionVO;
import ai.neargo.shop.food.dto.CatalogQuery;
import ai.neargo.shop.food.dto.CreateCartReq;
import ai.neargo.shop.food.dto.CreateCustomerCartReq;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.dto.ReplaceCartLineReq;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbCheckCartItem;
import ai.neargo.shop.food.entity.FnbCourse;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbSeat;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CourseMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SeatMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.CartLinePolicy;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import ai.neargo.shop.food.policy.TableResourceLocks;
import ai.neargo.shop.food.service.CatalogService;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.lifecycle.ServiceSlotLifecycle;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.support.GuestSessionRenewal;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.food.spi.FoodCartChanged;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Shared restaurant drafts. Owner locks arbitrate creation; no retail order, amount or inventory is
 * mutated.
 */
public class CheckCartServiceImpl implements CheckCartService, ai.neargo.shop.food.port.OfflineCartReplayPort {
    private DiningIdentityService diningIdentity;
    private ServiceSlotLifecycle serviceSlots;

    @Autowired(required = false)
    public void setSessionService(ObjectProvider<DiningSessionService> sessionService) {
        this.sessionService = sessionService::getIfAvailable;
    }

    /** 无桌的车要先有一条买家会话；会话表归入桌，这里只经它的服务去建。 */
    private Supplier<DiningSessionService> sessionService = () -> null;

    @Autowired(required = false)
    public void setDiningIdentity(DiningIdentityService identity) {
        this.diningIdentity = identity;
    }

    @Autowired(required = false)
    public void setServiceSlots(ServiceSlotLifecycle slots) {
        this.serviceSlots = slots;
    }

    private GuestSessionRenewal renewal;

    /** 下单服务依赖购物车，这里只能用到时再取 */
    private Supplier<DiningOrderService> orders = () -> null;

    @Autowired(required = false)
    public void setOrders(ObjectProvider<DiningOrderService> orders) {
        this.orders = orders::getIfAvailable;
    }

    @Autowired(required = false)
    public void setSessionRenewal(GuestSessionRenewal renewal) {
        this.renewal = renewal;
    }

    /** 会话核对通过、业务做完之后调。 */
    public void renew(FnbGuestSession guest) {
        if (renewal != null) renewal.renew(guest);
    }

    /** 店员代客先付的车不挂预点单也没有会话，只有先付店能建；没装就照旧拒绝。 */
    private Supplier<StoreOperationService> policies = () -> null;

    @Autowired(required = false)
    public void setPolicies(ObjectProvider<StoreOperationService> policies) {
        this.policies = policies::getIfAvailable;
    }

    private CheckBusinessGuardService businessGuard;

    @Autowired(required = false)
    public void setBusinessGuard(CheckBusinessGuardService guard) {
        this.businessGuard = guard;
    }

    private final CheckCartMapper carts;
    private final CheckCartItemMapper items;
    private final CheckMapper checks;
    private final GuestSessionMapper sessions;
    private final SeatMapper seats;
    private CourseMapper courses;
    private final TableOccupancyMapper occupancies;
    private final TableResourceLocks resources;
    private final TableMapper tables;
    private final OperationReceiptMapper actions;
    private final RequestIdempotencyPort idem;
    private final CatalogService catalog;
    private final StoreCardQueryPort stores;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate write;
    private final TransactionTemplate read;

    public CheckCartServiceImpl(
            CheckCartMapper carts,
            CheckCartItemMapper items,
            CheckMapper checks,
            GuestSessionMapper sessions,
            SeatMapper seats,
            TableOccupancyMapper occupancies,
            TableAreaMapper areas,
            TableMapper tables,
            OperationReceiptMapper actions,
            RequestIdempotencyPort idem,
            CatalogService catalog,
            StoreCardQueryPort stores,
            ObjectMapper json,
            PlatformTransactionManager manager,
            Clock clock) {
        this.carts = carts;
        this.items = items;
        this.checks = checks;
        this.sessions = sessions;
        this.seats = seats;
        this.occupancies = occupancies;
        resources = new TableResourceLocks(areas, tables);
        this.tables = tables;
        this.actions = actions;
        this.idem = ReleasingIdempotency.wrap(idem);
        this.catalog = catalog;
        this.stores = stores;
        this.json = json;
        this.clock = clock;
        write = new TransactionTemplate(manager);
        write.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    /** 分道上菜要核对道次；没装时带道次的菜一律拒绝。 */
    @Autowired(required = false)
    public void setCourses(CourseMapper courses) {
        this.courses = courses;
    }

    private record Envelope(int schema, OrderLineInput line) {}

    @Override
    public CartResultVO createCart(
            String entity, String store, String actor, CreateCartReq req, String key) {
        context(entity, store, actor, key);
        if (req == null
                || req.buyerNo() != null
                || !List.of("POS", "WAITER")
                        .contains(req.orderSource() == null ? "" : req.orderSource())) bad();
        boolean counterPrepay = req.checkNo() == null && req.sessionNo() == null;
        if (counterPrepay) counterPrepay(entity, store, req.fulfillment());
        else createInput(req.checkNo(), req.sessionNo(), req.fulfillment());
        if (req.checkNo() != null) recheckSubmitted(entity, store, req.checkNo());
        return scoped(
                () ->
                        command(
                                "CREATE_CART",
                                entity,
                                store,
                                actor,
                                key,
                                req,
                                CartResultVO.class,
                                () -> {
                                    if (!counterPrepay) owner(entity, store, req.checkNo(), req.sessionNo(), true);
                                    return new CartResultVO(
                                            view(
                                                    scheduled(
                                                            create(
                                                                    entity,
                                                                    store,
                                                                    actor,
                                                                    req.checkNo(),
                                                                    req.sessionNo(),
                                                                    null,
                                                                    req.orderSource(),
                                                                    req.fulfillment(),
                                                                    null,
                                                                    key),
                                                            req.scheduledAt(),
                                                            actor,
                                                            key),
                                                    false));
                                }));
    }

    /** 桌上的车还锁在上一次送单里：先补查那一单，收了场这台机器就能接着点 */
    private void recheckSubmitted(String entity, String store, String check) {
        var service = orders.get();
        if (service != null && scoped(() -> carts.selectCount(Wrappers.<FnbCheckCart>lambdaQuery()
                .eq(FnbCheckCart::getEntityNo, entity).eq(FnbCheckCart::getStoreNo, store)
                .eq(FnbCheckCart::getCheckNo, check).eq(FnbCheckCart::getStatus, "SUBMITTING"))) != 0)
            service.recheckPlacement(entity, store, check);
    }

    @Override
    public CartResultVO getCart(String entity, String store, String number) {
        query(entity, store);
        CartInputPolicy.key(number);
        return scoped(
                () ->
                        read.execute(
                                tx ->
                                        new CartResultVO(
                                                view(head(entity, store, number, false), false))));
    }

    @Override
    public int closeCheckCarts(String entity, String store, String check, String actor) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(check);
        return scoped(
                () ->
                        carts.update(
                                null,
                                Wrappers.<FnbCheckCart>lambdaUpdate()
                                        .eq(FnbCheckCart::getEntityNo, entity)
                                        .eq(FnbCheckCart::getStoreNo, store)
                                        .eq(FnbCheckCart::getCheckNo, check)
                                        .eq(FnbCheckCart::getStatus, "OPEN")
                                        .setSql("version=version+1")
                                        .set(FnbCheckCart::getStatus, "CLOSED")
                                        .set(FnbCheckCart::getUpdatedBy, actor)
                                        .set(FnbCheckCart::getUpdatedAt, touched())));
    }

    @Override
    public void lockForPlacement(String entity, String store, String number, long version, String actor, String key) {
        context(entity, store, actor, key);
        CartInputPolicy.key(number);
        scoped(() -> command("LOCK_CART", entity, store, actor, key, List.of(number, version),
                OperationResultVO.class, () -> {
                    int taken = submitting(entity, store, number, version, actor, key);
                    var row = head(entity, store, number, false);
                    // 上一次其实锁成了、只是没等到结果：还是这个请求锁着、版本没动，就认作已锁
                    if (taken != 1 && !lockedBy(row, version, key)) conflict();
                    var logged = recorded(entity, store, number, "LOCK_CART", key);
                    return new OperationResultVO(new OperationVO(
                            logged == null ? record(row, actor, key, "LOCK_CART") : logged.getOperationNo(),
                            "SUCCEEDED", row.getVersion(), number));
                }));
        // 同键重试拿到的是上次的回执。那次锁车之后如果超时被退回了「开着」，这里再锁一次；
        // 车已经不是这个版本、或者已经关了，就是冲突。
        scoped(() -> {
            submitting(entity, store, number, version, actor, key);
            var row = head(entity, store, number, false);
            if (!lockedBy(row, version, key)) conflict();
            return null;
        });
    }

    /** 这个请求对这辆车做过这一步的记录：与车同一个事务写，同一请求只能记一条。 */
    private FnbOperationReceipt recorded(String entity, String store, String number, String action, String key) {
        return actions.selectOne(Wrappers.<FnbOperationReceipt>lambdaQuery()
                .eq(FnbOperationReceipt::getEntityNo, entity).eq(FnbOperationReceipt::getStoreNo, store)
                .eq(FnbOperationReceipt::getObjectType, "CHECK_CART").eq(FnbOperationReceipt::getObjectNo, number)
                .eq(FnbOperationReceipt::getAction, action)
                .eq(FnbOperationReceipt::getRequestNo, FoodCommandFingerprint.hash(key)));
    }

    private static boolean lockedBy(FnbCheckCart row, long version, String key) {
        return "SUBMITTING".equals(row.getStatus()) && row.getVersion() == version
                && key.equals(row.getSubmitRequestKey());
    }

    private int submitting(String entity, String store, String number, long version, String actor,
            String key) {
        return carts.update(null, Wrappers.<FnbCheckCart>lambdaUpdate()
                .eq(FnbCheckCart::getEntityNo, entity).eq(FnbCheckCart::getStoreNo, store)
                .eq(FnbCheckCart::getCartNo, number).eq(FnbCheckCart::getVersion, version)
                .eq(FnbCheckCart::getStatus, "OPEN")
                .set(FnbCheckCart::getStatus, "SUBMITTING").set(FnbCheckCart::getSubmitRequestKey, key)
                .set(FnbCheckCart::getUpdatedBy, actor).set(FnbCheckCart::getUpdatedAt, touched()));
    }

    @Override
    public int closePlaced(String entity, String store, String number, String actor) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        return scoped(() -> carts.update(null, Wrappers.<FnbCheckCart>lambdaUpdate()
                .eq(FnbCheckCart::getEntityNo, entity).eq(FnbCheckCart::getStoreNo, store)
                .eq(FnbCheckCart::getCartNo, number).in(FnbCheckCart::getStatus, "SUBMITTING", "OPEN")
                .setSql("version=version+1").set(FnbCheckCart::getStatus, "CLOSED")
                .set(FnbCheckCart::getSubmitRequestKey, null)
                .set(FnbCheckCart::getUpdatedBy, actor).set(FnbCheckCart::getUpdatedAt, touched())));
    }

    @Override
    public int unlockPlacement(String entity, String store, String number, String actor) {
        return reopen(entity, store, number, actor, 0);
    }

    @Override
    public int reopenPlacement(String entity, String store, String number, String actor) {
        return reopen(entity, store, number, actor, 1);
    }

    private int reopen(String entity, String store, String number, String actor, int versions) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        return scoped(() -> carts.update(null, Wrappers.<FnbCheckCart>lambdaUpdate()
                .eq(FnbCheckCart::getEntityNo, entity).eq(FnbCheckCart::getStoreNo, store)
                .eq(FnbCheckCart::getCartNo, number).eq(FnbCheckCart::getStatus, "SUBMITTING")
                .setSql("version=version+" + versions)
                .set(FnbCheckCart::getStatus, "OPEN").set(FnbCheckCart::getSubmitRequestKey, null)
                .set(FnbCheckCart::getUpdatedBy, actor).set(FnbCheckCart::getUpdatedAt, touched())));
    }

    @Override
    public int settleStaleSubmissions(Instant before, int limit) {
        return scoped(() -> {
            int settled = 0;
            var stale = carts.selectList(Wrappers.<FnbCheckCart>lambdaQuery()
                    .eq(FnbCheckCart::getStatus, "SUBMITTING")
                    .lt(FnbCheckCart::getUpdatedAt, RowTimes.local(before))
                    .orderByAsc(FnbCheckCart::getId).last("LIMIT " + Math.max(1, Math.min(limit, 500))));
            for (var cart : stale) {
                // 只读批次表：这辆车名下的批次走到哪了，决定车怎么收尾。
                if (carts.acceptedPlacementCount(cart.getEntityNo(), cart.getCartNo()) != 0) {
                    settled += closePlaced(cart.getEntityNo(), cart.getStoreNo(), cart.getCartNo(), "SYSTEM");
                } else if (carts.activePlacementCount(cart.getEntityNo(), cart.getCartNo()) == 0) {
                    settled += unlockPlacement(cart.getEntityNo(), cart.getStoreNo(), cart.getCartNo(), "SYSTEM");
                }
            }
            return settled;
        });
    }

    @Override
    public void requireDiningRoomCart(String entity, String store, String number) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        scoped(
                () ->
                        write.execute(
                                tx -> {
                                    var snapshot = head(entity, store, number, false);
                                    if (!"DINE_IN".equals(snapshot.getFulfillment())
                                            || snapshot.getCheckNo() == null) conflict();
                                    var owner = check(entity, store, snapshot.getCheckNo(), true);
                                    if (!"OPEN".equals(owner.getServiceState())
                                            || !"POSTPAY".equals(owner.getPayMode())) conflict();
                                    var current = head(entity, store, number, true);
                                    // 送厨进行中车是「提交中」（下单先锁了车才进到这里）
                                    if (!List.of("OPEN", "SUBMITTING").contains(current.getStatus())
                                            || !"DINE_IN".equals(current.getFulfillment())
                                            || !snapshot.getCheckNo().equals(current.getCheckNo())
                                            || !snapshot.getVersion().equals(current.getVersion()))
                                        conflict();
                                    return null;
                                }));
    }

    @Override
    public CartVersionVO replaceLine(
            String entity,
            String store,
            String number,
            String source,
            String actor,
            ReplaceCartLineReq req,
            String key) {
        context(entity, store, actor, key);
        lineInput(number, source, req);
        return scoped(() -> replace(entity, store, number, source, actor, req, key, null));
    }

    @Override
    public CartVersionVO archiveLine(
            String entity,
            String store,
            String number,
            String source,
            String actor,
            CartVersionReq req,
            String key) {
        context(entity, store, actor, key);
        CartInputPolicy.key(number);
        source(source);
        version(req);
        return scoped(() -> archive(entity, store, number, source, actor, req, key, null));
    }

    @Override
    public OperationResultVO archiveCart(
            String entity,
            String store,
            String number,
            String actor,
            CartVersionReq req,
            String key) {
        context(entity, store, actor, key);
        CartInputPolicy.key(number);
        version(req);
        return scoped(
                () ->
                        command(
                                "CLOSE_CART",
                                entity,
                                store,
                                actor,
                                key,
                                List.of(number, req),
                                OperationResultVO.class,
                                () -> {
                                    var row = locked(entity, store, number, null);
                                    // 端上手里是送单时的版本；车只因为那次作废才加了一，内容没变
                                    boolean refused = row.getVersion() == req.version() + 1
                                            && carts.voidedPlacementCount(entity, number, req.version()) != 0;
                                    editable(row, refused ? row.getVersion() : req.version());
                                    advance(row, actor, "CLOSED");
                                    if (row.getScheduledAt() != null) {
                                        if (serviceSlots == null) conflict();
                                        serviceSlots.releaseCart(entity, store, actor, number);
                                    }
                                    String operation = record(row, actor, key, "CLOSE_CART");
                                    return new OperationResultVO(
                                            new OperationVO(
                                                    operation,
                                                    "SUCCEEDED",
                                                    row.getVersion(),
                                                    number));
                                }));
    }

    @Override
    public CartResultVO customerCreateCart(
            String store, CartAccess access, CreateCustomerCartReq req, String key) {
        outer();
        CartInputPolicy.key(store);
        accessInput(access);
        CartInputPolicy.replayKey(key);
        if (req == null) bad();
        if (req.sessionNo() != null && !Objects.equals(req.sessionNo(), access.sessionNo()))
            missing();
        if (req.sessionNo() == null && access.sessionNo() != null) missing();
        if (access.sessionNo() == null) {
            if (access.buyerNo() == null
                    || access.accessToken() != null
                    || req.checkNo() != null
                    || !List.of("PICKUP", "DELIVERY")
                            .contains(req.fulfillment() == null ? "" : req.fulfillment())) bad();
            var card = stores.cards(List.of(store)).get(store);
            if (card == null || !store.equals(card.storeNo()) || !"ACTIVE".equals(card.status()))
                missing();
            String entity = card.entityNo();
            CartInputPolicy.key(entity);
            // 两步、中间不包事务：先由入桌建会话（按键防重），再在自己的事务里建车。
            // 建车失败时留下一条 30 分钟后过期的会话，不用回退；同键重试拿回同一条。
            String session = scoped(() -> sessionService.get().startBuyerSession(entity, store, access.buyerNo(), key));
            return scoped(
                    () ->
                            command(
                                    "H5_CREATE_CART",
                                    entity,
                                    store,
                                    access.buyerNo(),
                                    key,
                                    req,
                                    CartResultVO.class,
                                    () -> {
                                        return new CartResultVO(
                                                view(
                                                        scheduled(
                                                                create(
                                                                        entity,
                                                                        store,
                                                                        access.buyerNo(),
                                                                        null,
                                                                        session,
                                                                        access.buyerNo(),
                                                                        "H5",
                                                                        req.fulfillment(),
                                                                        null,
                                                                        key),
                                                                req.scheduledAt(),
                                                                access.buyerNo(),
                                                                key),
                                                        true));
                                    }));
        }
        createInput(req.checkNo(), req.sessionNo(), req.fulfillment());
        return scoped(
                () -> {
                    var snapshot = rawSession(access.sessionNo());
                    if (!store.equals(snapshot.getStoreNo())) missing();
                    authenticate(snapshot, access);
                    String entity = snapshot.getEntityNo();
                    String actor = customerActor(snapshot, access);
                    String check = req.checkNo();
                    if (!Objects.equals(check, snapshot.getCheckNo())) missing();
                    if (check != null && !hasScope(snapshot, "CHECK_CART")) missing();
                    if (hasScope(snapshot, "CART_DEVICE")) {
                        if (check != null
                                || !List.of("PICKUP", "DELIVERY").contains(req.fulfillment()))
                            bad();
                    } else if (!hasScope(snapshot, "CART_H5")
                            && !"DINE_IN".equals(req.fulfillment())) bad();
                    boolean tableCart = check == null && "DINE_IN".equals(req.fulfillment())
                            && req.scheduledAt() == null && usesTableCart(snapshot);
                    var idleBefore = tableCart ? touched().minusMinutes(diningMinutes(entity, store)) : null;
                    var created = command(
                            "C_CREATE_CART",
                            entity,
                            store,
                            actor,
                            key,
                            req,
                            CartResultVO.class,
                            // 同桌几个人同时第一次点菜，唯一键只放一辆进去；没抢到的重做一次，就能找到那一辆
                            tableCart,
                            () -> {
                                owner(entity, store, check, snapshot.getSessionNo(), true);
                                var guest = session(entity, store, snapshot.getSessionNo(), true);
                                authenticate(guest, access);
                                if (!Objects.equals(check, guest.getCheckNo())
                                        || check != null && !hasScope(guest, "CHECK_CART"))
                                    missing();
                                boolean onTable = tableCart && usesTableCart(guest);
                                var shared = onTable ? tableCart(guest, idleBefore, actor) : null;
                                if (shared != null) return new CartResultVO(view(shared, true));
                                return new CartResultVO(
                                        view(
                                                scheduled(
                                                        create(
                                                                entity,
                                                                store,
                                                                actor,
                                                                check,
                                                                guest.getSessionNo(),
                                                                guest.getBuyerNo(),
                                                                hasScope(guest, "CART_DEVICE")
                                                                        ? "KIOSK"
                                                                        : hasScope(guest, "CART_H5")
                                                                                ? "H5"
                                                                                : "QR",
                                                                req.fulfillment(),
                                                                onTable ? guest.getTableNo() : null,
                                                                key),
                                                        req.scheduledAt(),
                                                        actor,
                                                        key),
                                                true));
                            });
                    renew(snapshot);
                    return created;
                });
    }

    /**
     * 桌面同步认顾客会话（TDD-餐饮点餐事件与旁路 P3）：和看车、改车同一套核验，推送连接与桌面视图不另写一份。
     * 只读，不开事务；会话号必须给，因为桌面不像购物车那样能从车反查会话。
     */
    public FnbGuestSession authenticatedSession(CartAccess access) {
        accessInput(access);
        if (access.sessionNo() == null) bad();
        return scoped(
                () -> {
                    var guest = rawSession(access.sessionNo());
                    authenticate(guest, access);
                    return guest;
                });
    }

    /** 这个会话看得到的车：挂在同一张预点单上的共用车（要有共用车的授权），加上只挂在自己会话上的车。 */
    public boolean sharesCheckCart(FnbGuestSession guest) {
        return guest.getCheckNo() != null && hasScope(guest, "CHECK_CART");
    }

    @Override
    public CartResultVO customerGetCart(String number, CartAccess access) {
        CartInputPolicy.key(number);
        accessInput(access);
        outer();
        var guest = new AtomicReference<FnbGuestSession>();
        var result = scoped(
                () ->
                        write.execute(
                                tx -> {
                                    var row = rawCart(number);
                                    boolean originalBuyerRead =
                                            "CLOSED".equals(row.getStatus())
                                                    && "H5".equals(row.getOrderSource())
                                                    && access.sessionNo() == null
                                                    && access.accessToken() == null
                                                    && access.buyerNo() != null
                                                    && access.buyerNo().equals(row.getBuyerNo())
                                                    && carts.submittedBuyerBindingCount(
                                                                    row.getEntityNo(),
                                                                    row.getStoreNo(),
                                                                    row.getCartNo(),
                                                                    access.buyerNo())
                                                            > 0;
                                    if (!originalBuyerRead) guest.set(customer(row, access, false));
                                    return new CartResultVO(view(row, true));
                                }));
        // 续期写会话表，不放进上面读车的事务
        if (guest.get() != null) renew(guest.get());
        return result;
    }

    @Override
    public CartVersionVO customerReplaceLine(
            String number, String source, CartAccess access, ReplaceCartLineReq req, String key) {
        lineInput(number, source, req);
        accessInput(access);
        CartInputPolicy.replayKey(key);
        outer();
        return scoped(
                () -> {
                    var row = rawCart(number);
                    var guest = customer(row, access, false);
                    var changed = replace(
                            row.getEntityNo(),
                            row.getStoreNo(),
                            number,
                            source,
                            customerActor(guest, access),
                            req,
                            key,
                            access);
                    renew(guest);
                    return changed;
                });
    }

    @Override
    public CartVersionVO customerArchiveLine(
            String number, String source, CartAccess access, CartVersionReq req, String key) {
        CartInputPolicy.key(number);
        source(source);
        version(req);
        accessInput(access);
        CartInputPolicy.replayKey(key);
        outer();
        return scoped(
                () -> {
                    var row = rawCart(number);
                    var guest = customer(row, access, false);
                    var changed = archive(
                            row.getEntityNo(),
                            row.getStoreNo(),
                            number,
                            source,
                            customerActor(guest, access),
                            req,
                            key,
                            access);
                    renew(guest);
                    return changed;
                });
    }

    private CartVersionVO replace(
            String entity,
            String store,
            String number,
            String source,
            String actor,
            ReplaceCartLineReq req,
            String key,
            CartAccess access) {
        String operation = access == null ? "REPLACE_CART_LINE" : "C_REPLACE_CART_LINE";
        var payload = List.of(number, source, req);
        var replay = receipt(operation, entity, store, actor, key, payload, CartVersionVO.class);
        if (replay.isPresent()) return replay.get();
        validateLineFacts(entity,store,number,access,req);
        return replaceValidated(entity,store,number,source,actor,req,key,access);
    }

    private void validateLineFacts(String entity,String store,String number,CartAccess access,ReplaceCartLineReq req) {
        var snapshot = head(entity, store, number, false);
        CartLinePolicy.validate(
                req.line(),
                snapshot.getScheduledAt() != null
                        ? catalog.scheduledCart(entity, store, number)
                        : catalog.read(
                                entity,
                                store,
                                new CatalogQuery(
                                        snapshot.getOrderSource(),
                                        snapshot.getFulfillment(),
                                        null)),
                json);
        // QR catalog authority belongs to a table session; device carts use their
        // authenticated device session and the original KIOSK fulfillment catalog above.
        if (access != null && "QR".equals(snapshot.getOrderSource())) {
            var guestCatalog =
                    catalog.guest(
                            store, access.sessionNo(), access.accessToken(), access.buyerNo());
            CartLinePolicy.validate(
                    req.line(),
                    snapshot.getScheduledAt() != null
                            ? catalog.scheduledCart(entity, store, number)
                            : guestCatalog,
                    json);
        }
    }

    @Override
    public String offlineCart(String store, CartAccess access, String fulfillment, String key) {
        outer();
        CartInputPolicy.key(store);
        CartInputPolicy.replayKey(key);
        accessInput(access);
        if (access.sessionNo() == null || !List.of("PICKUP", "DELIVERY").contains(fulfillment)) bad();
        return scoped(() -> {
            var snapshot = rawSession(access.sessionNo());
            if (!store.equals(snapshot.getStoreNo())) missing();
            String entity = snapshot.getEntityNo();
            return write.execute(tx -> {
                // 锁住会话：同一张草稿同时回放两次，后到的找到先建的那一辆
                owner(entity, store, null, snapshot.getSessionNo(), true);
                var guest = session(entity, store, snapshot.getSessionNo(), true);
                authenticate(guest, access);
                if (guest.getCheckNo() != null || !hasScope(guest, "CART_DEVICE")) missing();
                String actor = customerActor(guest, access);
                // 会话开着的是预约车就冲突，不往里放现做的菜
                return scheduled(create(entity, store, actor, null, guest.getSessionNo(), guest.getBuyerNo(), "KIOSK",
                        fulfillment, null, key), null, actor, key).getCartNo();
            });
        });
    }

    @Override
    public long offlineLine(String number, OrderLineInput line, CartAccess access, String key) {
        outer();
        if (line == null) bad();
        String source = line.sourceLineRef();
        var req = new ReplaceCartLineReq(line, 0L);
        lineInput(number, source, req);
        accessInput(access);
        CartInputPolicy.replayKey(key);
        return scoped(() -> {
            var seen = rawCart(number);
            String entity = seen.getEntityNo(), store = seen.getStoreNo();
            String actor = customerActor(customer(seen, access, false), access);
            // 放过的先认出来：菜这时可能已售罄或换了餐牌，不该因此再判一次
            if (recorded(entity, store, number, "REPLACE_CART_LINE", key) != null) return seen.getVersion();
            validateLineFacts(entity, store, number, access, req);
            return write.execute(tx -> {
                var row = locked(entity, store, number, access);
                if (recorded(entity, store, number, "REPLACE_CART_LINE", key) == null) {
                    editable(row, row.getVersion());
                    putLine(row, source, actor, line, key, access);
                }
                return row.getVersion();
            });
        });
    }

    /** 道次只由店员排，而且要是这张预点单上还没关的（TDD-餐饮分道上菜）。 */
    private void course(FnbCheckCart row, String courseNo, CartAccess access) {
        if (access != null || courses == null || row.getCheckNo() == null) bad();
        var course = courses.selectOne(Wrappers.<FnbCourse>lambdaQuery()
                .eq(FnbCourse::getEntityNo, row.getEntityNo())
                .eq(FnbCourse::getCheckNo, row.getCheckNo())
                .eq(FnbCourse::getCourseNo, courseNo));
        if (course == null) missing();
        if ("CLOSED".equals(course.getStatus())) conflict();
    }

    private CartVersionVO replaceValidated(String entity,String store,String number,String source,String actor,
            ReplaceCartLineReq req,String key,CartAccess access) {
        String operation=access==null?"REPLACE_CART_LINE":"C_REPLACE_CART_LINE";
        var payload=List.of(number,source,req);
        return command(
                operation,
                entity,
                store,
                actor,
                key,
                payload,
                CartVersionVO.class,
                () -> {
                    var row = locked(entity, store, number, access);
                    editable(row, req.version());
                    putLine(row, source, actor, req.line(), key, access);
                    return new CartVersionVO(number, row.getVersion());
                });
    }

    /** 在锁住的车上放或改一行，连同操作记录。 */
    private void putLine(FnbCheckCart row, String source, String actor, OrderLineInput line, String key,
            CartAccess access) {
        String entity = row.getEntityNo(), number = row.getCartNo();
        if (line.courseNo() != null) course(row, line.courseNo(), access);
        if (line.seatNo() != null
                && (row.getCheckNo() == null
                        || seats.selectCount(
                                        Wrappers.<FnbSeat>lambdaQuery()
                                                .eq(FnbSeat::getEntityNo, entity)
                                                .eq(
                                                        FnbSeat::getCheckNo,
                                                        row.getCheckNo())
                                                .eq(FnbSeat::getSeatNo, line.seatNo()))
                                != 1)) missing();
        var previous = items.history(entity, number, source);
        if (previous != null
                && (!line.goodsNo().equals(previous.getGoodsNo())
                        || !line.skuNo().equals(previous.getSkuNo()))) conflict();
        if ((previous == null || Integer.valueOf(1).equals(previous.getDeleted()))
                && items.selectCount(
                                Wrappers.<FnbCheckCartItem>lambdaQuery()
                                        .eq(FnbCheckCartItem::getEntityNo, entity)
                                        .eq(FnbCheckCartItem::getCartNo, number))
                        >= 300) conflict();
        String selection = json.writeValueAsString(new Envelope(1, line));
        if (previous == null) {
            var item = new FnbCheckCartItem();
            item.setEntityNo(entity);
            item.setCartNo(number);
            item.setCartItemNo(BizKey.next("FCIT"));
            item.setSourceLineRef(source);
            item.setGoodsNo(line.goodsNo());
            item.setSkuNo(line.skuNo());
            item.setQty(line.qty());
            item.setSeatNo(line.seatNo());
            item.setCourseNo(line.courseNo());
            item.setSelection(selection);
            item.setAddedBy(actor);
            items.insert(item);
        } else if (items.retain(
                        entity,
                        number,
                        source,
                        line.qty(),
                        line.seatNo(),
                        line.courseNo(),
                        selection,
                        0,
                        actor,
                        UtcTime.now(clock))
                != 1) conflict();
        advance(row, actor, "OPEN");
        record(row, actor, key, "REPLACE_CART_LINE");
    }

    private CartVersionVO archive(
            String entity,
            String store,
            String number,
            String source,
            String actor,
            CartVersionReq req,
            String key,
            CartAccess access) {
        return command(
                access == null ? "ARCHIVE_CART_LINE" : "C_ARCHIVE_CART_LINE",
                entity,
                store,
                actor,
                key,
                List.of(number, source, req),
                CartVersionVO.class,
                () -> {
                    var row = locked(entity, store, number, access);
                    editable(row, req.version());
                    var line = items.history(entity, number, source);
                    if (line == null || !Integer.valueOf(0).equals(line.getDeleted())) missing();
                    if (items.retain(
                                    entity,
                                    number,
                                    source,
                                    line.getQty(),
                                    line.getSeatNo(),
                                    line.getCourseNo(),
                                    line.getSelection(),
                                    1,
                                    actor,
                                    UtcTime.now(clock))
                            != 1) conflict();
                    advance(row, actor, "OPEN");
                    record(row, actor, key, "ARCHIVE_CART_LINE");
                    return new CartVersionVO(number, row.getVersion());
                });
    }

    private FnbCheckCart create(
            String entity,
            String store,
            String actor,
            String check,
            String session,
            String buyer,
            String source,
            String fulfillment,
            String tableNo,
            String key) {
        var filter =
                Wrappers.<FnbCheckCart>lambdaQuery()
                        .eq(FnbCheckCart::getEntityNo, entity)
                        .eq(FnbCheckCart::getStoreNo, store)
                        // ARCHIVED 是移单、移菜留下的作废车（要在新车上重新报价），和 CLOSED 一样不再占位
                        .notIn(FnbCheckCart::getStatus, "CLOSED", "ARCHIVED");
        if (check != null) filter.eq(FnbCheckCart::getCheckNo, check);
        else filter.isNull(FnbCheckCart::getCheckNo).eq(FnbCheckCart::getSessionNo, session);
        var found = carts.selectList(filter.last("FOR UPDATE"));
        if (found.size() > 1) conflict();
        if (!found.isEmpty()) {
            var existing = found.getFirst();
            if (!"OPEN".equals(existing.getStatus())
                    || !fulfillment.equals(existing.getFulfillment())) conflict();
            return existing;
        }
        var row = new FnbCheckCart();
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setCartNo(BizKey.next("FCRT"));
        row.setCheckNo(check);
        row.setSessionNo(session);
        row.setBuyerNo(buyer);
        row.setStatus("OPEN");
        row.setOrderSource(source);
        row.setFulfillment(fulfillment);
        row.setTableNo(tableNo);
        row.setVersion(0L);
        row.setCreatedAt(touched());
        row.setUpdatedAt(touched());
        carts.insert(row);
        record(row, actor, key, "CREATE_CART");
        return row;
    }

    private FnbCheckCart scheduled(FnbCheckCart cart, Instant at, String actor, String key) {
        if (at == null) {
            if (cart.getScheduledAt() != null) conflict();
            return cart;
        }
        if (serviceSlots == null || !List.of("PICKUP", "DELIVERY").contains(cart.getFulfillment()))
            conflict();
        var local = LocalDateTime.ofInstant(at, ZoneOffset.UTC);
        if (cart.getScheduledAt() != null) {
            if (!local.equals(cart.getScheduledAt())) conflict();
            return cart;
        }
        serviceSlots.reserveScheduledCart(
                cart.getEntityNo(),
                cart.getStoreNo(),
                actor,
                cart.getCartNo(),
                at,
                "CART_SLOT_" + cart.getCartNo());
        cart.setScheduledAt(local);
        if (carts.updateById(cart) != 1) conflict();
        return cart;
    }

    private FnbCheckCart locked(String entity, String store, String number, CartAccess access) {
        // 只锁自己的车行。预点单、会话是别的模块的表：锁住车之后读它们的状态，不加锁。
        // 读完后预点单刚好被关或冻结的那一下，这次改车会写成功；下单时带锁再查一次，放台、关单也会把车关掉。
        var row = head(entity, store, number, true);
        // 店员代客先付的车两样都没有，也没有买家，没有别的归属要核；顾客自己的外带车有买家，店员照旧改不了。
        boolean counterPrepay = row.getCheckNo() == null && row.getSessionNo() == null && row.getBuyerNo() == null;
        // 顾客改不挂预点单的车：下面 customer 校验的是来访会话本身；先付桌车建车的会话过期了，同桌的人照样能改。
        if (!counterPrepay && (access == null || row.getCheckNo() != null))
            owner(entity, store, row.getCheckNo(), row.getCheckNo() == null ? row.getSessionNo() : null, false);
        if (row.getCheckNo() != null && businessGuard != null) {
            businessGuard.assertMutableNow(entity, store, row.getCheckNo());
        }
        if (access != null) customer(row, access, false);
        return row;
    }

    private void owner(String entity, String store, String check, String session, boolean lock) {
        if (check != null) check(entity, store, check, lock);
        if (session != null) {
            var guest = session(entity, store, session, lock);
            live(guest);
            if (check != null
                    && (!check.equals(guest.getCheckNo()) || !hasScope(guest, "CHECK_CART")))
                missing();
        }
        if (check == null && session == null) bad();
    }

    private FnbCheck check(String entity, String store, String check, boolean lock) {
        var filter =
                Wrappers.<FnbCheck>lambdaQuery()
                        .eq(FnbCheck::getEntityNo, entity)
                        .eq(FnbCheck::getStoreNo, store)
                        .eq(FnbCheck::getCheckNo, check);
        if (lock) filter.last("FOR UPDATE");
        var row = checks.selectOne(filter);
        if (row == null) missing();
        if (!"OPEN".equals(row.getStatus())) conflict();
        if (lock && businessGuard != null) businessGuard.assertMutable(entity, store, check);
        return row;
    }

    private FnbCheckCart head(String entity, String store, String number, boolean lock) {
        var filter =
                Wrappers.<FnbCheckCart>lambdaQuery()
                        .eq(FnbCheckCart::getEntityNo, entity)
                        .eq(FnbCheckCart::getStoreNo, store)
                        .eq(FnbCheckCart::getCartNo, number);
        if (lock) filter.last("FOR UPDATE");
        var row = carts.selectOne(filter);
        if (row == null) missing();
        return row;
    }

    private FnbCheckCart rawCart(String number) {
        var row =
                carts.selectOne(
                        Wrappers.<FnbCheckCart>lambdaQuery().eq(FnbCheckCart::getCartNo, number));
        if (row == null) missing();
        return row;
    }

    private FnbGuestSession rawSession(String number) {
        var row =
                sessions.selectOne(
                        Wrappers.<FnbGuestSession>lambdaQuery()
                                .eq(FnbGuestSession::getSessionNo, number));
        if (row == null) missing();
        return row;
    }

    private FnbGuestSession session(String entity, String store, String number, boolean lock) {
        var filter =
                Wrappers.<FnbGuestSession>lambdaQuery()
                        .eq(FnbGuestSession::getEntityNo, entity)
                        .eq(FnbGuestSession::getStoreNo, store)
                        .eq(FnbGuestSession::getSessionNo, number);
        if (lock) filter.last("FOR UPDATE");
        var row = sessions.selectOne(filter);
        if (row == null) missing();
        return row;
    }

    private FnbGuestSession customer(FnbCheckCart row, CartAccess access, boolean lock) {
        String number = access.sessionNo() == null ? row.getSessionNo() : access.sessionNo();
        if (number == null) missing();
        var guest = session(row.getEntityNo(), row.getStoreNo(), number, lock);
        authenticate(guest, access);
        if (row.getCheckNo() != null) {
            if (!row.getCheckNo().equals(guest.getCheckNo()) || !hasScope(guest, "CHECK_CART"))
                missing();
        } else if (!number.equals(row.getSessionNo()) && !sameTable(row, guest)) missing();
        return guest;
    }

    /** 先付店扫码入桌的会话：同桌的人共用一辆挂在桌上的车（TDD-餐饮先付堂食 §2.1）。 */
    boolean usesTableCart(FnbGuestSession guest) {
        return guest.getCheckNo() == null && guest.getTableNo() != null && hasScope(guest, "TABLE_CART");
    }

    /** 这张桌上没关的那辆车（唯一键保证至多一辆）；是上一桌留下的就关掉，返回空让调用方新建。 */
    private FnbCheckCart tableCart(FnbGuestSession guest, LocalDateTime idleBefore, String actor) {
        var row = carts.selectOne(tableCarts(guest.getEntityNo(), guest.getStoreNo(), guest.getTableNo())
                .last("LIMIT 1 FOR UPDATE"));
        if (row == null || !leftBehind(row, guest, idleBefore)) return row;
        // 上一桌的下单还没有结果，这时关车会让那笔单绑不上；几秒后再扫就好
        if (!closeLeftBehind(row, actor)) conflict();
        return null;
    }

    /** 闲置超过先付用餐时长，或桌上没有别的有效会话、而来的人是这辆车最后一次改动之后才到的。 */
    private boolean leftBehind(FnbCheckCart row, FnbGuestSession guest, LocalDateTime idleBefore) {
        var last = row.getUpdatedAt();
        if (last == null) return false;
        if (!last.isAfter(idleBefore)) return true;
        var arrived = guest.getCreatedAt();
        var seating = sessionService.get();
        if (arrived == null || seating == null || guest.getSessionNo().equals(row.getSessionNo())) return false;
        // 两个都是公共填充的口径，直接比
        if (!arrived.isAfter(last)) return false;
        return seating.tableCartSessions(guest.getEntityNo(), guest.getStoreNo(), guest.getTableNo()).stream()
                .allMatch(guest.getSessionNo()::equals);
    }

    private static LambdaQueryWrapper<FnbCheckCart> tableCarts(String entity, String store, String tableNo) {
        return Wrappers.<FnbCheckCart>lambdaQuery()
                .eq(FnbCheckCart::getEntityNo, entity)
                .eq(FnbCheckCart::getStoreNo, store)
                .eq(FnbCheckCart::getTableNo, tableNo)
                .isNull(FnbCheckCart::getCheckNo)
                .in(FnbCheckCart::getStatus, "OPEN", "SUBMITTING");
    }

    private boolean closeLeftBehind(FnbCheckCart row, String actor) {
        if ("SUBMITTING".equals(row.getStatus())
                && carts.unpaidPlacementCount(row.getEntityNo(), row.getCartNo()) == 0) return false;
        return carts.update(null, Wrappers.<FnbCheckCart>lambdaUpdate()
                .eq(FnbCheckCart::getEntityNo, row.getEntityNo())
                .eq(FnbCheckCart::getStoreNo, row.getStoreNo())
                .eq(FnbCheckCart::getCartNo, row.getCartNo())
                .eq(FnbCheckCart::getStatus, row.getStatus())
                .setSql("version=version+1")
                .set(FnbCheckCart::getStatus, "CLOSED")
                .set(FnbCheckCart::getUpdatedBy, actor)
                .set(FnbCheckCart::getUpdatedAt, touched())) == 1;
    }

    @Override
    public int closeTableCarts(String entity, String store, String tableNo, String operator) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(tableNo);
        return scoped(() -> (int) carts.selectList(tableCarts(entity, store, tableNo)).stream()
                .filter(row -> closeLeftBehind(row, operator)).count());
    }

    @Override
    public long tableCartLines(String entity, String store, String tableNo, boolean submitting) {
        return scoped(() -> carts.selectList(tableCarts(entity, store, tableNo)).stream()
                .filter(row -> !submitting || "SUBMITTING".equals(row.getStatus()))
                .mapToLong(row -> items.selectCount(Wrappers.<FnbCheckCartItem>lambdaQuery()
                        .eq(FnbCheckCartItem::getEntityNo, entity)
                        .eq(FnbCheckCartItem::getCartNo, row.getCartNo()))).sum());
    }

    @Override
    public void moveTableCart(String entity, String store, String from, String to, String operator) {
        scoped(() -> write.execute(status -> {
            var moving = carts.selectList(tableCarts(entity, store, from).last("FOR UPDATE"));
            if (moving.isEmpty()) return null;
            // 一张桌只能有一辆没下单的车；新桌那辆在换桌时查过是空的，扫码的人也已经撤了
            carts.selectList(tableCarts(entity, store, to)).forEach(row -> closeLeftBehind(row, operator));
            for (var row : moving) {
                row.setTableNo(to);
                row.setUpdatedBy(operator);
                if (carts.updateById(row) != 1) conflict();
            }
            return null;
        }));
    }

    /** 这家店的先付用餐时长；没有设定时用预设值。 */
    private int diningMinutes(String entity, String store) {
        var service = policies.get();
        if (service == null)
            return StoreTradingOptions.DEFAULT_PREPAY_DINING_MINUTES;
        try {
            return StoreTradingOptions.prepayDiningMinutes(
                    service.getPolicy(entity, store, new GetPolicyQuery(clock.instant())).capabilities());
        } catch (BizException missing) {
            if (missing.errorCode() != ErrorCode.NOT_FOUND) throw missing;
            return StoreTradingOptions.DEFAULT_PREPAY_DINING_MINUTES;
        }
    }

    /** 来访会话和这辆先付桌车在同一张桌。 */
    private boolean sameTable(FnbCheckCart row, FnbGuestSession guest) {
        return row.getCheckNo() == null && row.getTableNo() != null && usesTableCart(guest)
                && row.getTableNo().equals(guest.getTableNo());
    }

    @Override
    public String prepayTable(String entity, String store, String number) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(number);
        return scoped(() -> head(entity, store, number, false).getTableNo());
    }

    @Override
    public void keepSession(CartAccess access) {
        if (access.sessionNo() == null || access.accessToken() == null) return;
        try {
            renew(authenticatedSession(access));
        } catch (BizException gone) {
            // 会话没了不影响登录的本人看自己的单
        }
    }

    @Override
    public boolean activeTable(String entity, String store, String tableNo) {
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
        CartInputPolicy.key(tableNo);
        return scoped(() -> tables.selectCount(Wrappers.<FnbTable>lambdaQuery()
                .eq(FnbTable::getEntityNo, entity)
                .eq(FnbTable::getStoreNo, store)
                .eq(FnbTable::getTableNo, tableNo)
                .eq(FnbTable::getStatus, "ACTIVE")) > 0);
    }

    private void authenticate(FnbGuestSession guest, CartAccess access) {
        live(guest);
        if (hasScope(guest, "CART_DEVICE")) {
            if (diningIdentity == null) missing();
            diningIdentity.validateDeviceSession(guest.getSessionNo());
        }
        if (guest.getCheckNo() != null) {
            if (!hasScope(guest, "CHECK_CART")
                    || guest.getTableNo() == null
                    || occupancies.activeForCheck(guest.getEntityNo(), guest.getCheckNo()).stream()
                            .noneMatch(o -> guest.getTableNo().equals(o.getTableNo()))) missing();
            var current =
                    checks.selectOne(
                            Wrappers.<FnbCheck>lambdaQuery()
                                    .eq(FnbCheck::getEntityNo, guest.getEntityNo())
                                    .eq(FnbCheck::getStoreNo, guest.getStoreNo())
                                    .eq(FnbCheck::getCheckNo, guest.getCheckNo())
                                    // 结帐中客人还在桌上：会话照样有效（看车、付款）；改车另由写命令拒掉。
                                    .in(FnbCheck::getStatus, "OPEN", "SETTLING"));
            if (current == null) missing();
        }
        if (hasScope(guest, "CART_H5")) {
            if (guest.getBuyerNo() == null || !guest.getBuyerNo().equals(access.buyerNo()))
                missing();
        } else {
            if (access.accessToken() == null
                    || guest.getTokenHash() == null
                    || !MessageDigest.isEqual(guest.getTokenHash(),
                            Digests.sha256(access.accessToken().getBytes(StandardCharsets.UTF_8)))
                    || guest.getBuyerNo() != null && !guest.getBuyerNo().equals(access.buyerNo()))
                missing();
        }
    }

    private void live(FnbGuestSession guest) {
        if (guest.getRevokedAt() != null
                || guest.getExpiresAt() == null
                || !guest.getExpiresAt().isAfter(UtcTime.now(clock))) missing();
    }

    private boolean hasScope(FnbGuestSession guest, String value) {
        var scope = json.readTree(guest.getScope());
        if (!scope.isArray()) return false;
        for (var node : scope) if (node.isString() && value.equals(node.asText())) return true;
        return false;
    }

    private String customerActor(FnbGuestSession guest, CartAccess access) {
        return access.buyerNo() == null ? guest.getSessionNo() : access.buyerNo();
    }

    private CartVO view(FnbCheckCart row, boolean customer) {
        var lines =
                items
                        .selectList(
                                Wrappers.<FnbCheckCartItem>lambdaQuery()
                                        .eq(FnbCheckCartItem::getEntityNo, row.getEntityNo())
                                        .eq(FnbCheckCartItem::getCartNo, row.getCartNo())
                                        .orderByAsc(FnbCheckCartItem::getId))
                        .stream()
                        .map(
                                item -> {
                                    var envelope =
                                            json.readValue(item.getSelection(), Envelope.class);
                                    if (envelope.schema() != 1 || envelope.line() == null)
                                        throw new IllegalStateException("Invalid draft");
                                    return envelope.line();
                                })
                        .toList();
        return new CartVO(
                row.getCartNo(),
                row.getStoreNo(),
                row.getCheckNo(),
                row.getSessionNo(),
                customer ? null : row.getBuyerNo(),
                row.getStatus(),
                row.getOrderSource(),
                row.getFulfillment(),
                row.getScheduledAt() == null
                        ? null
                        : row.getScheduledAt().toInstant(ZoneOffset.UTC),
                row.getVersion(),
                lines);
    }

    private void editable(FnbCheckCart row, long version) {
        if (!"OPEN".equals(row.getStatus()) || !Objects.equals(row.getVersion(), version))
            conflict();
        // Caller already holds the original cart row lock; placement takes that same lock before
        // staging.
        if (carts.activePlacementCount(row.getEntityNo(), row.getCartNo()) != 0) conflict();
    }

    private void advance(FnbCheckCart row, String actor, String status) {
        if (row.getVersion() == null || row.getVersion() == Long.MAX_VALUE) conflict();
        int affected =
                carts.update(
                        null,
                        Wrappers.<FnbCheckCart>lambdaUpdate()
                                .eq(FnbCheckCart::getEntityNo, row.getEntityNo())
                                .eq(FnbCheckCart::getStoreNo, row.getStoreNo())
                                .eq(FnbCheckCart::getCartNo, row.getCartNo())
                                .eq(FnbCheckCart::getVersion, row.getVersion())
                                .eq(FnbCheckCart::getStatus, "OPEN")
                                .set(FnbCheckCart::getVersion, row.getVersion() + 1)
                                .set(FnbCheckCart::getStatus, status)
                                .set(FnbCheckCart::getUpdatedBy, actor)
                                .set(FnbCheckCart::getUpdatedAt, touched()));
        if (affected != 1) conflict();
        row.setVersion(row.getVersion() + 1);
        row.setStatus(status);
    }

    private OutboxPublisher events;

    /** 装上后，改行、删行、关车在同一个事务里发「购物车变了」（{@link FoodCartChanged}），给同步推送用；没装配时不发。 */
    @Autowired(required = false)
    public void setCartEvents(@Qualifier("foodOutboxPublisher") OutboxPublisher publisher) {
        events = publisher;
    }

    private static final Map<String, String> CART_EVENTS = Map.of(
            "REPLACE_CART_LINE", "LINE_CHANGED", "ARCHIVE_CART_LINE", "LINE_REMOVED", "CLOSE_CART", "CLEARED");

    private String record(FnbCheckCart row, String actor, String key, String operation) {
        String changed = CART_EVENTS.get(operation);
        if (events != null && changed != null)
            events.publish(new FoodCartChanged(row.getEntityNo(), row.getStoreNo(), row.getCheckNo(), row.getCartNo(),
                    changed, row.getVersion(), row.getTableNo()),
                    new PublishOptions("FOOD_CART:" + row.getCartNo(), 1));
        var log = new FnbOperationReceipt();
        log.setEntityNo(row.getEntityNo());
        log.setStoreNo(row.getStoreNo());
        log.setOperationNo(BizKey.next("FACT"));
        log.setObjectType("CHECK_CART");
        log.setObjectNo(row.getCartNo());
        log.setAction(operation);
        log.setOperatorNo(actor);
        log.setRequestNo(FoodCommandFingerprint.hash(key));
        log.setResultHash(
                FoodCommandFingerprint.hash(
                        row.getCartNo(), row.getVersion().toString(), row.getStatus()));
        actions.insert(log);
        return log.getOperationNo();
    }

    private <T> Optional<T> receipt(
            String operation,
            String entity,
            String store,
            String actor,
            String key,
            Object payload,
            Class<T> type) {
        return read.execute(
                tx ->
                        idem.findCompleted(
                                key,
                                FoodCommandFingerprint.scope(operation, entity, store),
                                actor,
                                FoodCommandFingerprint.hash(
                                        operation, json.writeValueAsString(payload)),
                                type));
    }

    private <T> T command(
            String operation,
            String entity,
            String store,
            String actor,
            String key,
            Object payload,
            Class<T> type,
            Supplier<T> action) {
        return command(operation, entity, store, actor, key, payload, type, false, action);
    }

    private <T> T command(
            String operation,
            String entity,
            String store,
            String actor,
            String key,
            Object payload,
            Class<T> type,
            boolean again,
            Supplier<T> action) {
        var replay = receipt(operation, entity, store, actor, key, payload, type);
        if (replay.isPresent()) return replay.get();
        try {
            return idem.execute(
                    key,
                    FoodCommandFingerprint.scope(operation, entity, store),
                    actor,
                    FoodCommandFingerprint.hash(operation, json.writeValueAsString(payload)),
                    type,
                    () -> write.execute(tx -> action.get()));
        } catch (ConcurrencyFailureException | DuplicateKeyException concurrent) {
            if (again)
                return command(operation, entity, store, actor, key, payload, type, false, action);
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static void lineInput(String number, String source, ReplaceCartLineReq req) {
        CartInputPolicy.key(number);
        source(source);
        if (source.length() > CartInputPolicy.MAX_LINE_REF) bad();
        if (req == null) bad();
        CartInputPolicy.version(req.version());
        CartInputPolicy.line(req.line());
        if (!source.equals(req.line().sourceLineRef())) bad();
    }

    private static void source(String source) {
        if (source == null
                || source.isBlank()
                || !source.equals(source.trim())
                || source.length() > 64
                || source.chars().anyMatch(Character::isISOControl)) bad();
    }

    /** 店员代客先付：堂食要是先付店、平台也给它开了先付堂食；外带哪种店都行。与 {@code staffPlace} 收的范围一致。 */
    private void counterPrepay(String entity, String store, String fulfillment) {
        var service = policies.get();
        if (service == null || !List.of("DINE_IN", "PICKUP").contains(fulfillment == null ? "" : fulfillment)) bad();
        if ("PICKUP".equals(fulfillment)) return;
        var policy = service.getPolicy(entity, store, new GetPolicyQuery(clock.instant()));
        if (!"PREPAY".equals(policy.payPolicy())
                || !policy.capabilities().contains(StoreTradingOptions.PREPAY_DINE_IN)) bad();
    }

    private static void createInput(String check, String session, String fulfillment) {
        if (check == null && session == null) bad();
        if (check != null) CartInputPolicy.key(check);
        if (session != null) CartInputPolicy.key(session);
        if (!List.of("DINE_IN", "PICKUP", "DELIVERY")
                        .contains(fulfillment == null ? "" : fulfillment)
                || check != null && !"DINE_IN".equals(fulfillment)) bad();
    }

    private static void version(CartVersionReq req) {
        if (req == null) bad();
        CartInputPolicy.version(req.version());
    }

    private static void accessInput(CartAccess access) {
        if (access == null) bad();
        if (access.sessionNo() != null) CartInputPolicy.key(access.sessionNo());
        if (access.buyerNo() != null) CartInputPolicy.key(access.buyerNo());
        if (access.accessToken() != null
                && (access.accessToken().isBlank() || access.accessToken().length() > 256)) bad();
    }

    private static void context(String entity, String store, String actor, String key) {
        query(entity, store);
        CartInputPolicy.key(actor);
        CartInputPolicy.replayKey(key);
    }

    private static void query(String entity, String store) {
        outer();
        CartInputPolicy.key(entity);
        CartInputPolicy.key(store);
    }

    private static void outer() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Cart commands require an owning transaction boundary");
    }

    private static <T> T scoped(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }

    /** 车的改动时间：加菜走 updateById，由公共填充写，其余几处跟它同一口径。 */
    private LocalDateTime touched() {
        return RowTimes.local(clock.instant());
    }


    private static void bad() {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static void missing() {
        throw BizException.of(ErrorCode.NOT_FOUND);
    }

    private static void conflict() {
        throw BizException.of(ErrorCode.CONFLICT);
    }
}
