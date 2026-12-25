package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.port.InternalCallerCredentials;
import ai.neargo.shop.pay.client.port.RemotePaymentPort;
import ai.neargo.shop.spi.pay.PaymentPort;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** near-pay 收单接口的调用方码与凭据：调用方码按业务类型定（MALL / FOOD），凭据取 shop.pay.internal-caller-credentials。 */
final class AcquiringCallers {

    private static final Logger log = LoggerFactory.getLogger(AcquiringCallers.class);

    private AcquiringCallers() {
    }

    static String appOf(String bizType) {
        return RemotePaymentPort.appOf(bizType);
    }

    /** 与退款、调用方头同一种取法，见 {@link InternalCallerCredentials} */
    static String credential(Map<String, String> credentials, String app) {
        return InternalCallerCredentials.require(credentials, app);
    }

    static boolean configured(Map<String, String> credentials, String app) {
        return InternalCallerCredentials.find(credentials, app).isPresent();
    }

    /**
     * 只有订单号、不知道是商城单还是行业单时按这个次序找：先商城单，再行业单。行业单的调用方没配凭据就不找 ——
     * 没凭据建不出那种单。
     */
    static List<String> lookupTypes(Map<String, String> credentials, String industryBizType) {
        return Stream.of(PaymentPort.MALL_ORDER, industryBizType).distinct()
                .filter(t -> PaymentPort.MALL_ORDER.equals(t) || configured(credentials, appOf(t))).toList();
    }

    /** near-pay 的业务拒绝。没登记的码一律 {@code PAY_CHANNEL_UNAVAILABLE}，原码进日志 */
    static BizException rejected(String action, String orderNo, String code) {
        log.warn("[acquiring] near-pay 拒绝 {} order={} code={}", action, orderNo, code);
        return BizException.of(Stream.of(ErrorCode.values()).filter(c -> c.name().equals(code)).findFirst()
                .orElse(ErrorCode.PAY_CHANNEL_UNAVAILABLE));
    }
}
