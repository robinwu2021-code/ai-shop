package ai.neargo.shop.product.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.product.policy.SaleRestrictions;
import ai.neargo.shop.product.policy.StockLockStates;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.store.entity.PrdSalesQuota;
import ai.neargo.shop.store.entity.PrdStockLock;
import ai.neargo.shop.store.mapper.CatalogMappers.SalesQuotaMapper;
import ai.neargo.shop.store.mapper.CatalogMappers.StockLockMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 停售与限量的判断和计数，只在这里做（TDD-限量与临时停售 §2.3）。
 *
 * <p>规则在 {@code prd_sales_quota}，每张单占了多少在 {@code prd_stock_lock} 的 QUOTA 行。占用行的 {@code lock_no} 与
 * {@code fulfillment_ref} 必须留空：库存按这两列找自己的行，不看 {@code lock_type}。
 *
 * <p>扣数是一条带条件的 UPDATE。不能改成「按订单行现算已卖」：可重复读的快照看不到别人刚提交的单，会超卖。
 */
@Component
public class SaleRestrictionBook implements SaleRestrictionPort {

    private static final String TENANT = "MAIN";

    private final SalesQuotaMapper rules;
    private final StockLockMapper claims;

    public SaleRestrictionBook(SalesQuotaMapper rules, StockLockMapper claims) {
        this.rules = rules;
        this.claims = claims;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void sell(Sale sale) {
        var wanted = wanted(sale.lines());
        var inForce = inForce(sale.storeNo(), wanted.keySet(), sale.soldAt());
        for (int i = 0; i < inForce.size(); i++) {
            PrdSalesQuota rule = inForce.get(i);
            Line line = wanted.get(rule.getSkuNo());
            if (SaleRestrictions.SOLD_OUT.equals(rule.getMode())) {
                if (line.enforce()) {
                    throw refused(unsellable(inForce, wanted));
                }
            } else if (take(inForce.subList(i, inForce.size()), wanted)) {
                claim(sale, rule, line);
            }
        }
    }

    @Override
    public void requireSellable(String storeNo, List<Line> lines) {
        var wanted = wanted(lines);
        var unsellable = unsellable(inForce(storeNo, wanted.keySet(), Instant.now()), wanted);
        if (!unsellable.isEmpty()) {
            throw refused(unsellable);
        }
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PRODUCT_TX_MANAGER)
    public void release(String storeOrderNo) {
        var held = scoped(() -> claims.selectList(Wrappers.<PrdStockLock>lambdaQuery()
                .eq(PrdStockLock::getBatchNo, storeOrderNo).eq(PrdStockLock::getLockType, SaleRestrictions.LOCK_TYPE)
                .eq(PrdStockLock::getStatus, StockLockStates.CONFIRMED).orderByAsc(PrdStockLock::getId)));
        for (PrdStockLock claim : held) {
            int mine = scoped(() -> claims.update(null, Wrappers.<PrdStockLock>lambdaUpdate()
                    .set(PrdStockLock::getStatus, StockLockStates.RELEASED)
                    .set(PrdStockLock::getSettledAt, now()).setSql("version = version + 1")
                    .eq(PrdStockLock::getId, claim.getId()).eq(PrdStockLock::getStatus, StockLockStates.CONFIRMED)));
            if (mine == 1) {
                scoped(() -> rules.update(null, Wrappers.<PrdSalesQuota>lambdaUpdate()
                        .setSql("consumed_qty = consumed_qty - {0}, version = version + 1", claim.getQty())
                        .eq(PrdSalesQuota::getRestrictionNo, claim.getRestrictionNo())));
            }
        }
    }

    @Override
    public Map<String, State> states(String storeNo, Collection<String> skuNos) {
        Map<String, State> out = new HashMap<>();
        for (PrdSalesQuota rule : inForce(storeNo, skuNos, Instant.now())) {
            State one = SaleRestrictions.SOLD_OUT.equals(rule.getMode())
                    ? new State(true, SaleRestrictions.instant(rule.getExpiresAt()), null)
                    : new State(false, null, SaleRestrictions.left(rule));
            out.merge(rule.getSkuNo(), one, (a, b) -> a.paused() ? new State(true, a.pausedUntil(), b.left())
                    : new State(b.paused(), b.pausedUntil(), a.left()));
        }
        return out;
    }

    /** 同一 SKU 的几行合成一行，按 SKU 排序：两张单扣同几件商品时顺序一致，不会互相等 */
    private static TreeMap<String, Line> wanted(List<Line> lines) {
        var out = new TreeMap<String, Line>();
        for (Line line : lines) {
            if (line.skuNo() != null && !line.skuNo().isBlank()) {
                out.merge(line.skuNo(), line, (a, b) -> new Line(a.skuNo(), a.title(),
                        Math.addExact(a.qty(), b.qty()), a.enforce() || b.enforce()));
            }
        }
        return out;
    }

    /** 这一刻生效的规则：停售在前（停售的不必再说剩几件），其余按 SKU */
    private List<PrdSalesQuota> inForce(String storeNo, Collection<String> skuNos, Instant at) {
        if (storeNo == null || storeNo.isBlank() || skuNos.isEmpty()) {
            return List.of();
        }
        LocalDateTime then = SaleRestrictions.utc(at);
        return scoped(() -> rules.selectList(Wrappers.<PrdSalesQuota>lambdaQuery()
                .eq(PrdSalesQuota::getStoreNo, storeNo).in(PrdSalesQuota::getSkuNo, skuNos)
                .eq(PrdSalesQuota::getStatus, SaleRestrictions.ACTIVE)
                .in(PrdSalesQuota::getMode, SaleRestrictions.SOLD_OUT, SaleRestrictions.QUOTA)
                .le(PrdSalesQuota::getStartsAt, then)
                .and(w -> w.isNull(PrdSalesQuota::getExpiresAt).or().gt(PrdSalesQuota::getExpiresAt, then))
                .orderByDesc(PrdSalesQuota::getMode).orderByAsc(PrdSalesQuota::getSkuNo)
                .orderByAsc(PrdSalesQuota::getId)));
    }

    /**
     * 扣第一条规则的限量。
     *
     * @param rest 这一条和它后面还没扣的：不够时一起判，把卖不了的说全
     * @return 计进去了；false = 规则刚被解除，这一单不受限
     */
    private boolean take(List<PrdSalesQuota> rest, Map<String, Line> wanted) {
        PrdSalesQuota rule = rest.getFirst();
        Line line = wanted.get(rule.getSkuNo());
        while (scoped(() -> rules.update(null, Wrappers.<PrdSalesQuota>lambdaUpdate()
                .setSql("consumed_qty = consumed_qty + {0}, version = version + 1", line.qty())
                .eq(PrdSalesQuota::getId, rule.getId()).eq(PrdSalesQuota::getStatus, SaleRestrictions.ACTIVE)
                .apply(line.enforce(), "reserved_qty + consumed_qty + {0} <= quota_qty", line.qty()))) == 0) {
            // 加锁读当前值：快照里的剩余数可能是旧的。锁住之后若又够了，回头再扣一次必成
            PrdSalesQuota current = scoped(() -> rules.selectOne(Wrappers.<PrdSalesQuota>lambdaQuery()
                    .eq(PrdSalesQuota::getId, rule.getId()).last("FOR UPDATE")));
            if (current == null || !SaleRestrictions.ACTIVE.equals(current.getStatus())) {
                return false;
            }
            if (line.enforce() && SaleRestrictions.left(current) < line.qty()) {
                throw refused(unsellable(Stream.concat(Stream.of(current), rest.stream().skip(1)).toList(), wanted));
            }
        }
        return true;
    }

    private void claim(Sale sale, PrdSalesQuota rule, Line line) {
        var row = new PrdStockLock();
        row.setTenantNo(TENANT);
        row.setEntityNo(sale.entityNo());
        row.setStoreNo(sale.storeNo());
        row.setLockType(SaleRestrictions.LOCK_TYPE);
        row.setRestrictionNo(rule.getRestrictionNo());
        row.setBatchNo(sale.storeOrderNo());
        row.setSkuNo(line.skuNo());
        row.setQty(line.qty());
        row.setStatus(StockLockStates.CONFIRMED);
        row.setLockedAt(now());
        scoped(() -> claims.insert(row));
    }

    /** 这些规则下卖不了的，停售在前；只计数的行不算 */
    private static List<Unsellable> unsellable(List<PrdSalesQuota> rules, Map<String, Line> wanted) {
        var out = new LinkedHashMap<String, Unsellable>();
        for (PrdSalesQuota rule : rules) {
            Line line = wanted.get(rule.getSkuNo());
            if (!line.enforce()) {
                continue;
            }
            if (SaleRestrictions.SOLD_OUT.equals(rule.getMode())) {
                out.putIfAbsent(line.skuNo(), new Unsellable(line.skuNo(), title(line), ErrorCode.GOODS_SALE_PAUSED, null));
            } else if (SaleRestrictions.left(rule) < line.qty()) {
                out.putIfAbsent(line.skuNo(), new Unsellable(line.skuNo(), title(line), ErrorCode.GOODS_SALE_LIMIT_SHORT,
                        SaleRestrictions.left(rule)));
            }
        }
        return List.copyOf(out.values());
    }

    /** 错误码、文案与 skuNo、title、left 说第一件，全部的在 {@link SaleRestrictionPort#UNSELLABLE} */
    private static BizDetailedException refused(List<Unsellable> unsellable) {
        Unsellable first = unsellable.getFirst();
        var details = new HashMap<String, Object>(Map.of("skuNo", first.skuNo(), "title", first.title(),
                UNSELLABLE, unsellable));
        if (first.left() == null) {
            return new BizDetailedException(first.reason(), details, first.title());
        }
        details.put("left", first.left());
        return new BizDetailedException(first.reason(), details, first.title(), first.left());
    }

    private static String title(Line line) {
        return line.title() == null ? line.skuNo() : line.title();
    }

    private static LocalDateTime now() {
        return SaleRestrictions.utc(Instant.now());
    }

    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }
}
