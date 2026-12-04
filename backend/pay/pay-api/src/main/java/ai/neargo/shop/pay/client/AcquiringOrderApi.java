package ai.neargo.shop.pay.client;

import ai.neargo.shop.spi.pay.InternalHeaders;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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

    /** 支付单归属：平台商户号（PM…）与门店号（ST…） */
    record Owner(String merchantNo, String storeNo) { }

    record CreateOrder(String bizType, String bizNo, String outOrderNo, Owner owner, long amountMinor,
                       String currency, String subject, long expireAt) { }

    /** {@code platformProduct} 精确指定产品（如 {@code NEWEBPAY_CARD_ONETIME}），不用 payMethod 映射 */
    record StartOrder(String bizType, String payOrderNo, Owner owner, String platformProduct) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record OrderView(String payOrderNo, String bizType, String bizNo, String outOrderNo, Owner owner,
                     String status, long amountMinor, String currency, long paidMinor, List<AttemptView> attempts) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record AttemptView(String paymentNo, String outTradeNo, String payChannel, String status,
                       long amountMinor, String currency, String dispatchStatus) { }

    /**
     * {@code dispatchStatus}：ACCEPTED / REJECTED / UNKNOWN / CLAIMED。
     * 蓝新的 {@code payParams}：{@code instructionType=FORM_POST}、{@code action}、{@code fieldsJson}、可选 {@code expiresAt}。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record StartView(OrderView order, AttemptView attempt, String dispatchStatus, Map<String, String> payParams) { }
}
