package ai.neargo.shop.trade.payment;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * {@code ord_payment.received_at} 一律存 <b>UTC</b>，写入与读出的换算只在这里写（TDD-汇总切日不随时区变 §2.6）。
 *
 * <p>早先只有线下的行存 UTC，刷卡、扫码、线上与原路退的行存写入时 JVM 的时区；2026-12-23 起全部写入点统一。
 * 同表的 {@code created_at} 不归这里管，它仍是服务端本地时间。
 *
 * <p>SQL 片段里收款表的别名是 {@code p}，日期范围的参数名是 {@code days}
 * （{@link ai.neargo.shop.common.time.DayRange}）。不用小于号，在 {@code <script>} 内外都能直接拼。
 */
public final class OrderPaymentTimes {

    /** 实收时间落在 {@code days} 里 */
    public static final String RECEIVED_IN_DAYS =
            "(p.received_at >= #{days.startUtc} AND #{days.endUtc} > p.received_at)";

    /** 写进 {@code received_at} 的值 */
    public static LocalDateTime utc(Instant at) {
        return LocalDateTime.ofInstant(at, ZoneOffset.UTC);
    }

    /** 同上；支付服务给的到账时刻（毫秒）没有时，按现在 */
    public static LocalDateTime utc(Long epochMilli, Clock clock) {
        return utc(epochMilli == null ? clock.instant() : Instant.ofEpochMilli(epochMilli));
    }

    /** 读出来的 {@code received_at} 是哪一刻 */
    public static Instant instant(LocalDateTime receivedAt) {
        return receivedAt.toInstant(ZoneOffset.UTC);
    }

    private OrderPaymentTimes() {
    }
}
