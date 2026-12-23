package ai.neargo.shop.spi.product.industry;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * 限量与估清（prd_sales_quota）及其占用（prd_stock_lock 的 QUOTA 行）。时间一律 UTC。
 * 加锁读与写方法必须在商品库事务里调用。
 */
public interface SalesQuotaPort {
    String ACTIVE = "ACTIVE";
    String CLEARED = "CLEARED";
    String EXPIRED = "EXPIRED";
    String SOLD_OUT = "SOLD_OUT";
    String RESERVED = "RESERVED";
    String CONSUMED = "CONSUMED";
    String RELEASED = "RELEASED";

    /** quotaQty 空表示没有总量（估清）；orderSource、fulfillment 空表示全部。 */
    record Restriction(String entityNo, String restrictionNo, String storeNo, String skuNo, String mode,
            LocalDate businessDate, BigDecimal quotaQty, BigDecimal reservedQty, BigDecimal consumedQty,
            LocalDateTime startsAt, LocalDateTime expiresAt, String status, String reason, String orderSource,
            String fulfillment, long version) { }

    record RestrictionPage(List<Restriction> rows, long total) { }

    record Claim(String entityNo, String storeNo, String claimNo, String restrictionNo, String batchNo,
            BigDecimal quantity, String status, LocalDateTime claimedAt) { }

    /** cursor 用来接着往后翻。 */
    record PendingBatch(long cursor, String entityNo, String storeNo, String batchNo) { }

    Restriction lockRestriction(String entityNo, String storeNo, String restrictionNo);

    /** 锁住这家店的全部规则，按规则号排序；所有调用方用同一个锁序。 */
    List<Restriction> lockStore(String entityNo, String storeNo);

    /** 这些 SKU 上没解除的规则（含已过期还没标记的），按规则号排序。 */
    List<Restriction> uncleared(String entityNo, String storeNo, Collection<String> skuNos, boolean lock);

    /** status 可空；到期但没标记的按已过期算。 */
    RestrictionPage page(String entityNo, String storeNo, String skuNo, String status, LocalDateTime now,
            int page, int size);

    void insert(Restriction restriction);

    /** 版本不符或已解除返回 false。 */
    boolean clear(Restriction restriction, String reason, LocalDateTime at, String actor);

    /** 版本不符或超过总量返回 false；成功后版本加一。 */
    boolean count(Restriction restriction, BigDecimal reservedQty, BigDecimal consumedQty, LocalDateTime at,
            String actor);

    /** 这一批在这些规则上的占用，按规则号排序。restrictionNos 传刚锁住的规则：只锁这几行，不碰别人的库存锁定。 */
    List<Claim> lockClaims(String entityNo, Collection<String> restrictionNos, String batchNo);

    void insertClaim(Claim claim);

    /** 把「已占」改成 CONSUMED 或 RELEASED；不是「已占」返回 false。 */
    boolean settle(Claim claim, String target, LocalDateTime at, String actor);

    /** 在 before 之前占用、至今没有结果的批次，按占用先后。 */
    List<PendingBatch> pending(LocalDateTime before, long afterCursor, int limit);
}
