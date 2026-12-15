package ai.neargo.shop.support;

import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.trade.service.OrderService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 测试里的「支付成功通知」：near-pay 收到渠道回执后，主应用把订单转已支付。
 *
 * <p>主应用不再内嵌支付域（2026-12-03），线上由付款页回查与 {@code order-paid-remote-recon} 向 near-pay 确认；
 * 老场景用例习惯 POST {@code /pay/callback/stub} 推进「付完了」，这里保留同一个入口：先在 {@link FakeNearPay}
 * 上把收款转成功，再走主应用真实的 {@link OrderService#markPaid}（幂等、只推进不回退，与回查同一条路）。
 * 只在测试源码里，且与旧端点同一装配条件（{@code shop.pay.stub=true}）。
 */
@Profile("api")
@ConditionalOnProperty(name = "shop.pay.stub", havingValue = "true")
// 不起 web 的上下文（worker）没有 HttpSecurity，下面那条过滤链装不起来
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@RestController
@RequestMapping("/pay/callback")
public class StubPayCallbackController {

    private final FakeNearPay nearPay;
    private final OrderService orders;
    private final JdbcTemplate jdbc;

    @Value("${shop.pay.stub-secret:stub-secret}")
    private String secret;

    public StubPayCallbackController(FakeNearPay nearPay, OrderService orders, JdbcTemplate jdbc) {
        this.nearPay = nearPay;
        this.orders = orders;
        this.jdbc = jdbc;
    }

    public record StubCallback(String outTradeNo, String transactionId, String sign) { }

    @PostMapping("/stub")
    public String stubPaid(@RequestBody StubCallback body) {
        if (body.outTradeNo() == null || !secret.equals(body.sign())) return "FAIL";
        var paid = nearPay.confirm(body.outTradeNo(), body.transactionId(), this::openFor);
        if (paid == null) return "FAIL";
        orders.markPaid(paid.orderNo(), paid.payChannel(), paid.tradeNo());
        return "SUCCESS";
    }

    /** 老用例直接拿订单号当商户单号：near-pay 上还没有这笔收款时按订单开一笔（与下单后发起支付等价）。 */
    private SettlePort.PaymentOpen openFor(String orderNo) {
        var rows = jdbc.queryForList("SELECT user_no,pay_amount,pay_channel FROM ord_pay_group WHERE pay_group_no=?", orderNo);
        if (rows.isEmpty()) return null;
        var row = rows.getFirst();
        String channel = row.get("pay_channel") == null ? "WECHAT" : (String) row.get("pay_channel");
        long amount = row.get("pay_amount") == null ? 0L : ((Number) row.get("pay_amount")).longValue();
        return new SettlePort.PaymentOpen(orderNo, (String) row.get("user_no"), null, channel, amount, "stub callback");
    }

    /** 回调不带 Bearer、靠验签；主应用已没有支付回调那条链，测试里补一条只放行这个前缀的。 */
    @Bean
    @Order(0)
    SecurityFilterChain stubPayCallbackChain(HttpSecurity http) throws Exception {
        return http.securityMatcher("/pay/callback/**")
                .csrf(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(r -> r.anyRequest().permitAll())
                .build();
    }
}
