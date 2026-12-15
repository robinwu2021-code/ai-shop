package ai.neargo.shop.support;

import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import org.springframework.jdbc.core.JdbcTemplate;

/** 场景里的真实收款：在（假）near-pay 上开一笔并付完；已付过的订单重放原收款（渠道必然重发）。 */
public final class RefundScenarioPayments {
    private RefundScenarioPayments() { }

    /** 返回 near-pay 的成功收款；订单转已支付由调用方经 markPaid / 付款页回查推进。 */
    public static OrdinaryPaymentPort.Attempt receivedForOrder(JdbcTemplate jdbc, FakeNearPay nearPay, String order) {
        var paid = nearPay.paid(order);
        if (paid != null) return paid;
        if (nearPay.markPaid(order) == null) {
            var source = jdbc.queryForMap("SELECT user_no,pay_amount,pay_channel FROM ord_pay_group WHERE pay_group_no=?", order);
            String channel = source.get("pay_channel") == null ? "WECHAT" : (String) source.get("pay_channel");
            nearPay.open(new SettlePort.PaymentOpen(order, (String) source.get("user_no"), null, channel,
                    ((Number) source.get("pay_amount")).longValue(), "scenario"));
            nearPay.markPaid(order);
        }
        return nearPay.paid(order);
    }
}
