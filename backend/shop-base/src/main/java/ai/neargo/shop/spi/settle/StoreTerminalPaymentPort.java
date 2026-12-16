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
     * 同 {@link #query}；{@code refresh} 为 true 时支付服务先向渠道补查未付单的未决尝试（扫码篇 AS-5，补偿对账用）。
     * 不支持补查的实现按普通查询处理。
     */
    default Optional<Payment> query(String entityNo, String storeNo, String payOrderNo, String attemptNo, boolean refresh) {
        return query(entityNo, storeNo, payOrderNo, attemptNo);
    }

    /**
     * 关单（未付才关，支付服务关前先向渠道补查）。返回关单后的原单：CLOSED 已关，SUCCEEDED 其实已付，
     * {@link Payment#missing()} 支付服务查无此单（建单没到达）；结果不明（支付服务还在补查）为空。
     * 支付服务的业务拒绝抛 {@code BizException}，不认识的拒绝码一律 {@code PAY_CHANNEL_UNAVAILABLE}。
     */
    Optional<Payment> close(String entityNo, String storeNo, String payOrderNo, String attemptNo);

    /**
     * @param operatorNo 操作人员工号（mch_account_no，06 号契约 §6.2、§6.6），带给支付服务写进支付单
     * @param method 收款方式（06 号契约 §7.2）：{@link #CARD} P3 刷卡、{@link #WALLET_QR} 钱包扫码（near-pay H5 收银台）
     */
    record Create(String attemptNo, String subOrderNo, String entityNo, String storeNo, String terminalNo,
                  long amountMinor, String currency, String subject, Instant expireAt, String operatorNo,
                  String method) {
        public Create(String attemptNo, String subOrderNo, String entityNo, String storeNo, String terminalNo,
                      long amountMinor, String currency, String subject, Instant expireAt, String operatorNo) {
            this(attemptNo, subOrderNo, entityNo, storeNo, terminalNo, amountMinor, currency, subject, expireAt,
                    operatorNo, CARD);
        }
    }
    /** 收款方式：P3 刷卡（缺省） */
    String CARD = "CARD";
    /** 收款方式：钱包扫码（Apple Pay / Google Pay / 网页输卡号，06 号契约 §7） */
    String WALLET_QR = "WALLET_QR";

    record Created(Payment payment, String rejectCode) { }

    /** 卡资料（三端契约 §1.1）：{@code brand} VISA/MASTERCARD/JCB/UNIONPAY/AMEX/OTHER，{@code entryMode} CHIP/CONTACTLESS/SWIPE/MANUAL */
    record Card(String brand, String last4, String entryMode) { }

    /**
     * 支付服务的原单事实。{@code status}：PENDING 未付、SUCCEEDED 已付（含之后的部分/全额退款）、CLOSED 已关单、
     * NOT_FOUND 查无此单（只出现在关单结果里）。{@code channelTradeNo} 取成功那笔尝试的交易号，未付为空。
     * {@code orderStatus} 是支付服务原单状态原文（区分 SUCCEEDED / PARTIALLY_REFUNDED / REFUNDED）；
     * {@code authCode / card / paidAt / refundedMinor} 是 P3 刷卡的可选字段，支付服务查单还没返回时为空。
     */
    record Payment(String payOrderNo, String outOrderNo, String bizNo, String storeNo, String status,
                   long amountMinor, long paidMinor, String currency, String payChannel, String channelTradeNo,
                   String orderStatus, String authCode, Card card, Long paidAt, Long refundedMinor,
                   String terminalNo, String paymentMethod) {
        /** 支付服务没给实际付款方式时（06 号契约 §7.3 之前的查单） */
        public Payment(String payOrderNo, String outOrderNo, String bizNo, String storeNo, String status,
                       long amountMinor, long paidMinor, String currency, String payChannel, String channelTradeNo,
                       String orderStatus, String authCode, Card card, Long paidAt, Long refundedMinor,
                       String terminalNo) {
            this(payOrderNo, outOrderNo, bizNo, storeNo, status, amountMinor, paidMinor, currency, payChannel,
                    channelTradeNo, orderStatus, authCode, card, paidAt, refundedMinor, terminalNo, null);
        }

        public static final String NOT_FOUND = "NOT_FOUND";

        /** 支付服务还没返回卡资料等 P3 字段时（{@code orderStatus} 取映射后的 {@code status}） */
        public Payment(String payOrderNo, String outOrderNo, String bizNo, String storeNo, String status,
                       long amountMinor, long paidMinor, String currency, String payChannel, String channelTradeNo) {
            this(payOrderNo, outOrderNo, bizNo, storeNo, status, amountMinor, paidMinor, currency, payChannel,
                    channelTradeNo, status, null, null, null, null, null, null);
        }

        /** 查单没带终端号时 */
        public Payment(String payOrderNo, String outOrderNo, String bizNo, String storeNo, String status,
                       long amountMinor, long paidMinor, String currency, String payChannel, String channelTradeNo,
                       String orderStatus, String authCode, Card card, Long paidAt, Long refundedMinor) {
            this(payOrderNo, outOrderNo, bizNo, storeNo, status, amountMinor, paidMinor, currency, payChannel,
                    channelTradeNo, orderStatus, authCode, card, paidAt, refundedMinor, null, null);
        }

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
