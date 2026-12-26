package ai.neargo.shop.product.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.product.policy.SaleRestrictions;
import ai.neargo.shop.product.service.SaleRestrictionService;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.store.entity.PrdSalesQuota;
import ai.neargo.shop.store.mapper.CatalogMappers.SalesQuotaMapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 每家店每个 SKU 至多一条停售、每天至多一条限量在生效，由库里的唯一键保证。再次设置改原来那一行，解除之后再设是新的一行。
 * 每个动作只写一行，不另开事务。
 */
@Service
public class SaleRestrictionServiceImpl implements SaleRestrictionService {

    private static final String TENANT = "MAIN";

    private final SalesQuotaMapper rules;
    private final GoodsQueryPort goods;

    public SaleRestrictionServiceImpl(SalesQuotaMapper rules, GoodsQueryPort goods) {
        this.rules = rules;
        this.goods = goods;
    }

    @Override
    public List<RestrictionVO> list(String entityNo, String storeNo) {
        var now = UtcTime.nowTruncatedToMillis();
        List<PrdSalesQuota> rows = scoped(() -> rules.selectList(Wrappers.<PrdSalesQuota>lambdaQuery()
                .eq(PrdSalesQuota::getEntityNo, entityNo).eq(PrdSalesQuota::getStoreNo, storeNo)
                .eq(PrdSalesQuota::getStatus, SaleRestrictions.ACTIVE)
                .in(PrdSalesQuota::getMode, SaleRestrictions.SOLD_OUT, SaleRestrictions.QUOTA)
                // 只对某来源、某履约生效的规则由设它的那一方管：这里解除不了，列出来会让人以为能解除
                .isNull(PrdSalesQuota::getOrderSource).isNull(PrdSalesQuota::getFulfillment)
                .and(w -> w.isNull(PrdSalesQuota::getExpiresAt).or().gt(PrdSalesQuota::getExpiresAt, now))
                .orderByAsc(PrdSalesQuota::getStartsAt).orderByAsc(PrdSalesQuota::getId)));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, SkuSnapshot> skus = goods.snapshot(rows.stream().map(PrdSalesQuota::getSkuNo).distinct().toList(),
                Map.of(entityNo, storeNo));
        return rows.stream().map(r -> view(r, skus.get(r.getSkuNo()))).toList();
    }

    @Override
    public void pause(String entityNo, String storeNo, String skuNo, Instant expiresAt, String reason) {
        requireSoldHere(entityNo, storeNo, skuNo);
        var row = rule(SaleRestrictions.SOLD_OUT, null, Instant.now(), expiresAt, 0, reason);
        save(entityNo, storeNo, skuNo, row, active(storeNo, skuNo, row)
                .set(PrdSalesQuota::getStartsAt, row.getStartsAt()).set(PrdSalesQuota::getExpiresAt, row.getExpiresAt()));
    }

    @Override
    public void resume(String entityNo, String storeNo, String skuNo) {
        clear(entityNo, storeNo, skuNo, rule(SaleRestrictions.SOLD_OUT, null, null, null, 0, null));
    }

    @Override
    public void limit(String entityNo, String storeNo, String skuNo, int quantity, LocalDate day, String reason) {
        requireSoldHere(entityNo, storeNo, skuNo);
        var calendar = BusinessCalendar.current();
        Instant now = Instant.now();
        LocalDate on = day == null ? calendar.dateOf(now) : day;
        if (on.isBefore(calendar.dateOf(now))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 从设定那一刻开始数：更早成交、晚到的离线单不算进来
        Instant opens = calendar.startOf(on);
        var row = rule(SaleRestrictions.QUOTA, on, opens.isAfter(now) ? opens : now, calendar.startOf(on.plusDays(1)),
                quantity, reason);
        save(entityNo, storeNo, skuNo, row, active(storeNo, skuNo, row)
                .set(PrdSalesQuota::getQuotaQty, row.getQuotaQty()));
    }

    @Override
    public void unlimit(String entityNo, String storeNo, String skuNo, LocalDate day) {
        clear(entityNo, storeNo, skuNo, rule(SaleRestrictions.QUOTA,
                day == null ? BusinessCalendar.current().today() : day, null, null, 0, null));
    }

    private void requireSoldHere(String entityNo, String storeNo, String skuNo) {
        SkuSnapshot sku = goods.snapshot(List.of(skuNo), Map.of(entityNo, storeNo)).get(skuNo);
        if (sku == null || !entityNo.equals(sku.merchantNo()) || sku.storeNo() != null && !storeNo.equals(sku.storeNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    /** 改生效中的那一行；没有就新建 */
    private void save(String entityNo, String storeNo, String skuNo, PrdSalesQuota row,
                      LambdaUpdateWrapper<PrdSalesQuota> change) {
        change.set(PrdSalesQuota::getReason, row.getReason()).setSql("version = version + 1");
        if (scoped(() -> rules.update(null, change)) > 0) {
            return;
        }
        row.setTenantNo(TENANT);
        row.setEntityNo(entityNo);
        row.setStoreNo(storeNo);
        row.setSkuNo(skuNo);
        row.setRestrictionNo(BizKey.next(BizKey.SALE_RESTRICTION));
        row.setReservedQty(BigDecimal.ZERO);
        row.setConsumedQty(BigDecimal.ZERO);
        row.setStatus(SaleRestrictions.ACTIVE);
        try {
            scoped(() -> rules.insert(row));
        } catch (DuplicateKeyException race) {
            // 另一个人刚设了同一条：让端上刷新后再决定，不盖掉
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private void clear(String entityNo, String storeNo, String skuNo, PrdSalesQuota which) {
        scoped(() -> rules.update(null, active(storeNo, skuNo, which).eq(PrdSalesQuota::getEntityNo, entityNo)
                .set(PrdSalesQuota::getStatus, SaleRestrictions.CLEARED).setSql("version = version + 1")));
    }

    /** 生效中、对所有来源与履约都算的那一行；带范围的（如餐饮只停外送）不归这里改 */
    private static LambdaUpdateWrapper<PrdSalesQuota> active(String storeNo, String skuNo, PrdSalesQuota which) {
        return Wrappers.<PrdSalesQuota>lambdaUpdate()
                .eq(PrdSalesQuota::getStoreNo, storeNo).eq(PrdSalesQuota::getSkuNo, skuNo)
                .eq(PrdSalesQuota::getMode, which.getMode()).eq(PrdSalesQuota::getStatus, SaleRestrictions.ACTIVE)
                .isNull(PrdSalesQuota::getOrderSource).isNull(PrdSalesQuota::getFulfillment)
                .eq(which.getBusinessDate() != null, PrdSalesQuota::getBusinessDate, which.getBusinessDate());
    }

    private static PrdSalesQuota rule(String mode, LocalDate day, Instant from, Instant until, int quantity, String reason) {
        var row = new PrdSalesQuota();
        row.setMode(mode);
        row.setBusinessDate(day);
        row.setStartsAt(UtcTime.ofTruncatedToMillis(from));
        row.setExpiresAt(UtcTime.ofTruncatedToMillis(until));
        row.setQuotaQty(BigDecimal.valueOf(quantity));
        row.setReason(reason == null ? "" : reason);
        return row;
    }

    private static RestrictionVO view(PrdSalesQuota r, SkuSnapshot sku) {
        boolean limited = SaleRestrictions.QUOTA.equals(r.getMode());
        return new RestrictionVO(r.getMode(), r.getSkuNo(), sku == null ? null : sku.goodsNo(),
                sku == null ? null : sku.title(), sku == null ? null : sku.spec(), r.getBusinessDate(),
                UtcTime.instant(r.getStartsAt()), UtcTime.instant(r.getExpiresAt()),
                limited ? r.getQuotaQty().intValue() : null, limited ? r.getConsumedQty().intValue() : null,
                limited ? SaleRestrictions.left(r) : null, r.getReason());
    }

    private static <T> T scoped(Supplier<T> action) {
        return DataScopeContext.executeWithoutScope(action);
    }
}
