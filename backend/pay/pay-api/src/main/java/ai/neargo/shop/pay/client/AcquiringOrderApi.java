package ai.neargo.shop.pay.client;

import ai.neargo.shop.spi.pay.InternalHeaders;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.service.annotation.PostExchange;

/**
 * near-pay 收单库新链路的支付单接口（TDD-订单支付改走near-pay收单v2）。
 *
 * <p>建单按 {@code app + bizType + outOrderNo} 幂等；发起时有未决且未过期的尝试会返回同一笔尝试。
 * 业务拒绝走信封 {@link PortResult#errorCode()}，HTTP 层错误按不确定处理。退款不在这里：
 * {@code /internal/pay/v1/refunds} 已由 {@link PaymentInternalApi#requestRefund} 覆盖。
 */
public interface AcquiringOrderApi {

    String ORDERS = "/internal/pay/v2/payments";
    String ORDER_START = ORDERS + "/start";
    String ORDER_QUERY = ORDERS + "/query";
    /** 关单（near-pay G-4）：未付才关，关前先向渠道补查；已关 / 已付返回原单 */
    String ORDER_CLOSE = ORDERS + "/close";

    @PostExchange(ORDERS)
    PortResult<OrderView> create(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                 @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                 @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                 @RequestBody CreateOrder cmd);

    @PostExchange(ORDER_START)
    PortResult<StartView> start(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                @RequestBody StartOrder cmd);

    @PostExchange(ORDER_QUERY)
    PortResult<OrderView> query(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                @RequestBody OrderQuery query);

    @PostExchange(ORDER_CLOSE)
    PortResult<OrderView> close(@RequestHeader(PaymentInternalPaths.CALLER) String caller,
                                @RequestHeader(PaymentInternalPaths.CREDENTIAL) String credential,
                                @RequestHeader(InternalHeaders.CALL_SOURCE) String source,
                                @RequestBody CloseOrder cmd);

    /** 关单：{@code payOrderNo} 与 {@code outOrderNo} 二选一；owner 给了就核对，不给按支付单上的归属。空字段不发。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CloseOrder(String bizType, String payOrderNo, String outOrderNo, Owner owner) { }

    /**
     * 查单：{@code payOrderNo} 与 {@code outOrderNo}（业务订单号，near-pay G6）二选一；按 outOrderNo 查时 owner 可空，
     * 给了就核对。空字段不发。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record OrderQuery(String bizType, String payOrderNo, String outOrderNo, Owner owner, Boolean refresh) {
        public OrderQuery(String bizType, String payOrderNo, String outOrderNo, Owner owner) {
            this(bizType, payOrderNo, outOrderNo, owner, null);
        }
    }

    /** 支付单归属：平台商户号（PM…）与门店号（ST…） */
    record Owner(String merchantNo, String storeNo) { }

    /**
     * {@code terminalNo}：指定同店终端收款（TDD-门店销售单指定终端收款）；near-pay 校验终端属 owner 的门店并只派给它。
     * 不指定时为空且不发，报文与原来一致。
     * {@code operatorNo}：门店操作人员工号（mch_account_no，06 号契约 §6.2），near-pay 写进支付单；为空不发。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    /**
     * {@code terminalMethod}（06 号契约 §7.9）：{@code CARD} / {@code WALLET_QR}，空 = CARD，只能与 {@code terminalNo} 同用；
     * 计入 near-pay 建单摘要（同一 outOrderNo 换方式回 70084），门店没开通钱包回 70045。
     */
    record CreateOrder(String bizType, String bizNo, String outOrderNo, Owner owner, long amountMinor,
                       String currency, String subject, long expireAt, String terminalNo, String operatorNo,
                       String terminalMethod) {

        public CreateOrder(String bizType, String bizNo, String outOrderNo, Owner owner, long amountMinor,
                           String currency, String subject, long expireAt, String terminalNo, String operatorNo) {
            this(bizType, bizNo, outOrderNo, owner, amountMinor, currency, subject, expireAt, terminalNo, operatorNo,
                    null);
        }

        public CreateOrder(String bizType, String bizNo, String outOrderNo, Owner owner, long amountMinor,
                           String currency, String subject, long expireAt, String terminalNo) {
            this(bizType, bizNo, outOrderNo, owner, amountMinor, currency, subject, expireAt, terminalNo, null, null);
        }

        public CreateOrder(String bizType, String bizNo, String outOrderNo, Owner owner, long amountMinor,
                           String currency, String subject, long expireAt) {
            this(bizType, bizNo, outOrderNo, owner, amountMinor, currency, subject, expireAt, null, null, null);
        }
    }

    /** {@code platformProduct} 精确指定产品（如 {@code NEWEBPAY_CARD_ONETIME}），不用 payMethod 映射 */
    record StartOrder(String bizType, String payOrderNo, Owner owner, String platformProduct) { }

    /**
     * {@code platformProduct}：已采纳那笔尝试的产品码，没有就取最近一笔（near-pay G7）。
     * P3 刷卡（三端契约 §3、§4.1）的卡资料、授权码、付款时间、已退累计都是<b>可选</b>：near-pay 查单补上之前为空，
     * 调用方退回用结果推送里的值并标记来源。
     * <p>{@code channelTradeNo} 是顶层的渠道交易号（蓝新 TradeNo）；{@code attempts[].outTradeNo} 是 near-pay 发给渠道的
     * 请求号，<b>不是</b>渠道交易号（契约 §3.2）。{@code terminalNo} 是原单指定终端，调用方据此核对。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrderView(String payOrderNo, String bizType, String bizNo, String outOrderNo, Owner owner,
                     String status, long amountMinor, String currency, long paidMinor, List<AttemptView> attempts,
                     String platformProduct, String authCode, CardView card, Long paidAt, Long refundedMinor,
                     String channelTradeNo, String terminalNo, String paymentMethod, String terminalMethod) {

        /** 没带 {@code terminalMethod}（06 号契约 §7.9 之前的查单） */
        public OrderView(String payOrderNo, String bizType, String bizNo, String outOrderNo, Owner owner,
                         String status, long amountMinor, String currency, long paidMinor, List<AttemptView> attempts,
                         String platformProduct, String authCode, CardView card, Long paidAt, Long refundedMinor,
                         String channelTradeNo, String terminalNo, String paymentMethod) {
            this(payOrderNo, bizType, bizNo, outOrderNo, owner, status, amountMinor, currency, paidMinor, attempts,
                    platformProduct, authCode, card, paidAt, refundedMinor, channelTradeNo, terminalNo, paymentMethod,
                    null);
        }

        /** 没带 {@code paymentMethod}（06 号契约 §7.3：CARD / APPLE_PAY / GOOGLE_PAY / CARD_WEB，付款成功后才有） */
        public OrderView(String payOrderNo, String bizType, String bizNo, String outOrderNo, Owner owner,
                         String status, long amountMinor, String currency, long paidMinor, List<AttemptView> attempts,
                         String platformProduct, String authCode, CardView card, Long paidAt, Long refundedMinor,
                         String channelTradeNo, String terminalNo) {
            this(payOrderNo, bizType, bizNo, outOrderNo, owner, status, amountMinor, currency, paidMinor, attempts,
                    platformProduct, authCode, card, paidAt, refundedMinor, channelTradeNo, terminalNo, null, null);
        }

        public OrderView(String payOrderNo, String bizType, String bizNo, String outOrderNo, Owner owner,
                         String status, long amountMinor, String currency, long paidMinor, List<AttemptView> attempts,
                         String platformProduct) {
            this(payOrderNo, bizType, bizNo, outOrderNo, owner, status, amountMinor, currency, paidMinor, attempts,
                    platformProduct, null, null, null, null, null, null, null, null);
        }

        /** 契约修订（Pocket {@code 6d071a76}）前的 P3 查单报文：没有顶层 {@code channelTradeNo}、{@code terminalNo} */
        public OrderView(String payOrderNo, String bizType, String bizNo, String outOrderNo, Owner owner,
                         String status, long amountMinor, String currency, long paidMinor, List<AttemptView> attempts,
                         String platformProduct, String authCode, CardView card, Long paidAt, Long refundedMinor) {
            this(payOrderNo, bizType, bizNo, outOrderNo, owner, status, amountMinor, currency, paidMinor, attempts,
                    platformProduct, authCode, card, paidAt, refundedMinor, null, null);
        }
    }

    /** 卡资料（契约 §1.1）：卡组织、末四位、进卡方式；不含 BIN 与卡号 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record CardView(String brand, String last4, String entryMode) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AttemptView(String paymentNo, String outTradeNo, String payChannel, String status,
                       long amountMinor, String currency, String dispatchStatus, String platformProduct) { }

    /**
     * {@code dispatchStatus}：ACCEPTED / REJECTED / UNKNOWN / CLAIMED。
     * 蓝新的 {@code payParams}：{@code instructionType=FORM_POST}、{@code action}、{@code fieldsJson}、可选 {@code expiresAt}。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record StartView(OrderView order, AttemptView attempt, String dispatchStatus, Map<String, String> payParams) { }
}
