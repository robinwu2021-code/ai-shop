package ai.neargo.shop.trade.payment;

import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.OFFLINE;
import static ai.neargo.shop.trade.payment.OrderPaymentCodes.Sql.PAY;

/**
 * {@code ord_payment.received_at} 存的是哪个时区的值，只在这里写（TDD-汇总切日不随时区变 §1.2）。
 *
 * <p>同一列有两种存法：线下记账、它的冲正行、储值充值与冲正存 <b>UTC</b>；其余写入点（刷卡、扫码、线上分摊、晚到款、
 * 各种退款行，含现金退款）存 <b>写入时 JVM 的时区</b>。生产 JVM 是 UTC，两种值一样；JVM 不是 UTC 时就差几个小时，
 * 按日取数必须逐行分开比。写入点统一成 UTC 之后，这个类可以删掉。
 *
 * <p>片段里收款表的别名是 {@code p}，日期范围的参数名是 {@code days}
 * （{@link ai.neargo.shop.common.time.DayRange}）。不用小于号，在 {@code <script>} 内外都能直接拼。
 */
public final class OrderPaymentTimes {

    /** 这一行的 {@code received_at} 按 UTC 存。挂在支付单上的线下收款（{@code biz_type='ORDER'}）走另一个入帐口，不是 */
    public static final String STORED_UTC = "(COALESCE(p.source,'')=" + OFFLINE + " AND COALESCE(p.purpose,'')=" + PAY
            + " AND NOT COALESCE(p.biz_type,'')='ORDER')";

    /** 实收时间落在 {@code days} 里 */
    public static final String RECEIVED_IN_DAYS = "((" + STORED_UTC
            + " AND p.received_at >= #{days.startUtc} AND #{days.endUtc} > p.received_at) OR (NOT " + STORED_UTC
            + " AND p.received_at >= #{days.startLocal} AND #{days.endLocal} > p.received_at))";

    private OrderPaymentTimes() {
    }
}
