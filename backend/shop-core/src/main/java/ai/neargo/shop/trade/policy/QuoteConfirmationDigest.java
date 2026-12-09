package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 报价确认摘要（TDD-T0报价接主干开单 §2.4）的唯一实现：报价引擎发给调用方、T1 开单时核对，用的都是它。
 * 绑定报价号、金额结果摘要与有效期，调用方改不了任何一项而不被发现。
 */
public final class QuoteConfirmationDigest {
    private QuoteConfirmationDigest() {}

    /** {@code expiresAt} 是 UTC 时刻的 ISO-8601 文本（{@link java.time.Instant#toString()}）。 */
    public static String of(String quoteNo, String economicsHash, String expiresAt) {
        return PricingSnapshotHash.of(List.of("PRICING_CONFIRMATION_V1", quoteNo, economicsHash, expiresAt));
    }

    /** 库里存的有效期是不带时区的 UTC 时间。 */
    public static String of(String quoteNo, String economicsHash, LocalDateTime expiresAtUtc) {
        return of(quoteNo, economicsHash, expiresAtUtc.toInstant(ZoneOffset.UTC).toString());
    }
}
