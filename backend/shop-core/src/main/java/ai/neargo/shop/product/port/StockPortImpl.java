package ai.neargo.shop.product.port;

import ai.neargo.shop.product.policy.StockLockStates;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.store.entity.PrdSku;
import ai.neargo.shop.store.entity.PrdStockLock;
import ai.neargo.shop.store.entity.PrdStoreSku;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StockLockSqlMapper;
import ai.neargo.shop.product.mapper.StoreSkuSqlMapper;
import ai.neargo.shop.product.policy.StockLockRoots;
import ai.neargo.shop.product.service.OriginalStockRestoreService;
import ai.neargo.shop.spi.product.OriginalStockReturnPort;
import ai.neargo.shop.spi.product.StockDispositionContract.ReservationOwner;
import ai.neargo.shop.spi.product.StockDispositionContract;
import ai.neargo.shop.spi.product.StockDispositionPort;
import ai.neargo.shop.spi.product.StockPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 库存锁定实现（{@link StockPort}）。
 *
 * <p><b>靠 SQL 的条件更新做原子扣减</b>，不是「先查后改」：
 * <pre>{@code UPDATE prd_store_sku SET locked_qty = locked_qty + n WHERE sellable_qty - locked_qty >= n}</pre>
 * 更新影响行数为 0 就是库存不足。先查后改在并发下必然超卖 —— 两个请求都查到「还有 1 件」。
 *
 * <p>S2 用 DB 条件更新。等到秒杀这类真正的高并发场景（S5 活动）再前置 Redis 原子扣减，
 * 那时 DB 这层作为兜底保留，不是替换。
 */
@Component
public class StockPortImpl implements StockPort, ReservationOwner {
    private ObjectProvider<OriginalStockReturnPort> originalReturns;

    @Autowired
    public void setOriginalReturns(ObjectProvider<OriginalStockReturnPort> originalReturns) {
        this.originalReturns = originalReturns;
    }

    @Override
    public String stockAuthority() {
        return "PLATFORM";
    }

    private static final Logger LOG = LoggerFactory.getLogger(StockPortImpl.class);

    @Value("${shop.merchant.default-market:CN}")
    private String homeMarket = "CN";

    private final SkuSqlMapper skuMapper;
    private final StockLockSqlMapper lockMapper;
    private final StoreSkuSqlMapper storeStockMapper;
    /** 店级可售量的唯一一份判据（覆盖层规则）—— 与买家侧详情读的是同一处 */
    private final ai.neargo.shop.product.service.StoreStockReader storeStockReader;

    public StockPortImpl(SkuSqlMapper skuMapper, StockLockSqlMapper lockMapper,
                         StoreSkuSqlMapper storeStockMapper,
                         ai.neargo.shop.product.service.StoreStockReader storeStockReader) {
        this.skuMapper = skuMapper;
        this.lockMapper = lockMapper;
        this.storeStockMapper = storeStockMapper;
        this.storeStockReader = storeStockReader;
    }

    /** 只用来认商品所属门店（预售回落的判据，见 {@link #presaleAt}） */
    private ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper goodsMapper;

    @Autowired
    public void setGoodsMapper(ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper goodsMapper) {
        this.goodsMapper = goodsMapper;
    }

    private OriginalStockRestoreService originalRestore;

    /** 开库存时行还不存在：行由它建，数量在这里写 */
    private ai.neargo.shop.product.service.impl.StoreSkuWrites storeSkuWrites;

    @Autowired
    public void setStoreSkuWrites(ai.neargo.shop.product.service.impl.StoreSkuWrites storeSkuWrites) {
        this.storeSkuWrites = storeSkuWrites;
    }

    @Autowired
    public void setOriginalRestore(OriginalStockRestoreService originalRestore) {
        this.originalRestore = originalRestore;
    }

    @Override
    public RestoreResult restoreOriginal(String purposeNo, StockDispositionPort.Original original,
            String confirmationOperationNo, List<SkuQty> items) {
        originalRestore.restore(purposeNo, original, confirmationOperationNo, items);
        return RestoreResult.COMPLETED;
    }
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void receiveReturn(String receiptNo, String afterSaleNo, String originalOrderNo,
                              String fulfillmentRef, List<ReturnLine> lines) {
        var deducted = deductedRows(originalOrderNo, fulfillmentRef);
        List<SkuQty> saleable = lines == null ? List.of() : lines.stream()
                .filter(line -> line.quality() == ReturnQuality.SALEABLE)
                .map(line -> new SkuQty(line.skuNo(), line.qty())).toList();
        if (!saleable.isEmpty()) putBack(receiptNo, originalOrderNo, deducted, saleable);
        // With platform-only inventory there is no inventory quarantine ledger. Unsaleable returns are
        // intentionally not added back to sellable stock; the receipt remains an after-sale fact.
    }

    @Override
    public String returnReceiptStatus(String receiptNo) { return "NOT_TRACKED"; }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.NESTED)
    public List<String> lock(String lockNo, List<SkuQty> items) {
        boolean tracked =
                items != null
                        && !items.isEmpty()
                        && items.stream().allMatch(item -> item.fulfillmentRef() != null);
        String manifest =
                tracked
                        ? StockDispositionContract.manifestHash(
                                StockDispositionContract.needs(items))
                        : null;
        if (!tracked) {
            var previous = DataScopeContext.executeWithoutScope(() -> lockMapper.lockOriginal(lockNo));
            if (previous.stream().anyMatch(row -> row.getSourceManifestHash() != null
                    || row.getSourceStoreNo() != null || row.getLifecycleVersion() != null
                    || row.getConfirmationOperationNo() != null || row.getFulfillmentRef() != null)) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            StockLockRoots.requireNotDeleted(previous);
        }
        if (tracked) {
            var previous =
                    DataScopeContext.executeWithoutScope(() -> lockMapper.lockOriginal(lockNo));
            if (!previous.isEmpty()) {
                StockLockRoots.requireNotDeleted(previous);
                var previousNeeds =
                        previous.stream()
                                .map(
                                        row ->
                                                new SkuQty(
                                                        row.getSkuNo(),
                                                        row.getQty(),
                                                        row.getSourceStoreNo(),
                                                        row.getFulfillmentRef(),
                                                        row.getLifecycleVersion() == null
                                                                ? 0
                                                                : row.getLifecycleVersion()))
                                .toList();
                if (previous.stream()
                                .anyMatch(
                                        row ->
                                                !manifest.equals(row.getSourceManifestHash())
                                                        || StockLockStates.RELEASED.equals(
                                                                row.getStatus())
                                                        || row.getLifecycleVersion() == null
                                                        || items.stream()
                                                                .anyMatch(
                                                                        item ->
                                                                                item
                                                                                                .lifecycleVersion()
                                                                                        != row
                                                                                                .getLifecycleVersion()))
                        || !manifest.equals(
                                StockDispositionContract.manifestHash(
                                        StockDispositionContract.needs(previousNeeds)))) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                return List.of();
            }
        }
        List<String> failed = new ArrayList<>();
        for (SkuQty item : items) {
            String storeNo = effectiveStore(item.skuNo(), item.storeNo());
            /*
             * 按 SKU 判定走哪条路，而不是按商家或按请求 ——
             * 同一个商家完全可能「大米按店管、酱油还没分」，一刀切会让没分的那些
             * 突然变成 0 库存（如果强制走店级）或无限库存（如果强制走主体级）。
             */
            boolean perStore = storeNo != null && !storeNo.isBlank() && hasStoreStock(item.skuNo());
            int affected = perStore
                    ? storeStockMapper.lockStock(storeNo, item.skuNo(), item.qty())
                    : DataScopeContext.executeWithoutScope(
                            () -> storeStockMapper.lockPool(item.skuNo(), item.qty()));
            /*
             * 现货不足 → **回落到预售额度**（P-3.3.1）。顺序不能反：先吃额度的话，
             * 有现货的时候也在消耗预售额度，而预售额度对应的是次日现采的采购计划 ——
             * 采购会按一个虚高的数字去备货。
             *
             * **只在主体级回落**：分店库存的语义是「没设过库存的店视为 0」，
             * 叠一个主体级额度上去，等于给没设库存的店开了一个后门 ——
             * 那家店会卖出它一件都没有的货。
             *
             * 商品所属门店那一行算主体级：建品时库存就写在它上面（接替了原 prd_sku.stock），
             * 不放开的话单店商家的预售整体失效（判据见 presaleAt）。
             */
            boolean presale = false;
            if (affected == 0 && (!perStore || presaleAt(item.skuNo(), storeNo))) {
                presale = DataScopeContext.executeWithoutScope(
                        () -> skuMapper.lockPresale(item.skuNo(), item.qty())) > 0;
                affected = presale ? 1 : 0;
            }
            if (affected == 0) {
                failed.add(item.skuNo());
                // 不 break：一次把所有不足的 SKU 都收集齐，端上能一次性标红，
                // 而不是让用户改一个提交一次再发现下一个
                continue;
            }
            PrdStockLock lock = new PrdStockLock();
            lock.setLockNo(lockNo);
            lock.setSkuNo(item.skuNo());
            lock.setFulfillmentRef(item.fulfillmentRef());
            lock.setQty(item.qty());
            if (tracked) {
                lock.setSourceManifestHash(manifest);
                lock.setSourceStoreNo(item.storeNo());
                lock.setLifecycleVersion(item.lifecycleVersion());
            }
            // **锁在哪张表就记在哪** —— 释放与确认靠它决定把数减回哪里，
            // 记错的后果是库存凭空多出或少掉一批，而且要等到对账才发现
            lock.setStoreNo(perStore ? storeNo : null);
            // 同理：吃的是现货还是预售额度也要记下来，否则释放时会把预售单的数
            // 减回 locked_stock —— 现货凭空多出一件，而那件货根本不存在
            lock.setPresale(presale ? 1 : 0);
            lock.setStatus(StockLockStates.LOCKED);
            lock.setLockedAt(LocalDateTime.now());
            lockMapper.insert(lock);
        }
        if (!failed.isEmpty()) {
            // 全成功或全失败：部分锁定的订单没法结算也没法退（TDD-backend 里 StockPort 的约定）
            // 抛异常让事务回滚，已锁的自然释放
            throw new PartialLockException(failed);
        }
        return failed;
    }

    /** 平台库存没有另一份线上额度，与 {@link #lock} 相同。要自己标事务：在类里直接调 lock 不经代理，保存点就没了 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.NESTED)
    public List<String> lockOnline(String lockNo, List<SkuQty> items) {
        return lock(lockNo, items);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void release(String lockNo) {
        forEachActiveLock(
                lockNo,
                lock -> {
                    releaseBalance(lock);
                    lock.setStatus(StockLockStates.RELEASED);
                    lock.setSettledAt(LocalDateTime.now());
                    checked(lock, lockMapper.updateById(lock));
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void confirm(String lockNo) {
        forEachActiveLock(lockNo, lock -> {
            /*
             * 预售单确认：**什么都不减**。sold_count 在锁定时就已经计入，
             * 而现货本来就没有 —— 去减 stock 会把一个已经是 0 的数减成负数，
             * 或者（因为 SQL 带 `stock >= qty` 的守卫）静默失败，
             * 让这一单永远停在 LOCKED，超时任务反复来释放它。
             */
            if (Integer.valueOf(1).equals(lock.getPresale())) {
                lock.setStatus(StockLockStates.CONFIRMED);
                lock.setSettledAt(LocalDateTime.now());
                checked(lock, lockMapper.updateById(lock));
                return;
            }
            // 锁定转实扣：总库存减、锁定量同步减，此后不再释放
            deductLocked(lock);
            lock.setStatus(StockLockStates.CONFIRMED);
            lock.setSettledAt(LocalDateTime.now());
            checked(lock, lockMapper.updateById(lock));
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void confirm(String lockNo, int lifecycleVersion) {
        if (lifecycleVersion != 2) { confirm(lockNo); return; }
        forEachActiveLock(
                lockNo,
                lock -> {
                    lock.setStatus(StockLockStates.ALLOCATED);
                    lock.setSettledAt(LocalDateTime.now());
                    checked(lock, lockMapper.updateById(lock));
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void issue(String fulfillmentRef) {
        List<PrdStockLock> locks = DataScopeContext.executeWithoutScope(() ->
                lockMapper.lockFulfillmentCurrent(fulfillmentRef));
        StockLockRoots.requireNotDeleted(locks);
        locks.stream().filter(row -> StockLockStates.ALLOCATED.equals(row.getStatus())).forEach(this::deductAllocated);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void releaseAllocated(String fulfillmentRef) {
        List<PrdStockLock> locks = DataScopeContext.executeWithoutScope(() ->
                lockMapper.lockFulfillmentCurrent(fulfillmentRef));
        StockLockRoots.requireNotDeleted(locks);
        locks.stream().filter(row -> StockLockStates.ALLOCATED.equals(row.getStatus())).forEach(
                lock -> {
                    releaseBalance(lock);
                    lock.setStatus(StockLockStates.RELEASED);
                    lock.setSettledAt(LocalDateTime.now());
                    checked(lock, lockMapper.updateById(lock));
                });
    }

    private void deductAllocated(PrdStockLock lock) {
        if (Integer.valueOf(1).equals(lock.getPresale())) {
            lock.setStatus(StockLockStates.CONFIRMED);
            lock.setSettledAt(LocalDateTime.now());
            checked(lock, lockMapper.updateById(lock));
            return;
        }
        deductLocked(lock);
        lock.setStatus(StockLockStates.CONFIRMED);
        lock.setSettledAt(LocalDateTime.now());
        checked(lock, lockMapper.updateById(lock));
    }

    /**
     * 现货锁定转实扣，<b>必须恰好扣到 1 行</b>。
     *
     * <p>SQL 带 {@code locked_stock >= qty AND stock >= qty}，0 行说明锁定量或实存已经对不上
     * （被改到锁定量以下、或历史漏账）。此前不看影响行数，照样把锁标成 CONFIRMED：
     * 账上「已扣」、库里没扣，locked_stock 还永远漏在那里 —— 那批货从此卖不出去，
     * 而对账之前没有任何人知道。这里抛出让整笔确认回滚，锁保持 LOCKED，
     * 由上游的重试 / 告警把它暴露出来，而不是把一笔错账静默落地。
     */
    private void deductLocked(PrdStockLock lock) {
        int affected = lock.getStoreNo() != null
                ? storeStockMapper.confirmStock(lock.getStoreNo(), lock.getSkuNo(), lock.getQty())
                : DataScopeContext.executeWithoutScope(
                        () -> storeStockMapper.confirmPool(lock.getSkuNo(), lock.getQty()));
        if (affected != 1) {
            LOG.error("[stock] 锁定转实扣未命中：lockNo={} sku={} store={} qty={} —— 锁定量或实存已对不上，拒绝标记 CONFIRMED",
                    lock.getLockNo(), lock.getSkuNo(), lock.getStoreNo(), lock.getQty());
            throw BizException.of(ErrorCode.STOCK_NOT_ENOUGH);
        }
    }

    private void releaseBalance(PrdStockLock lock) {
        if (Integer.valueOf(1).equals(lock.getPresale())) {
            checked(
                    lock,
                    DataScopeContext.executeWithoutScope(
                            () -> skuMapper.releasePresale(lock.getSkuNo(), lock.getQty())));
        } else if (lock.getStoreNo() != null)
            checked(
                    lock,
                    storeStockMapper.releaseStock(
                            lock.getStoreNo(), lock.getSkuNo(), lock.getQty()));
        else
            checked(
                    lock,
                    DataScopeContext.executeWithoutScope(
                            () -> storeStockMapper.releasePool(lock.getSkuNo(), lock.getQty())));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public RestoreResult restore(String restoreNo, String originalOrderNo, List<SkuQty> items) {
        var router = originalReturns.getIfAvailable();
        if (router == null) throw new IllegalStateException("FROZEN_RETURN_AUTHORITY_UNAVAILABLE");
        return router.restore(restoreNo, originalOrderNo, items);
    }

    /**
     * 线上单归还：这张商家订单当初从哪里扣的就还到哪里（读锁行），不看现在的库存设置 ——
     * 卖出之后才启用分店库存、或占的是预售额度的单，按现在的设置选落点都会还错（TDD-退款后归还补全 §2.5、§2.8）。
     *
     * <p><b>用保存点（NESTED）</b>：外层退款要能接住异常照常提交。加入外层事务的话，抛错会把外层标成只能回滚；
     * 用保存点则只撤回这一次归还。
     */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.NESTED)
    public RestoreResult restoreOriginal(String purposeNo, String originalLockNo, String fulfillmentRef,
                                         List<SkuQty> items) {
        putBack(purposeNo, originalLockNo, deductedRows(originalLockNo, fulfillmentRef), items);
        return RestoreResult.COMPLETED;
    }

    /** 门店单归还：规则与线上单同一处；没扣过库存的单（没有锁行）不归还。保存点的理由同上。 */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.NESTED)
    public void restoreSale(String restoreNo, String originalLockNo, List<SkuQty> items) {
        List<PrdStockLock> deducted = deductedRows(originalLockNo, null);
        if (deducted.isEmpty()) {
            LOG.info("[stock] {} 没有扣过库存，不归还：restoreNo={}", originalLockNo, restoreNo);
            return;
        }
        putBack(restoreNo, originalLockNo, deducted, items);
    }

    /** 这张单已实扣的锁行，锁住再读；给了商家订单号就只取它的（没记商家订单号的旧行也算） */
    private List<PrdStockLock> deductedRows(String lockNo, String fulfillmentRef) {
        List<PrdStockLock> originals = DataScopeContext.executeWithoutScope(() -> lockMapper.lockOriginal(lockNo));
        StockLockRoots.requireNotDeleted(originals);
        return originals.stream().filter(row -> StockLockStates.CONFIRMED.equals(row.getStatus()))
                .filter(row -> fulfillmentRef == null || row.getFulfillmentRef() == null
                        || fulfillmentRef.equals(row.getFulfillmentRef())).toList();
    }

    /** 按原锁行归还的唯一一份规则；同一 SKU 的几行（正价与赠品）先合并件数再对 */
    private void putBack(String restoreNo, String lockNo, List<PrdStockLock> deducted, List<SkuQty> items) {
        Map<String, Integer> wanted = new LinkedHashMap<>();
        items.forEach(item -> wanted.merge(item.skuNo(), item.qty(), Math::addExact));
        wanted.forEach((skuNo, qty) -> {
            List<PrdStockLock> source = deducted.stream().filter(row -> skuNo.equals(row.getSkuNo())).toList();
            if (!putBackSku(source, qty)) {
                LOG.error("[stock] 按原单归还未命中：restoreNo={} lockNo={} sku={} qty={} 原锁={}", restoreNo, lockNo,
                        skuNo, qty, source.stream().map(row -> "store=" + row.getStoreNo() + ",presale="
                                + row.getPresale() + ",qty=" + row.getQty()).toList());
                throw BizException.of(ErrorCode.CONFLICT);
            }
        });
    }

    /** 全退：每行还到各自那一处。只退一部分：几行都从同一处扣的才还，否则分不清该还哪一处，不猜 */
    private boolean putBackSku(List<PrdStockLock> source, int qty) {
        int sold = source.stream().mapToInt(PrdStockLock::getQty).sum();
        if (qty <= 0 || qty > sold) {
            return false;
        }
        if (qty == sold) {
            return source.stream().allMatch(row -> restoreBalance(row, row.getQty()) == 1);
        }
        boolean samePlace = source.stream().map(row -> row.getPresale() + "|" + row.getStoreNo()).distinct().count() == 1;
        return samePlace && restoreBalance(source.getFirst(), qty) == 1;
    }

    /** 已实扣的数加回原来那一处；返回写到的行数 */
    private int restoreBalance(PrdStockLock original, int qty) {
        return DataScopeContext.executeWithoutScope(() -> {
            if (Integer.valueOf(1).equals(original.getPresale())) {
                return skuMapper.releasePresale(original.getSkuNo(), qty);
            }
            return original.getStoreNo() != null
                    ? storeStockMapper.restoreStock(original.getStoreNo(), original.getSkuNo(), qty)
                    : storeStockMapper.restorePool(original.getSkuNo(), qty);
        });
    }

    /**
     * 这个 SKU 启用分店库存了吗 —— **只要有任意一条行就算启用**。
     *
     * <p>判据刻意放在「有没有行」而不是「这家店有没有行」：
     * 后者会让商家给 A 店设了库存之后，B 店因为没有行而回退到主体总量，
     * 变成事实上的无限供应。前者则是「你开始分店管了，那每家店都得设」，
     * 没设的店卖不出去 —— 少卖是可恢复的，超卖不是。
     */
    /**
     * 见 {@link StockPort#sellable}。<b>每个分支都对应 {@link #lock} 里的一个分支</b>——
     * 改 lock 的判据时这里要一起改，否则加购与下单对同一件货给出不同答案。
     */
    @Override
    public int sellable(String skuNo, String storeNo) {
        if (storeNo != null && !storeNo.isBlank() && hasStoreStock(skuNo)) {
            /*
             * 买家就在这家店里加的购 —— 只认这一行。**没有行就是 0**，不回退主体总量：
             * 回退等于「没设过库存的店无限供应」，与 lock 的判据必须逐字一致
             * （两处不一致会让加购放行、下单再拒，而那时人已经在结算页了）。
             */
            int here = storeStockReader.available(skuNo, storeNo);
            // 与 lock 同一判据：商品所属门店现货不足时回落预售额度
            return presaleAt(skuNo, storeNo) ? Math.max(here, presaleRemaining(skuNo)) : here;
        }
        return sellable(skuNo);
    }

    @Override
    public int sellable(String skuNo) {
        if (hasStoreStock(skuNo)) {
            // 分店库存：lock 按门店扣、不走预售。加购时不知道哪家店履约，取最能卖的那家
            int best = DataScopeContext.executeWithoutScope(() ->
                    storeStockMapper.selectList(Wrappers.<PrdStoreSku>lambdaQuery()
                            .eq(PrdStoreSku::getSkuNo, skuNo).ne(PrdStoreSku::getStoreNo, StockLockStates.ENTITY_POOL).isNotNull(PrdStoreSku::getSellableQty)))
                    .stream()
                    .mapToInt(s -> nz(s.getSellableQty()) - nz(s.getLockedQty()))
                    .max().stream().map(n -> Math.max(n, 0)).findFirst().orElse(0);
            // 没有门店上下文时 lock 走主体级、不足回落预售 —— 这里同口径把预售余量算进来
            return Math.max(best, presaleRemaining(skuNo));
        }
        ai.neargo.shop.store.entity.PrdSku sku = DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectOne(Wrappers.<ai.neargo.shop.store.entity.PrdSku>lambdaQuery()
                        .eq(ai.neargo.shop.store.entity.PrdSku::getSkuNo, skuNo)
                        .last("limit 1")));
        if (sku == null) {
            return 0;
        }
        int onHand = storeStockReader.available(skuNo, null);
        /*
         * 预售余量：与 lockPresale 的三个 WHERE 条件逐条对应 ——
         * 没开预售 / 已截单 都视为 0。**与现货取大，不相加**：
         * lock 是整单先试现货、不够再整单试预售，两者从不拼在一单里。
         */
        int presale = 0;
        if (nz(sku.getPresaleQuota()) > 0
                && (sku.getCutoffAt() == null || sku.getCutoffAt().isAfter(LocalDateTime.now()))) {
            presale = Math.max(nz(sku.getPresaleQuota()) - nz(sku.getSoldCount()), 0);
        }
        return Math.max(onHand, presale);
    }

    /**
     * 现货不足时能不能回落预售额度（额度是主体级的，记在 prd_sku 上）。
     *
     * <p>能：没有门店上下文，或这家店就是商品所属门店 —— 建品的库存写在所属门店那一行
     * （PR #59 起接替了 prd_sku.stock），它就是原来的主体级库存。
     * 不能：其他分店。没设过库存的店视为 0，叠主体额度上去等于开后门。
     */
    private boolean presaleAt(String skuNo, String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            return true;
        }
        return storeNo.equals(ownerStoreOf(skuNo));
    }

    /**
     * 这次调用实际落在哪家店（商品与库存方案 §3.2 S3）：带了门店就是那家；
     * 没带门店时，所属门店有店级库存行就落所属门店 —— 单店的库存就在那一行（PR #59 起建品写在那里）；
     * 都没有才返回空，走旧数据的主体库存池。存量调用方（{@code SkuQty(sku, qty)}）因此不必知道门店。
     */
    private String effectiveStore(String skuNo, String storeNo) {
        if (storeNo != null && !storeNo.isBlank()) {
            return storeNo;
        }
        String owner = ownerStoreOf(skuNo);
        if (owner == null || owner.isBlank()) {
            return null;
        }
        return DataScopeContext.executeWithoutScope(() ->
                storeStockMapper.selectCount(Wrappers.<PrdStoreSku>lambdaQuery()
                        .eq(PrdStoreSku::getSkuNo, skuNo).eq(PrdStoreSku::getStoreNo, owner)
                        .isNotNull(PrdStoreSku::getSellableQty))) > 0 ? owner : null;
    }

    /** 商品所属门店；查不到返回空 */
    private String ownerStoreOf(String skuNo) {
        if (goodsMapper == null) {
            return null;
        }
        ai.neargo.shop.store.entity.PrdSku sku = DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectOne(Wrappers.<ai.neargo.shop.store.entity.PrdSku>lambdaQuery()
                        .select(ai.neargo.shop.store.entity.PrdSku::getGoodsNo)
                        .eq(ai.neargo.shop.store.entity.PrdSku::getSkuNo, skuNo).last("limit 1")));
        if (sku == null || sku.getGoodsNo() == null) {
            return null;
        }
        ai.neargo.shop.store.entity.PrdGoods goods = DataScopeContext.executeWithoutScope(() ->
                goodsMapper.selectOne(Wrappers.<ai.neargo.shop.store.entity.PrdGoods>lambdaQuery()
                        .select(ai.neargo.shop.store.entity.PrdGoods::getStoreNo)
                        .eq(ai.neargo.shop.store.entity.PrdGoods::getGoodsNo, sku.getGoodsNo()).last("limit 1")));
        return goods == null ? null : goods.getStoreNo();
    }

    /** 预售余量：与 lockPresale 的 WHERE 条件逐条对应；没开预售或已截单为 0 */
    private int presaleRemaining(String skuNo) {
        ai.neargo.shop.store.entity.PrdSku sku = DataScopeContext.executeWithoutScope(() ->
                skuMapper.selectOne(Wrappers.<ai.neargo.shop.store.entity.PrdSku>lambdaQuery()
                        .eq(ai.neargo.shop.store.entity.PrdSku::getSkuNo, skuNo).last("limit 1")));
        if (sku == null || nz(sku.getPresaleQuota()) <= 0
                || (sku.getCutoffAt() != null && !sku.getCutoffAt().isAfter(LocalDateTime.now()))) {
            return 0;
        }
        return Math.max(nz(sku.getPresaleQuota()) - nz(sku.getSoldCount()), 0);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    /** 有没有任意一家店的店级库存。看列不看行：只设过门店价的店也有一行（见 {@link PrdStoreSku}）。 */
    private boolean hasStoreStock(String skuNo) {
        return DataScopeContext.executeWithoutScope(() ->
                storeStockMapper.selectCount(Wrappers.<PrdStoreSku>lambdaQuery()
                        .eq(PrdStoreSku::getSkuNo, skuNo).ne(PrdStoreSku::getStoreNo, StockLockStates.ENTITY_POOL).isNotNull(PrdStoreSku::getSellableQty))) > 0;
    }

    private static void checked(PrdStockLock lock, int affected) {
        if (lock.getConfirmationOperationNo() != null && affected != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 只处理 LOCKED 状态的行 —— 重复释放/确认因此天然幂等（超时任务与用户取消会撞车）。 */
    private void forEachActiveLock(String lockNo, java.util.function.Consumer<PrdStockLock> action) {
        List<PrdStockLock> locks = DataScopeContext.executeWithoutScope(() -> lockMapper.lockOriginal(lockNo));
        StockLockRoots.requireNotDeleted(locks);
        locks.stream().filter(row -> StockLockStates.LOCKED.equals(row.getStatus())).forEach(action);
    }

    /** 库存不足。带上具体 SKU，端上才能精确标红。 */
    public static class PartialLockException extends StockPort.ShortageException {
        private final transient List<String> skuNos;

        public PartialLockException(List<String> skuNos) {
            super();
            this.skuNos = skuNos;
        }

        public List<String> skuNos() {
            return skuNos;
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>平台档：就是原来 {@code MerchantGoodsServiceImpl.saveStock} 那一段，
     * 只是搬到了 Port 后面。<b>带条件的 UPDATE，不是「先查再 updateById」</b> ——
     * 后者在并发下会把中间那笔销售覆盖掉，而它与 {@code lockStock} 本来就该是同一套手法。
     */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void setOnHand(String skuNo, String storeNo, int onHand, String reason) {
        if (onHand < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String target = effectiveStore(skuNo, storeNo);
        boolean perStore = target != null && hasStoreStock(skuNo);
        // Lock complete native accounting rows first so a partial multi-market update cannot be reported success.
        if (perStore) {
            var current = DataScopeContext.executeWithoutScope(() -> storeStockMapper.lockSkuStoresCurrent(skuNo))
                    .stream().filter(row -> target.equals(row.getStoreNo()) && Integer.valueOf(0).equals(
                        row.getDeleted())).toList();
            if (current.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
            if (storeStockMapper.setStock(target, skuNo, onHand) != current.size()) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
        } else {
            var current = DataScopeContext.executeWithoutScope(() -> skuMapper.lockSkuCurrent(skuNo))
                    .stream().filter(row -> Integer.valueOf(0).equals(row.getDeleted())).toList();
            if (current.isEmpty()) throw BizException.of(ErrorCode.NOT_FOUND);
            var identity = current.getFirst();
            if (current.stream().anyMatch(row -> !Objects.equals(identity.getEntityNo(), row.getEntityNo())
                    || !Objects.equals(identity.getTenantNo(), row.getTenantNo()))) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            int changed = DataScopeContext.executeWithoutScope(() -> {
                var balances = storeStockMapper.lockSkuStoresCurrent(skuNo).stream()
                        .filter(row -> StockLockStates.ENTITY_POOL.equals(row.getStoreNo())).toList();
                if (balances.isEmpty()) {
                    startStoreStock(identity.getEntityNo(), StockLockStates.ENTITY_POOL, skuNo);
                } else if (balances.size() != 1 || !identity.getEntityNo().equals(balances.getFirst().getEntityNo())) {
                    throw BizException.of(ErrorCode.CONFLICT);
                }
                return storeStockMapper.setPool(skuNo, onHand);
            });
            if (changed != 1) throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void startStoreStock(String entityNo, String storeNo, String skuNo) {
        String market = homeMarket.trim().toUpperCase(Locale.ROOT);
        DataScopeContext.executeWithoutScope(() -> {
            if (storeStockMapper.startStock(storeNo, skuNo, market) == 0
                    && storeSkuWrites.find(storeNo, skuNo, market) == null) {
                PrdStoreSku row = new PrdStoreSku();
                row.setEntityNo(entityNo);
                row.setStoreNo(storeNo);
                row.setSkuNo(skuNo);
                row.setMarket(market);
                storeSkuWrites.insertReviving(row);
                storeStockMapper.startStock(storeNo, skuNo, market);
            }
        });
    }
}
