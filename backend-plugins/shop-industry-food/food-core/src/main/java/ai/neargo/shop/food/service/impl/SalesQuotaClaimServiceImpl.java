package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.dto.SalesQuotaClaimSource;
import ai.neargo.shop.food.dto.SalesQuotaClaimVO;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.MenuDefinitionPolicy;
import ai.neargo.shop.food.policy.SalesRestrictionPolicy;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.spi.inventory.MaterialCatalogFacts;
import ai.neargo.shop.spi.product.industry.SalesQuotaPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Sales admission only; the caller freezes the returned references on its own batch.
 * Ordered restriction locks serialize every quota counter; the industry store policy is read, not locked (TDD §8-Q3 A).
 */
// 用商品库的事务：与调用方同一个库时加入它的事务，不同库时自己提交，调用方回滚留下的占用由 settleStale 放掉。
@Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER, propagation = Propagation.REQUIRED)
public class SalesQuotaClaimServiceImpl implements SalesQuotaClaimService {
    private final SalesQuotaPort quotas;
    private final StorePolicyMapper policies;
    private final OrderBatchMapper batches;
    private final Clock clock;

    public SalesQuotaClaimServiceImpl(SalesQuotaPort quotas, StorePolicyMapper policies,
                                     OrderBatchMapper batches, Clock clock) {
        this.quotas = quotas;
        this.policies = policies;
        this.batches = batches;
        this.clock = clock;
    }

    @Override
    public List<SalesQuotaClaimVO> reserve(String entity, String store, String batch, String source,
                                           String fulfillment, List<SalesQuotaClaimSource> sources) {
        context(entity, store, batch);
        MenuDefinitionPolicy.key(source);
        MenuDefinitionPolicy.key(fulfillment);
        SalesRestrictionPolicy.scope(source, fulfillment);
        Map<String, BigDecimal> requested = quantities(sources);
        return DataScopeContext.executeWithoutScope(() -> {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            FnbStorePolicy policy = storePolicy(entity, store);
            List<SalesQuotaPort.Restriction> locked = quotas.lockStore(entity, store);
            Map<String, SalesQuotaPort.Restriction> byNo = locked.stream().collect(Collectors.toMap(
                    SalesQuotaPort.Restriction::restrictionNo, Function.identity()));
            List<SalesQuotaPort.Claim> old = quotas.lockClaims(entity, byNo.keySet(), batch);
            if (!old.isEmpty()) {
                for (SalesQuotaPort.Claim claim : old) {
                    SalesQuotaPort.Restriction original = byNo.get(claim.restrictionNo());
                    BigDecimal wanted = original == null ? null : requested.get(original.skuNo());
                    if (wanted == null || claim.quantity() == null || claim.quantity().compareTo(wanted) != 0
                            || !List.of("RESERVED", "CONSUMED").contains(claim.status())) throw conflict();
                }
                return views(old);
            }
            LocalDate businessDate = businessDate(policy, now);
            List<SalesQuotaPort.Restriction> selected = locked.stream().filter(row -> requested.containsKey(row.skuNo())
                    && "ACTIVE".equals(row.status()) && row.startsAt() != null
                    && !row.startsAt().isAfter(now) && (row.expiresAt() == null || row.expiresAt().isAfter(now))
                    && (row.orderSource() == null || row.orderSource().equals(source))
                    && (row.fulfillment() == null || row.fulfillment().equals(fulfillment))
                    && (row.businessDate() == null || row.businessDate().equals(businessDate))).toList();
            // Validate every overlapping rule before posting any counter or claim.
            for (SalesQuotaPort.Restriction row : selected) {
                if ("SOLD_OUT".equals(row.mode())) throw conflict();
                if (!"QUOTA".equals(row.mode())) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                validCounters(row);
                if (row.quotaQty() == null || row.quotaQty().subtract(row.reservedQty())
                        .subtract(row.consumedQty()).compareTo(requested.get(row.skuNo())) < 0) throw conflict();
            }
            List<SalesQuotaPort.Claim> result = new ArrayList<>();
            for (SalesQuotaPort.Restriction row : selected) {
                BigDecimal quantity = requested.get(row.skuNo());
                updateCounters(row, row.reservedQty().add(quantity), row.consumedQty());
                var claim = new SalesQuotaPort.Claim(entity, store, BizKey.next("FSQC"), row.restrictionNo(), batch,
                        quantity, SalesQuotaPort.RESERVED, now);
                quotas.insertClaim(claim);
                result.add(claim);
            }
            return views(result);
        });
    }

    @Override public List<SalesQuotaClaimVO> release(String entity, String store, String batch) {
        return transition(entity, store, batch, "RELEASED");
    }
    @Override public List<SalesQuotaClaimVO> consume(String entity, String store, String batch) {
        return transition(entity, store, batch, "CONSUMED");
    }

    @Override
    public int settleStale(Instant before, int limit) {
        return DataScopeContext.executeWithoutScope(() -> {
            var until = LocalDateTime.ofInstant(before, ZoneOffset.UTC);
            int most = Math.max(1, Math.min(limit, 200));
            var seen = new HashSet<List<String>>();
            int settled = 0;
            long cursor = 0;
            for (var page = quotas.pending(until, cursor, 200); !page.isEmpty() && settled < most;
                    page = quotas.pending(until, cursor, 200)) {
                for (var claim : page) {
                    cursor = claim.cursor();
                    if (settled == most || !seen.add(List.of(claim.entityNo(), claim.batchNo()))) continue;
                    String target = outcome(claim);
                    if (target == null) continue;
                    transition(claim.entityNo(), claim.storeNo(), claim.batchNo(), target);
                    settled++;
                }
            }
            return settled;
        });
    }

    /** 批次还在途返回 null。批次不存在：占用提交了、批次那边回滚了，放掉。 */
    private String outcome(SalesQuotaPort.PendingBatch claim) {
        var batch = batches.selectOne(Wrappers.<FnbOrderBatch>lambdaQuery().select(FnbOrderBatch::getStatus)
                .eq(FnbOrderBatch::getEntityNo, claim.entityNo()).eq(FnbOrderBatch::getBatchNo, claim.batchNo()));
        if (batch == null || List.of("CANCELLED", "FAILED").contains(batch.getStatus())) {
            return SalesQuotaPort.RELEASED;
        }
        return "ACCEPTED".equals(batch.getStatus()) ? SalesQuotaPort.CONSUMED : null;
    }

    private List<SalesQuotaClaimVO> transition(String entity, String store, String batch, String target) {
        context(entity, store, batch);
        return DataScopeContext.executeWithoutScope(() -> {
            LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            storePolicy(entity, store);
            Map<String, SalesQuotaPort.Restriction> original = quotas.lockStore(entity, store).stream()
                    .collect(Collectors.toMap(SalesQuotaPort.Restriction::restrictionNo, Function.identity()));
            List<SalesQuotaPort.Claim> rows = quotas.lockClaims(entity, original.keySet(), batch);
            for (SalesQuotaPort.Claim claim : rows) {
                if (!original.containsKey(claim.restrictionNo()) || claim.quantity() == null
                        || claim.quantity().signum() <= 0 || !(target.equals(claim.status())
                        || "RESERVED".equals(claim.status()))) throw conflict();
            }
            for (SalesQuotaPort.Claim claim : rows) {
                if (target.equals(claim.status())) continue;
                SalesQuotaPort.Restriction restriction = original.get(claim.restrictionNo());
                validCounters(restriction);
                BigDecimal reserved = restriction.reservedQty().subtract(claim.quantity());
                BigDecimal consumed = restriction.consumedQty();
                if ("CONSUMED".equals(target)) consumed = consumed.add(claim.quantity());
                updateCounters(restriction, reserved, consumed);
                if (!quotas.settle(claim, target, now, "CHECKOUT")) throw conflict();
            }
            return rows.stream().map(row -> view(row, target)).toList();
        });
    }

    private FnbStorePolicy storePolicy(String entity, String store) {
        // 门店策略在行业库，订单侧（主库事务）只读不锁（TDD-餐饮域迁移新库 §8-Q3 方案 A）：
        // 限量靠限售规则行与认领行的锁串行，策略按读到的版本落地。
        var policy = policies.current(entity, store);
        if (policy == null) throw conflict();
        return policy;
    }
    private LocalDate businessDate(FnbStorePolicy policy, LocalDateTime now) {
        if (policy.getTimezone() == null || !ZoneId.getAvailableZoneIds().contains(policy.getTimezone())
                || policy.getCutoverMinute() == null || policy.getCutoverMinute() < 0
                || policy.getCutoverMinute() > 1439) throw conflict();
        return now.toInstant(ZoneOffset.UTC).atZone(ZoneId.of(policy.getTimezone()))
                .minusMinutes(policy.getCutoverMinute()).toLocalDate();
    }
    private void validCounters(SalesQuotaPort.Restriction row) {
        if (!decimal(row.reservedQty(), false) || !decimal(row.consumedQty(), false)
                || row.quotaQty() != null && (!decimal(row.quotaQty(), true)
                || row.reservedQty().add(row.consumedQty()).compareTo(row.quotaQty()) > 0)
                || row.version() == Long.MAX_VALUE) throw conflict();
    }
    private void updateCounters(SalesQuotaPort.Restriction row, BigDecimal reserved, BigDecimal consumed) {
        if (!decimal(reserved, false) || !decimal(consumed, false) || row.quotaQty() == null
                || reserved.add(consumed).compareTo(row.quotaQty()) > 0) throw conflict();
        if (!quotas.count(row, reserved, consumed, LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC),
                "CHECKOUT")) throw conflict();
    }
    private Map<String, BigDecimal> quantities(List<SalesQuotaClaimSource> sources) {
        if (sources == null || sources.isEmpty() || sources.size() > 1024) throw BizException.of(ErrorCode.BAD_REQUEST);
        Map<String, SalesQuotaClaimSource> unique = new LinkedHashMap<>();
        Map<String, BigDecimal> requested = new HashMap<>();
        for (SalesQuotaClaimSource source : sources) {
            if (source == null || !MaterialCatalogFacts.validKey(source.sourceRef(), 128)
                    || !decimal(source.quantity(), true)) throw BizException.of(ErrorCode.BAD_REQUEST);
            MenuDefinitionPolicy.key(source.skuNo());
            SalesQuotaClaimSource existing = unique.putIfAbsent(source.sourceRef(), source);
            if (existing != null) {
                if (!Objects.equals(existing.skuNo(), source.skuNo())
                        || existing.quantity().compareTo(source.quantity()) != 0) throw conflict();
                continue;
            }
            requested.merge(source.skuNo(), source.quantity(), BigDecimal::add);
            if (!decimal(requested.get(source.skuNo()), true)) throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return requested;
    }
    private boolean decimal(BigDecimal value, boolean positive) {
        if (value == null || (positive ? value.signum() <= 0 : value.signum() < 0)) return false;
        BigDecimal exact = value.stripTrailingZeros();
        return exact.scale() <= 6 && exact.precision() - exact.scale() <= 12;
    }
    private void context(String entity, String store, String batch) {
        MenuDefinitionPolicy.key(entity);
        MenuDefinitionPolicy.key(store);
        MenuDefinitionPolicy.key(batch);
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException("Quota claims require the caller's writable FOOD batch transaction");
        }
    }
    private List<SalesQuotaClaimVO> views(List<SalesQuotaPort.Claim> rows) {
        return rows.stream().map(row -> view(row, row.status())).toList();
    }
    private static SalesQuotaClaimVO view(SalesQuotaPort.Claim row, String status) {
        return new SalesQuotaClaimVO(row.claimNo(), row.restrictionNo(), row.batchNo(), row.quantity(), status);
    }
    private BizException conflict() { return BizException.of(ErrorCode.CONFLICT); }
}
