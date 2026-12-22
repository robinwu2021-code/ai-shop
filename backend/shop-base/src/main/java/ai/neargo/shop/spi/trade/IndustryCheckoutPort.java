package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import java.util.List;
import java.util.Map;

/** Original source-owned checkout; amounts, routes and payer facts are always resolved by their real owners. */
public interface IndustryCheckoutPort {
    record PayCommand(Identity identity, String orderNo, String quoteNo, PricingSourceRef source,
            String confirmationDigest, String payChannel, String returnUrl) {
        public PayCommand(Identity identity, String orderNo, String quoteNo, PricingSourceRef source,
                String confirmationDigest, String payChannel) {
            this(identity, orderNo, quoteNo, source, confirmationDigest, payChannel, null);
        }
    }
    /** @param name 支付方式展示名；老版本宿主不给 */
    record ChannelVO(String payChannel, boolean available, String reason, String name) {
        public ChannelVO(String payChannel, boolean available, String reason) {
            this(payChannel, available, reason, null);
        }
    }
    record PaymentVO(String outTradeNo, String payChannel, String status, Map<String, Object> payParams,
            String paramsExpiresAt) {
        public PaymentVO { payParams = payParams == null ? Map.of() : Map.copyOf(payParams); }
    }
    record View(String orderNo, String subOrderNo, String quoteNo, long sourceVersion, String sourceHash,
            String economicsHash, String confirmationDigest, String orderStatus, String currency, long amountMinor,
            Long payDeadlineAt, List<ChannelVO> channels, PaymentVO payment, boolean readyToAccept) {
        public View { channels = List.copyOf(channels); }
    }
    View get(Identity identity, String orderNo);
    View pay(PayCommand command);
    View queryPayment(Identity identity, String orderNo);
    View finalizeCheckout(Identity identity, String orderNo);
    /** 顾客自己下的先付单由店员当面收清，且库存已确认给它；线上付的、没收清的、库存没确认的都是 false */
    default boolean counterPaidReady(Identity identity, String orderNo) { return false; }
}
