package ai.neargo.shop.paybridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.paybridge.OrderPaymentResultService;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.trade.OrderRepairPort;
import ai.neargo.shop.spi.trade.StoreTerminalPaymentResultPort;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdPaymentExceptionNotice;
import ai.neargo.shop.trade.service.PaymentExceptionNotices;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.mapper.TradeMappers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
    static final String CLOSED_EVENT = "PAYMENT_CLOSED";
    static final String REFUND_EVENT = "REFUND_SUCCEEDED";
    /** 多收的付款（支付单关闭后才到账、同一支付单又付成一笔）：发现、处理完各一条（TDD-多收付款通知接收） */
    static final String EXCEPTION_EVENT = "PAYMENT_EXCEPTION";
    static final String EXCEPTION_CLOSED_EVENT = "PAYMENT_EXCEPTION_CLOSED";
    /** 订单改造 C2：near-pay 发到 {@code STORE_ORDER} 目的地的业务类型（C1），与商城单同一份 v3 载荷 */
    static final String STORE_ORDER = "STORE_ORDER";
    static final String PAY_GROUP = "PAY_GROUP";
    static final String BIZ_COLLECT = "BIZ_COLLECT";
    /** 订单改造 V3：餐饮先付（开关关着时 near-pay 支付单的业务类型），与商城单同一条路入帐 */
    static final java.util.Set<String> BIZ_TYPES = java.util.Set.of(PaymentPort.MALL_ORDER, STORE_ORDER, PAY_GROUP,
            BIZ_COLLECT, PaymentPort.FOOD_CHECK);

    private final TradeMappers.OrderMapper orders;
    private final SettlePort settle;
    private final OrderRepairPort repair;
    /** 门店销售单指定终端收款（outOrderNo 以 TPA 开头）的入账；交易域没装时为空 */
    private final StoreTerminalPaymentResultPort terminalPayments;
    /** 门店订单收款（出码 / 付款链接，{@code bizType=STORE_ORDER}）回查后入账；独立支付服务没装时为空 */
    private ai.neargo.shop.paybridge.StoreOrderCollectionLookup collections;
    private ai.neargo.shop.trade.service.StoreOrderSettlementService settlements;

    /** 收款尝试（按尝试号查是哪个入口发起的）与到账回执（播报）；没装时为空 */
    private ai.neargo.shop.trade.service.CollectionAttempts attempts;
    private ai.neargo.shop.trade.service.StoreCollectionReceipts receipts;

    /** 多收付款通知的登记；没装时为空 */
    private PaymentExceptionNotices paymentExceptions;

    @Autowired(required = false)
    public void setPaymentExceptions(PaymentExceptionNotices notices) {
        this.paymentExceptions = notices;
    }

    @Autowired(required = false)
    public void setCollectionAttempts(ObjectProvider<ai.neargo.shop.trade.service.CollectionAttempts> attempts,
                                      ObjectProvider<ai.neargo.shop.trade.service.StoreCollectionReceipts> receipts) {
        this.attempts = attempts.getIfAvailable();
        this.receipts = receipts.getIfAvailable();
    }

    @Autowired(required = false)
    public void setStoreOrderCollections(ObjectProvider<ai.neargo.shop.pay.client.PayBizInternalApi> pay,
                                         ObjectProvider<ai.neargo.shop.trade.service.StoreOrderSettlementService> settlements) {
        var api = pay.getIfAvailable();
        this.collections = api == null ? null : new ai.neargo.shop.paybridge.StoreOrderCollectionLookup(api);
        this.settlements = settlements.getIfAvailable();
    }

    /** 直接给回查与落帐（单测、手工装配） */
    public void useStoreOrderCollections(ai.neargo.shop.paybridge.StoreOrderCollectionLookup collections,
                                  ai.neargo.shop.trade.service.StoreOrderSettlementService settlements) {
        this.collections = collections;
        this.settlements = settlements;
    }

    public OrderPaymentResultServiceImpl(TradeMappers.OrderMapper orders, SettlePort settle, OrderRepairPort repair) {
        this(orders, settle, repair, (StoreTerminalPaymentResultPort) null);
    }

    @Autowired
    public OrderPaymentResultServiceImpl(TradeMappers.OrderMapper orders, SettlePort settle, OrderRepairPort repair,
                                         ObjectProvider<StoreTerminalPaymentResultPort> terminalPayments) {
        this(orders, settle, repair, terminalPayments.getIfAvailable());
    }

    OrderPaymentResultServiceImpl(TradeMappers.OrderMapper orders, SettlePort settle, OrderRepairPort repair,
                                  StoreTerminalPaymentResultPort terminalPayments) {
        this.orders = orders;
        this.settle = settle;
        this.repair = repair;
        this.terminalPayments = terminalPayments;
    }

    @Override
    public Ack receive(String raw) {
        JsonNode fact = parse(raw);
        // 三端契约 §3.2：关单与退款事件与成功事件同一入口（HTTP 与 MQ 都到这里），按 eventType 分流
        return switch (fact.path("eventType").asString()) {
            case EVENT_TYPE -> succeeded(fact, raw);
            case CLOSED_EVENT -> closed(fact, sha256(raw));
            case REFUND_EVENT -> refunded(fact, sha256(raw));
            case EXCEPTION_EVENT, EXCEPTION_CLOSED_EVENT -> paymentException(fact, sha256(raw));
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result type not supported");
        };
    }

    /**
     * 多收的付款由 near-pay 运营原路退，这里只登记、不动订单和钱（TDD-多收付款通知接收 §4.2）。对不上订单的也登记。
     * 任何回执都会让对方不再重发，所以没登记成一律不回执：通知服务没装回 503，写库失败照抛。
     */
    private Ack paymentException(JsonNode fact, String sha) {
        String type = fact.path("eventType").asString(), exceptionNo = fact.path("exceptionNo").asString(),
                kind = fact.path("kind").asString();
        boolean valid = BIZ_TYPES.contains(fact.path("bizType").asString()) && !exceptionNo.isBlank()
                && fact.path("eventId").asString().equals(type + "|" + exceptionNo + "|1")
                && (OrdPaymentExceptionNotice.LATE.equals(kind) || OrdPaymentExceptionNotice.DUPLICATE.equals(kind))
                && text(fact, "payOrderNo") != null && text(fact, "paymentNo") != null && text(fact, "currency") != null
                && fact.path("amountMinor").asLong() > 0 && fact.path("detectedAt").isNumber();
        if (valid && EXCEPTION_CLOSED_EVENT.equals(type)) {
            String result = fact.path("result").asString();
            valid = fact.path("closedAt").isNumber()
                    && (OrdPaymentExceptionNotice.IGNORED.equals(result)
                    || OrdPaymentExceptionNotice.RETURNED.equals(result) && text(fact, "refundNo") != null);
        }
        if (!valid) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        if (paymentExceptions == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "payment exception notices not wired");
        }
        boolean closed = EXCEPTION_CLOSED_EVENT.equals(type);
        boolean recorded = paymentExceptions.record(new PaymentExceptionNotices.Notice(exceptionNo, kind,
                text(fact, "storeNo"), fact.path("bizType").asString(), text(fact, "bizNo"), text(fact, "payOrderNo"),
                text(fact, "paymentNo"), fact.path("amountMinor").asLong(), text(fact, "currency"),
                fact.path("detectedAt").asLong(), closed ? text(fact, "result") : null,
                closed ? text(fact, "refundNo") : null, closed ? fact.path("closedAt").asLong() : null));
        return new Ack(fact.path("eventId").asString(), sha, recorded ? "APPLIED" : "DUPLICATE", null);
    }

    /**
     * {@code PAYMENT_CLOSED}：只有门店销售单的终端收款尝试要它（回查确认已关后释放子单，与补偿任务同一结果）；
     * 商城单关单由订单自己的超时关单处理，送达即可（IGNORED）。
     */
    private Ack closed(JsonNode fact, String sha) {
        String eventId = fact.path("eventId").asString(), payOrderNo = fact.path("payOrderNo").asString(),
                orderNo = fact.path("outOrderNo").asString();
        if (!BIZ_TYPES.contains(fact.path("bizType").asString()) || payOrderNo.isBlank() || orderNo.isBlank()
                || !eventId.equals(CLOSED_EVENT + "|" + payOrderNo + "|1")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        }
        if (!terminalResult(fact, orderNo)) {
            return ignored(eventId, sha, orderNo, "closed event for a non-terminal order");
        }
        return terminalAck(eventId, sha, orderNo, () -> terminalPayments.closed(orderNo, eventId));
    }

    /**
     * {@code REFUND_SUCCEEDED}：终端发起的撤销 / 退款（契约 §4.3）交终端服务；收款码、付款链接、线上付款的退款落到门店订单，
     * 判过失败、后来才成功的也从这里补记。都对不上的（售后自己的退款单等）送达即可。
     */
    private Ack refunded(JsonNode fact, String sha) {
        String eventId = fact.path("eventId").asString(), payOrderNo = fact.path("payOrderNo").asString(),
                orderNo = fact.path("outOrderNo").asString(), refundNo = fact.path("refundNo").asString();
        long refund = fact.path("refundMinor").asLong(), total = fact.path("refundedMinorTotal").asLong();
        if (!BIZ_TYPES.contains(fact.path("bizType").asString()) || payOrderNo.isBlank() || orderNo.isBlank()
                || refundNo.isBlank() || refund <= 0 || total < refund
                || !eventId.equals(REFUND_EVENT + "|" + refundNo + "|1")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        }
        if (!terminalResult(fact, orderNo)) {
            // 订单改造 C8：收款码、付款链接的原路退（统一退款发起）；挂在门店订单上的才落帐，其余送达即可。
            // 「＋收款」（BIZ_COLLECT）带订单号挂进子单的同样落帐（TDD-扫码付款与退款统一 AS-2）；没挂单的找不到收款行
            String bizType = fact.path("bizType").asString();
            if (settlements != null) {
                var at = ai.neargo.shop.trade.payment.OrderPaymentTimes.utc(
                        fact.path("refundedAt").isNumber() ? fact.path("refundedAt").asLong() : null,
                        java.time.Clock.systemUTC());
                String operator = text(fact, "operator");
                boolean recorded = STORE_ORDER.equals(bizType) || BIZ_COLLECT.equals(bizType)
                        ? settlements.recordCollectionRefund(payOrderNo, refundNo, refund, at, operator)
                        : settlements.recordOnlineRefund(payOrderNo, refundNo, refund, at, operator);
                if (recorded) {
                    return new Ack(eventId, sha, "APPLIED", null);
                }
            }
            return ignored(eventId, sha, orderNo, "refund event for a non-terminal order");
        }
        if (terminalPayments == null) return ignored(eventId, sha, orderNo, "refund event for a non-terminal order");
        var facts = new StoreTerminalPaymentResultPort.RefundFacts(payOrderNo, refundNo, refund, total,
                text(fact, "currency"), text(fact, "kind"),
                fact.path("refundedAt").isNumber() ? fact.path("refundedAt").asLong() : null, text(fact, "operator"));
        return terminalAck(eventId, sha, orderNo, () -> terminalPayments.refunded(orderNo, eventId, facts));
    }

    /**
     * 终端收款的结果：业务类型是 {@code STORE_ORDER}（28 号 AS2：不再收 {@code MALL_ORDER} 的终端结果），入口看收款尝试行的
     * {@code entry}（订单领域 C5）；查不到尝试行时按终端尝试号前缀，交终端服务回答
     */
    private boolean terminalResult(JsonNode fact, String orderNo) {
        if (terminalPayments == null || !STORE_ORDER.equals(fact.path("bizType").asString())) return false;
        var entry = attempts == null ? Optional.<String>empty() : attempts.entryOf(orderNo);
        return entry.map(ai.neargo.shop.trade.service.CollectionEntry.TERMINAL::contains)
                .orElseGet(() -> orderNo.startsWith(StoreTerminalPaymentResultPort.ATTEMPT_PREFIX));
    }

    private Ack succeeded(JsonNode fact, String raw) {
        String eventId = fact.path("eventId").asString(), payOrderNo = fact.path("payOrderNo").asString(),
                orderNo = fact.path("outOrderNo").asString();
        long paid = fact.path("paidMinor").asLong();
        String bizType = fact.path("bizType").asString();
        if (!BIZ_TYPES.contains(bizType)
                || payOrderNo.isBlank() || orderNo.isBlank() || paid <= 0
                || !eventId.equals(EVENT_TYPE + "|" + payOrderNo + "|2")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        }
        String sha = sha256(raw);
        // 门店销售单的指定终端收款：outOrderNo 是尝试号，不是订单号。必须在查 ord_order 之前分流 ——
        // 查不到订单会回 IGNORED（200），near-pay 就不再重推，这笔钱只能靠补偿任务捞回（TDD-门店销售单指定终端收款 §1）
        if (terminalResult(fact, orderNo)) {
            return terminal(eventId, sha, orderNo, paidFacts(fact));
        }
        if (STORE_ORDER.equals(bizType)) return storeOrderCollection(fact, eventId, sha, payOrderNo, paid);
        // 订单改造 C7：线上单统一后业务类型是 PAY_GROUP（调用方单号 = 合并支付单号），与商城单同一条路；
        // V3：餐饮先付旧口径 FOOD_CHECK 也一样（调用方单号同样是合并支付单号，回查同是按「订单号 + 下单人」）。
        // 付清后核心发 StoreOrderPaid（caller=FOOD），餐饮据此受理批次、下厨房。
        // 「＋收款」的成功事实走 MERCHANT_COLLECTION，这里送达即可
        if (!PaymentPort.MALL_ORDER.equals(bizType) && !PAY_GROUP.equals(bizType)
                && !PaymentPort.FOOD_CHECK.equals(bizType)) {
            return ignored(eventId, sha, orderNo, bizType + " result not routed here");
        }
        OrdOrder order = orderOf(orderNo);
        if (order == null) return ignored(eventId, sha, orderNo, "order not found");
        if (OrdOrder.PAID.equals(order.getStatus())) {
            // 餐饮点餐 M9 步骤 7c：店员已当面收齐、合并支付单带当面收款标记 —— 这笔线上付款是第二笔，记晚到、自动原路退
            if (collectedAtCounter(order)) {
                return latePayment(eventId, sha, orderNo, payOrderNo, bizType, paid, order);
            }
            return new Ack(eventId, sha, "DUPLICATE", null);
        }
        if (!OrdOrder.WAIT_PAY.equals(order.getStatus())) {
            if (settlements != null && (OrdOrder.CANCELLED.equals(order.getStatus())
                    || OrdOrder.CLOSED.equals(order.getStatus()))) {
                return latePayment(eventId, sha, orderNo, payOrderNo, bizType, paid, order);
            }
            // 钱收到了但订单已不待付（已付后重复到账等）：送达即可，留给人工核对与原路退款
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
        // 上面读到待付之后，店员可能刚好当面收齐：markPaid 见到已付就不再动，这笔要当第二笔退回去，否则顾客付了两次
        OrdOrder settled = orderOf(orderNo);
        if (settled != null && collectedAtCounter(settled)) {
            return latePayment(eventId, sha, orderNo, payOrderNo, bizType, paid, settled);
        }
        return new Ack(eventId, sha, "APPLIED", null);
    }

    private OrdOrder orderOf(String orderNo) {
        return DataScopeContext.executeWithoutScope(() -> orders.selectOne(
                Wrappers.<OrdOrder>lambdaQuery().eq(OrdOrder::getPayGroupNo, orderNo)));
    }

    /** 付清这张单的是店员当面收的钱，不是线上付款 */
    private boolean collectedAtCounter(OrdOrder order) {
        return settlements != null && order.getPayTradeNo() != null
                && order.getPayTradeNo().startsWith(StoreOrderSettlementService.COUNTER_TRADE_PREFIX);
    }

    /**
     * 订单改造 C7 / G4：线上单关了以后才付成功。回查确认是这张支付单、金额一致，记成晚到（LATE），由
     * {@code LateCollectionReturnJob} 自动原路退回；回查不符让 near-pay 稍后再推。
     */
    private Ack latePayment(String eventId, String sha, String orderNo, String payOrderNo, String bizType, long paid,
                            OrdOrder order) {
        SettlePort.PaymentReceipt receipt;
        try {
            receipt = settle.successPayment(orderNo);
        } catch (RuntimeException unavailable) {
            log.warn("[order-payment-result] 回查 near-pay 失败 order={} cause={}", orderNo, unavailable.toString());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "payment query unavailable");
        }
        if (receipt == null || !"SUCCESS".equals(receipt.status()) || !payOrderNo.equals(receipt.outTradeNo())
                || !Objects.equals(receipt.amountMinor(), paid)) {
            log.warn("[order-payment-result] 晚到付款推送与回查不符 order={} payOrder={} paid={} receipt={}",
                    orderNo, payOrderNo, paid, receipt);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "payment result not confirmed");
        }
        String currency = receipt.currency() != null ? receipt.currency() : order.getCurrency();
        boolean recorded = settlements.recordLateOnline(orderNo, payOrderNo, bizType, paid, currency,
                receipt.payChannel());
        return recorded ? new Ack(eventId, sha, "APPLIED", null)
                : ignored(eventId, sha, orderNo, "late payment already recorded");
    }

    /**
     * 门店订单收款（订单改造 C2）：出码、付款链接建的支付单，{@code bizNo} 是门店订单号。按支付单号回查 near-pay，
     * 回查的业务类型、实收与推送一致才交 {@code attachCollection}（同一支付单只入一次）。挂不上（订单不在本店、已取消、
     * 币别不符…）由落帐服务记异常，这里回 IGNORED 不再重推。
     */
    private Ack storeOrderCollection(JsonNode fact, String eventId, String sha, String payOrderNo, long paid) {
        String storeNo = fact.path("storeNo").asString(), bizNo = fact.path("bizNo").asString();
        if (storeNo.isBlank() || bizNo.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "payment result rejected");
        }
        if (collections == null || settlements == null) {
            return ignored(eventId, sha, bizNo, "store order collections not wired");
        }
        Optional<PaidCollectionPort.PaidCollection> confirmed;
        try {
            confirmed = collections.paid(storeNo, payOrderNo, STORE_ORDER);
        } catch (RuntimeException unavailable) {
            log.warn("[order-payment-result] 门店订单收款回查失败 payOrder={} cause={}", payOrderNo, unavailable.toString());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "payment query unavailable");
        }
        if (confirmed.isEmpty() || confirmed.get().paidMinor() != paid || !bizNo.equals(confirmed.get().bizNo())) {
            log.warn("[order-payment-result] 门店订单收款推送与回查不符 payOrder={} bizNo={} paid={} confirmed={}",
                    payOrderNo, bizNo, paid, confirmed.orElse(null));
            throw new ResponseStatusException(HttpStatus.CONFLICT, "payment result not confirmed");
        }
        boolean attached = settlements.attachCollection(confirmed.get());
        // 没挂上（已由对账补入等）也写：同一支付单只有一条，钱是真到了
        if (receipts != null) receipts.record(confirmed.get());
        return attached ? new Ack(eventId, sha, "APPLIED", null)
                : ignored(eventId, sha, bizNo, "collection already attached or no matching store order");
    }

    /** 交易域回查并入账；支付服务不可达回 503 让 near-pay 重试，其余结果都回 200（重试无意义） */
    private Ack terminal(String eventId, String sha, String attemptNo, StoreTerminalPaymentResultPort.PaidFacts pushed) {
        return terminalAck(eventId, sha, attemptNo, () -> terminalPayments.apply(attemptNo, eventId, pushed));
    }

    private Ack terminalAck(String eventId, String sha, String attemptNo,
                            java.util.function.Supplier<StoreTerminalPaymentResultPort.Outcome> call) {
        StoreTerminalPaymentResultPort.Outcome outcome;
        try {
            outcome = call.get();
        } catch (RuntimeException unavailable) {
            log.warn("[order-payment-result] 终端收款回查失败 attempt={} cause={}", attemptNo, unavailable.toString());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "payment query unavailable");
        }
        return switch (outcome) {
            case APPLIED -> new Ack(eventId, sha, "APPLIED", null);
            case DUPLICATE -> new Ack(eventId, sha, "DUPLICATE", null);
            // 推送说已付 / 已关 / 已退、回查还没跟上：让 near-pay 稍后再推
            case PENDING -> throw new ResponseStatusException(HttpStatus.CONFLICT, "payment result not confirmed");
            case EXCEPTION, IGNORED -> ignored(eventId, sha, attemptNo, "terminal payment " + outcome);
        };
    }

    /** 三端契约 §3.1 的 P3 字段（都可选）；交易域只在回查没给时才用 */
    private static StoreTerminalPaymentResultPort.PaidFacts paidFacts(JsonNode fact) {
        JsonNode card = fact.path("card");
        return new StoreTerminalPaymentResultPort.PaidFacts(text(fact, "terminalNo"), text(fact, "authCode"),
                text(card, "brand"), text(card, "last4"), text(card, "entryMode"), text(fact, "channelTradeNo"),
                fact.path("succeededAt").isNumber() ? fact.path("succeededAt").asLong() : null,
                text(fact, "paymentMethod"), text(fact, "payEntry"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.path(field);
        return v.isString() && !v.asString().isBlank() ? v.asString() : null;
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
