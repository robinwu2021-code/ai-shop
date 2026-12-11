package ai.neargo.shop.spi.settle;

import java.time.Instant;
import java.util.Optional;

/**
 * 门店销售单的指定终端收款（TDD-门店销售单指定终端收款）：在支付服务建一张只派给某台终端的支付单，并按支付单号回查。
 *
 * <p>一次尝试一张支付单：{@code attemptNo} 即支付服务的 outOrderNo，{@code subOrderNo} 即 bizNo。
 * 不负责发起渠道：终端刷卡时由支付服务自己开卡片尝试。
 */
public interface StoreTerminalPaymentPort {

    /** 建单；支付服务业务拒绝时 {@link Created#rejectCode()} 非空、{@link Created#payment()} 为空 */
    Created create(Create request);

    /** 查原单：有支付单号按它查，否则按尝试号（outOrderNo）查；查不到为空 */
    Optional<Payment> query(String entityNo, String storeNo, String payOrderNo, String attemptNo);

    /**
     * 关单（未付才关，支付服务关前先向渠道补查）。返回关单后的原单：CLOSED 已关，SUCCEEDED 其实已付，
     * {@link Payment#missing()} 支付服务查无此单（建单没到达）；结果不明（支付服务还在补查）为空。
     * 支付服务的业务拒绝抛 {@code BizException}，不认识的拒绝码一律 {@code PAY_CHANNEL_UNAVAILABLE}。
     */
    Optional<Payment> close(String entityNo, String storeNo, String payOrderNo, String attemptNo);

    record Create(String attemptNo, String subOrderNo, String entityNo, String storeNo, String terminalNo,
                  long amountMinor, String currency, String subject, Instant expireAt) { }

    record Created(Payment payment, String rejectCode) { }

    /**
     * 支付服务的原单事实。{@code status}：PENDING 未付、SUCCEEDED 已付（含之后的部分/全额退款）、CLOSED 已关单、
     * NOT_FOUND 查无此单（只出现在关单结果里）。{@code channelTradeNo} 取成功那笔尝试的交易号，未付为空。
     */
    record Payment(String payOrderNo, String outOrderNo, String bizNo, String storeNo, String status,
                   long amountMinor, long paidMinor, String currency, String payChannel, String channelTradeNo) {

        public static final String NOT_FOUND = "NOT_FOUND";

        /** 关单时支付服务查无此单 */
        public static Payment notFound(String payOrderNo, String attemptNo) {
            return new Payment(payOrderNo, attemptNo, null, null, NOT_FOUND, 0, 0, null, null, null);
        }

        public boolean paid() {
            return "SUCCEEDED".equals(status);
        }

        public boolean missing() {
            return NOT_FOUND.equals(status);
        }
    }
}
