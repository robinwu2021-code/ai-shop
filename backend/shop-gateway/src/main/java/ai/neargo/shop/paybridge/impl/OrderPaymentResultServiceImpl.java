package ai.neargo.shop.paybridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.paybridge.OrderPaymentResultService;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.OrderRepairPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.mapper.TradeMappers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnProperty(name = "shop.pay.acquiring.mode", havingValue = "v2")
public class OrderPaymentResultServiceImpl implements OrderPaymentResultService {

    private static final Logger log = LoggerFactory.getLogger(OrderPaymentResultServiceImpl.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String EVENT_TYPE = "PAYMENT_SUCCEEDED";

    private final TradeMappers.OrderMapper orders;
    private final SettlePort settle;
    private final OrderRepairPort repair;

    public OrderPaymentResultServiceImpl(TradeMappers.OrderMapper orders, SettlePort settle, OrderRepairPort repair) {
        this.orders = orders;
        this.settle = settle;
        this.repair = repair;
    }

    @Override
    public Ack receive(String raw) {
        JsonNode fact = parse(raw);
        String eventId = fact.path("eventId").asString(), payOrderNo = fact.path("payOrderNo").asString(),
                orderNo = fact.path("outOrderNo").asString();
        long paid = fact.path("paidMinor").asLong();
        if (!EVENT_TYPE.equals(fact.path("eventType").asString())
                || !PaymentPort.MALL_ORDER.equals(fact.path("bizType").asString())
                || payOrderNo.isBlank() || orderNo.isBlank() || paid <= 0
                || !eventId.equals(EVENT_TYPE + "|" + payOrderNo + "|2")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        }
        String sha = sha256(raw);
        OrdOrder order = DataScopeContext.executeWithoutScope(() -> orders.selectOne(
                Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getOrderNo, orderNo)));
        if (order == null) return ignored(eventId, sha, orderNo, "order not found");
        if (OrdOrder.PAID.equals(order.getStatus())) return new Ack(eventId, sha, "DUPLICATE", null);
        if (!OrdOrder.WAIT_PAY.equals(order.getStatus())) {
            // 钱收到了但订单已不待付（关单后到账等）：送达即可，留给人工核对与原路退款
            return ignored(eventId, sha, orderNo, "order status " + order.getStatus());
        }
        SettlePort.PaymentReceipt receipt;
        try {
            receipt = settle.successPayment(orderNo);
        } catch (RuntimeException unavailable) {
            log.warn("[order-payment-result] 回查 near-pay 失败 order={} cause={}", orderNo, unavailable.toString());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "payment query unavailable");
        }
        if (receipt == null || !"SUCCESS".equals(receipt.status())
                || !payOrderNo.equals(receipt.outTradeNo())
                || !Objects.equals(receipt.amountMinor(), paid)
                || !Objects.equals(order.getPayAmount(), paid)) {
            log.warn("[order-payment-result] 推送与回查不符 order={} payOrder={} paid={} receipt={}",
                    orderNo, payOrderNo, paid, receipt);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "payment result not confirmed");
        }
        // 交易号用回查结果的：markPaid 内部会再回查一次并核对渠道与交易号（查单补上渠道交易号前见 G2）
        repair.markPaid(orderNo, receipt.payChannel(), receipt.tradeNo());
        return new Ack(eventId, sha, "APPLIED", null);
    }

    private static Ack ignored(String eventId, String sha, String orderNo, String why) {
        log.warn("[order-payment-result] 已收款但不入账 order={} reason={}", orderNo, why);
        return new Ack(eventId, sha, "IGNORED", null);
    }

    private static JsonNode parse(String raw) {
        try {
            return JSON.readTree(raw);
        } catch (RuntimeException malformed) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        }
    }

    private static String sha256(String raw) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
