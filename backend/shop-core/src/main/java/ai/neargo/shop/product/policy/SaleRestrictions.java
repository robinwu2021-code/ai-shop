package ai.neargo.shop.product.policy;

import ai.neargo.shop.store.entity.PrdSalesQuota;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/** 停售与限量规则 {@code prd_sales_quota} 的取值与判断（生成实体不带常量，集中在这里）。时间列按 UTC 存。 */
public final class SaleRestrictions {

    /** 方式 {@code mode}：临时停售 / 限量 */
    public static final String SOLD_OUT = "SOLD_OUT";
    public static final String QUOTA = "QUOTA";

    /** 状态 {@code status}：生效 / 已解除。过期不改状态，读的时候按 {@code expires_at} 判 */
    public static final String ACTIVE = "ACTIVE";
    public static final String CLEARED = "CLEARED";

    /** {@code prd_stock_lock.lock_type}：这一行占的是限量，不是库存 */
    public static final String LOCK_TYPE = "QUOTA";

    private SaleRestrictions() {
    }

    /** 限量还剩几件；离线补传或改小数量会卖超，按 0 */
    public static int left(PrdSalesQuota rule) {
        return rule.getQuotaQty().subtract(rule.getReservedQty()).subtract(rule.getConsumedQty())
                .max(BigDecimal.ZERO).intValue();
    }

    /** 库里按 UTC 存、精确到毫秒 */
    public static LocalDateTime utc(Instant at) {
        return at == null ? null : LocalDateTime.ofInstant(at.truncatedTo(ChronoUnit.MILLIS), ZoneOffset.UTC);
    }

    public static Instant instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}
