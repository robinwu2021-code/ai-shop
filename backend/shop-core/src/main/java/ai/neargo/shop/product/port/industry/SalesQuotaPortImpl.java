package ai.neargo.shop.product.port.industry;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.mapper.SalesQuotaSqlMapper;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import ai.neargo.shop.store.entity.PrdSalesQuota;
import ai.neargo.shop.store.entity.PrdStockLock;
import ai.neargo.shop.store.mapper.CatalogMappers.SalesQuotaMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StockLockMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 限量占用与可售库存锁同表：占用行 {@code lock_type=QUOTA}，不写 SKU 与子订单号，库存锁按订单号、子订单号、SKU
 * 查都查不到它。表里的状态是 LOCKED / CONFIRMED / RELEASED，对外仍叫 RESERVED / CONSUMED / RELEASED。
 */
@Component
public class SalesQuotaPortImpl implements SalesQuotaPort {
    private static final String TENANT = "MAIN";
    private static final String QUOTA_LOCK = "QUOTA";
    private static final String LOCKED = "LOCKED";
    private static final String CONFIRMED = "CONFIRMED";

    private final SalesQuotaMapper quotas;
    private final StockLockMapper locks;
    private final SalesQuotaSqlMapper sql;
    private final CallerTransaction caller;

    public SalesQuotaPortImpl(SalesQuotaMapper quotas, StockLockMapper locks, SalesQuotaSqlMapper sql,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager products) {
        this.quotas = quotas;
        this.locks = locks;
        this.sql = sql;
        this.caller = new CallerTransaction(products);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public Restriction lockRestriction(String entityNo, String storeNo, String restrictionNo) {
        var row = DataScopeContext.executeWithoutScope(() -> quotas.selectOne(ofStore(entityNo, storeNo)
                .eq(PrdSalesQuota::getRestrictionNo, restrictionNo).last("FOR UPDATE")));
        return row == null ? null : restriction(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public List<Restriction> lockStore(String entityNo, String storeNo) {
        return select(ofStore(entityNo, storeNo).orderByAsc(PrdSalesQuota::getRestrictionNo).last("FOR UPDATE"));
    }

    @Override
    public List<Restriction> uncleared(String entityNo, String storeNo, Collection<String> skuNos, boolean lock) {
        return skuNos.isEmpty() ? List.of() : caller.read(lock, () -> select(ofStore(entityNo, storeNo)
                .in(PrdSalesQuota::getSkuNo, skuNos).eq(PrdSalesQuota::getStatus, ACTIVE)
                .orderByAsc(PrdSalesQuota::getRestrictionNo).last(lock, "FOR UPDATE")));
    }

    @Override
    public RestrictionPage page(String entityNo, String storeNo, String skuNo, String status, LocalDateTime now,
            int page, int size) {
        var query = ofStore(entityNo, storeNo).eq(skuNo != null, PrdSalesQuota::getSkuNo, skuNo);
        if (EXPIRED.equals(status)) {
            query.and(w -> w.eq(PrdSalesQuota::getStatus, EXPIRED).or(x -> x.eq(PrdSalesQuota::getStatus, ACTIVE)
                    .le(PrdSalesQuota::getExpiresAt, now)));
        } else if (status != null) {
            query.eq(PrdSalesQuota::getStatus, status).and(ACTIVE.equals(status),
                    w -> w.isNull(PrdSalesQuota::getExpiresAt).or().gt(PrdSalesQuota::getExpiresAt, now));
        }
        var result = DataScopeContext.executeWithoutScope(() -> quotas.selectPage(
                new Page<PrdSalesQuota>(page, size), query.orderByAsc(PrdSalesQuota::getRestrictionNo)));
        return new RestrictionPage(result.getRecords().stream().map(SalesQuotaPortImpl::restriction).toList(),
                result.getTotal());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void insert(Restriction restriction) {
        var row = new PrdSalesQuota();
        row.setTenantNo(TENANT);
        row.setEntityNo(restriction.entityNo());
        row.setStoreNo(restriction.storeNo());
        row.setRestrictionNo(restriction.restrictionNo());
        row.setSkuNo(restriction.skuNo());
        row.setMode(restriction.mode());
        row.setBusinessDate(restriction.businessDate());
        // 总量列不允许空，没有总量写 0，读的时候还原
        row.setQuotaQty(restriction.quotaQty() == null ? BigDecimal.ZERO : restriction.quotaQty());
        row.setReservedQty(restriction.reservedQty());
        row.setConsumedQty(restriction.consumedQty());
        row.setStartsAt(restriction.startsAt());
        row.setExpiresAt(restriction.expiresAt());
        row.setStatus(restriction.status());
        row.setReason(restriction.reason());
        row.setOrderSource(restriction.orderSource());
        row.setFulfillment(restriction.fulfillment());
        row.setVersion(restriction.version());
        quotas.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean clear(Restriction restriction, String reason, LocalDateTime at, String actor) {
        return DataScopeContext.executeWithoutScope(() -> quotas.update(null,
                Wrappers.<PrdSalesQuota>lambdaUpdate().set(PrdSalesQuota::getStatus, CLEARED)
                        .set(PrdSalesQuota::getReason, reason)
                        .set(PrdSalesQuota::getVersion, restriction.version() + 1)
                        .set(PrdSalesQuota::getUpdatedAt, at).set(PrdSalesQuota::getUpdatedBy, actor)
                        .eq(PrdSalesQuota::getTenantNo, TENANT)
                        .eq(PrdSalesQuota::getEntityNo, restriction.entityNo())
                        .eq(PrdSalesQuota::getStoreNo, restriction.storeNo())
                        .eq(PrdSalesQuota::getRestrictionNo, restriction.restrictionNo())
                        .eq(PrdSalesQuota::getStatus, ACTIVE)
                        .eq(PrdSalesQuota::getVersion, restriction.version()))) == 1;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean count(Restriction restriction, BigDecimal reservedQty, BigDecimal consumedQty, LocalDateTime at,
            String actor) {
        return DataScopeContext.executeWithoutScope(() -> quotas.update(null,
                Wrappers.<PrdSalesQuota>lambdaUpdate().set(PrdSalesQuota::getReservedQty, reservedQty)
                        .set(PrdSalesQuota::getConsumedQty, consumedQty)
                        .set(PrdSalesQuota::getVersion, restriction.version() + 1)
                        .set(PrdSalesQuota::getUpdatedAt, at).set(PrdSalesQuota::getUpdatedBy, actor)
                        .eq(PrdSalesQuota::getTenantNo, TENANT)
                        .eq(PrdSalesQuota::getEntityNo, restriction.entityNo())
                        .eq(PrdSalesQuota::getStoreNo, restriction.storeNo())
                        .eq(PrdSalesQuota::getRestrictionNo, restriction.restrictionNo())
                        .eq(PrdSalesQuota::getVersion, restriction.version())
                        .ge(PrdSalesQuota::getQuotaQty, reservedQty.add(consumedQty)))) == 1;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public List<Claim> lockClaims(String entityNo, Collection<String> restrictionNos, String batchNo) {
        return restrictionNos.isEmpty() ? List.of() : DataScopeContext.executeWithoutScope(
                () -> sql.lockClaims(entityNo, restrictionNos, batchNo)).stream().map(this::claim).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public void insertClaim(Claim claim) {
        var exact = claim.quantity().stripTrailingZeros();
        boolean whole = exact.scale() <= 0;
        if (whole && exact.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var row = new PrdStockLock();
        row.setTenantNo(TENANT);
        row.setEntityNo(claim.entityNo());
        row.setStoreNo(claim.storeNo());
        row.setLockNo(claim.claimNo());
        row.setLockType(QUOTA_LOCK);
        row.setClaimNo(claim.claimNo());
        row.setRestrictionNo(claim.restrictionNo());
        row.setBatchNo(claim.batchNo());
        row.setQty(whole ? exact.intValueExact() : 0);
        row.setClaimQty(whole ? null : claim.quantity());
        row.setPresale(0);
        row.setStatus(LOCKED);
        row.setLockedAt(claim.claimedAt());
        row.setLifecycleVersion(0);
        locks.insert(row);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.MANDATORY)
    public boolean settle(Claim claim, String target, LocalDateTime at, String actor) {
        return DataScopeContext.executeWithoutScope(() -> locks.update(null, Wrappers.<PrdStockLock>lambdaUpdate()
                .set(PrdStockLock::getStatus, stored(target)).set(PrdStockLock::getSettledAt, at)
                .set(PrdStockLock::getUpdatedAt, at).set(PrdStockLock::getUpdatedBy, actor)
                .setSql("version=version+1").eq(PrdStockLock::getTenantNo, TENANT)
                .eq(PrdStockLock::getEntityNo, claim.entityNo()).eq(PrdStockLock::getClaimNo, claim.claimNo())
                .eq(PrdStockLock::getLockType, QUOTA_LOCK).eq(PrdStockLock::getStatus, LOCKED))) == 1;
    }

    @Override
    public List<PendingBatch> pending(LocalDateTime before, long afterCursor, int limit) {
        return DataScopeContext.executeWithoutScope(() -> locks.selectPage(new Page<PrdStockLock>(1, limit, false),
                claims().eq(PrdStockLock::getStatus, LOCKED).lt(PrdStockLock::getLockedAt, before)
                        .gt(PrdStockLock::getId, afterCursor).orderByAsc(PrdStockLock::getId))).getRecords().stream()
                .map(row -> new PendingBatch(row.getId(), row.getEntityNo(), row.getStoreNo(), row.getBatchNo()))
                .toList();
    }

    private List<Restriction> select(LambdaQueryWrapper<PrdSalesQuota> query) {
        return DataScopeContext.executeWithoutScope(() -> quotas.selectList(query)).stream()
                .map(SalesQuotaPortImpl::restriction).toList();
    }

    private static LambdaQueryWrapper<PrdSalesQuota> ofStore(String entityNo, String storeNo) {
        return Wrappers.<PrdSalesQuota>lambdaQuery().eq(PrdSalesQuota::getTenantNo, TENANT)
                .eq(PrdSalesQuota::getEntityNo, entityNo).eq(PrdSalesQuota::getStoreNo, storeNo);
    }

    private static LambdaQueryWrapper<PrdStockLock> claims() {
        return Wrappers.<PrdStockLock>lambdaQuery().eq(PrdStockLock::getTenantNo, TENANT)
                .eq(PrdStockLock::getLockType, QUOTA_LOCK);
    }

    private static Restriction restriction(PrdSalesQuota row) {
        return new Restriction(row.getEntityNo(), row.getRestrictionNo(), row.getStoreNo(), row.getSkuNo(),
                row.getMode(), row.getBusinessDate(), SOLD_OUT.equals(row.getMode()) ? null : row.getQuotaQty(),
                row.getReservedQty(), row.getConsumedQty(), row.getStartsAt(), row.getExpiresAt(), row.getStatus(),
                row.getReason(), row.getOrderSource(), row.getFulfillment(), row.getVersion());
    }

    private Claim claim(PrdStockLock row) {
        var quantity = row.getClaimQty() == null ? BigDecimal.valueOf(row.getQty()) : row.getClaimQty();
        return new Claim(row.getEntityNo(), row.getStoreNo(), row.getClaimNo(), row.getRestrictionNo(),
                row.getBatchNo(), quantity, exposed(row.getStatus()), row.getLockedAt());
    }

    private static String stored(String status) {
        return CONSUMED.equals(status) ? CONFIRMED : status;
    }

    private static String exposed(String status) {
        return LOCKED.equals(status) ? RESERVED : CONFIRMED.equals(status) ? CONSUMED : status;
    }
}
