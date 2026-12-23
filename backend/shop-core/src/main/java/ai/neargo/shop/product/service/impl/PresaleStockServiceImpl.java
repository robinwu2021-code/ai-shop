package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.SkuSqlMapper;
import ai.neargo.shop.product.mapper.StockLockSqlMapper;
import ai.neargo.shop.product.policy.StockLockStates;
import ai.neargo.shop.product.service.PresaleQuotaReader;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.store.entity.PrdStockLock;
import ai.neargo.shop.store.mapper.GoodsMappers.GoodsMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PresaleStockServiceImpl implements PresaleStockService {

    private static final int PRESALE = 1;

    private final SkuSqlMapper skus;
    private final StockLockSqlMapper locks;
    private final PresaleQuotaReader quota;

    public PresaleStockServiceImpl(SkuSqlMapper skus, StockLockSqlMapper locks, GoodsMapper goods) {
        this.skus = skus;
        this.locks = locks;
        this.quota = new PresaleQuotaReader(skus, goods);
    }

    @Override
    public Facts facts(String storeNo, String skuNo) {
        int open = quota.remaining(skuNo);
        int owed = find(presale().eq(PrdStockLock::getSkuNo, skuNo)
                .in(PrdStockLock::getStatus, StockLockStates.LOCKED, StockLockStates.ALLOCATED))
                .stream().mapToInt(PrdStockLock::getQty).sum();
        return new Facts(open > 0 && quota.usableAt(skuNo, storeNo) ? open : 0, owed);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void hold(String lockNo, String entityNo, List<SkuQty> items) {
        // 按 SKU 排序：两张单买同几件时加锁顺序一致
        items.stream().sorted(Comparator.comparing(SkuQty::skuNo)).forEach(item -> {
            if (DataScopeContext.executeWithoutScope(() -> skus.lockPresale(item.skuNo(), item.qty())) == 0) {
                throw new StockPort.ShortageException();
            }
            PrdStockLock row = new PrdStockLock();
            row.setEntityNo(entityNo);
            row.setLockNo(lockNo);
            row.setLockType(StockLockStates.SELLABLE);
            row.setStoreNo(item.storeNo());
            row.setSkuNo(item.skuNo());
            row.setQty(item.qty());
            row.setPresale(PRESALE);
            row.setFulfillmentRef(item.fulfillmentRef());
            row.setStatus(StockLockStates.LOCKED);
            row.setLockedAt(LocalDateTime.now());
            insert(row);
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void paid(String lockNo) {
        lock(presale().eq(PrdStockLock::getLockNo, lockNo).eq(PrdStockLock::getStatus, StockLockStates.LOCKED))
                .forEach(row -> settle(row, StockLockStates.ALLOCATED));
    }

    @Override
    public boolean awaiting(String fulfillmentRef) {
        return !waitingOf(fulfillmentRef).isEmpty();
    }

    @Override
    public List<Waiting> waitingFor(Collection<String> skuNos) {
        return skuNos.isEmpty() ? List.of() : waiting(presale().in(PrdStockLock::getSkuNo, skuNos));
    }

    @Override
    public List<Waiting> waitingOf(String fulfillmentRef) {
        return waiting(presale().eq(PrdStockLock::getFulfillmentRef, fulfillmentRef));
    }

    private List<Waiting> waiting(LambdaQueryWrapper<PrdStockLock> where) {
        return find(where.eq(PrdStockLock::getStatus, StockLockStates.ALLOCATED).orderByAsc(PrdStockLock::getId))
                .stream().map(PresaleStockServiceImpl::view).toList();
    }

    private static Waiting view(PrdStockLock row) {
        return new Waiting(row.getId(), row.getFulfillmentRef(), row.getStoreNo(), row.getSkuNo(), row.getQty());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void receive(Waiting row, Consumer<Waiting> reserve) {
        lock(presale().eq(PrdStockLock::getId, row.id()).eq(PrdStockLock::getStatus, StockLockStates.ALLOCATED))
                .forEach(current -> {
                    reserve.accept(view(current));
                    settle(current, StockLockStates.CONFIRMED);
                });
    }

    @Override
    public Set<String> receivedSkus(String fulfillmentRef) {
        return find(presale().eq(PrdStockLock::getFulfillmentRef, fulfillmentRef)
                .eq(PrdStockLock::getStatus, StockLockStates.CONFIRMED))
                .stream().map(PrdStockLock::getSkuNo).collect(Collectors.toSet());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void releaseWaiting(String fulfillmentRef) {
        lock(presale().eq(PrdStockLock::getFulfillmentRef, fulfillmentRef)
                .eq(PrdStockLock::getStatus, StockLockStates.ALLOCATED)).forEach(row -> {
                    giveBack(row.getSkuNo(), row.getQty());
                    settle(row, StockLockStates.RELEASED);
                });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public Split releaseTo(String fulfillmentRef, List<SkuQty> targets) {
        List<PrdStockLock> rows = lock(presale().eq(PrdStockLock::getFulfillmentRef, fulfillmentRef));
        List<SkuQty> onOrder = new ArrayList<>();
        List<SkuQty> onArrival = new ArrayList<>();
        for (SkuQty target : targets) {
            List<PrdStockLock> own = rows.stream().filter(row -> target.skuNo().equals(row.getSkuNo())).toList();
            if (own.isEmpty()) {
                onOrder.add(target);
                continue;
            }
            int before = own.stream().filter(row -> StockLockStates.RELEASED.equals(row.getStatus()))
                    .mapToInt(PrdStockLock::getQty).sum();
            int more = target.qty() - before;
            if (more <= 0) {
                continue;
            }
            // 一张门店订单里同一个 SKU 只有一行没退
            PrdStockLock live = own.stream().filter(row -> !StockLockStates.RELEASED.equals(row.getStatus()))
                    .findFirst().orElse(null);
            if (live == null || more > live.getQty() || StockLockStates.LOCKED.equals(live.getStatus())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (StockLockStates.CONFIRMED.equals(live.getStatus())) {
                onArrival.add(new SkuQty(target.skuNo(), more, target.storeNo(), target.fulfillmentRef(),
                        target.lifecycleVersion()));
            } else {
                releasePart(live, more);
            }
        }
        return new Split(onOrder, onArrival);
    }

    /** 等货的行退掉几件：退掉的另记一行，两行件数之和始终是下单件数，下次据此算已退多少 */
    private void releasePart(PrdStockLock live, int qty) {
        giveBack(live.getSkuNo(), qty);
        if (qty == live.getQty()) {
            settle(live, StockLockStates.RELEASED);
            return;
        }
        PrdStockLock gone = new PrdStockLock();
        gone.setEntityNo(live.getEntityNo());
        gone.setLockNo(live.getLockNo());
        gone.setLockType(live.getLockType());
        gone.setStoreNo(live.getStoreNo());
        gone.setSkuNo(live.getSkuNo());
        gone.setQty(qty);
        gone.setPresale(PRESALE);
        gone.setFulfillmentRef(live.getFulfillmentRef());
        gone.setStatus(StockLockStates.RELEASED);
        gone.setLockedAt(live.getLockedAt());
        gone.setSettledAt(LocalDateTime.now());
        insert(gone);
        live.setQty(live.getQty() - qty);
        update(live);
    }

    private void giveBack(String skuNo, int qty) {
        if (DataScopeContext.executeWithoutScope(() -> skus.releasePresale(skuNo, qty)) == 0) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private void settle(PrdStockLock row, String status) {
        row.setStatus(status);
        row.setSettledAt(LocalDateTime.now());
        update(row);
    }

    private void insert(PrdStockLock row) {
        DataScopeContext.executeWithoutScope(() -> locks.insert(row));
    }

    private void update(PrdStockLock row) {
        if (DataScopeContext.executeWithoutScope(() -> locks.updateById(row)) != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static LambdaQueryWrapper<PrdStockLock> presale() {
        return Wrappers.<PrdStockLock>lambdaQuery().eq(PrdStockLock::getPresale, PRESALE);
    }

    private List<PrdStockLock> find(LambdaQueryWrapper<PrdStockLock> where) {
        return DataScopeContext.executeWithoutScope(() -> locks.selectList(where));
    }

    private List<PrdStockLock> lock(LambdaQueryWrapper<PrdStockLock> where) {
        return find(where.orderByAsc(PrdStockLock::getId).last("FOR UPDATE"));
    }
}
