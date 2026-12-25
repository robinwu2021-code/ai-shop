package ai.neargo.shop.trade.payment;

import ai.neargo.shop.spi.pay.PaymentPort;

/**
 * 线上收款统一入口（订单改造 C7，调用链 §3.6）：商城、餐饮先付、美业顾客自助建 near-pay 支付单、关单都走这里。
 *
 * <p>开关 {@code shop.order.online-pay.unified}：
 * <ul>
 *   <li>{@code false}（默认，旧口径）：见 {@link PaymentPort#legacyBizType}；</li>
 *   <li>{@code true}：一律 {@code PAY_GROUP}（调用方单号是合并支付单号），事件发到 near-pay 的 STORE_ORDER 目的地。
 *       打开前 near-pay 要配好 {@code near-pay.results.destinations.STORE_ORDER.*}，否则投递记 BLOCKED。</li>
 * </ul>
 * 切换前建的单仍是旧业务类型：关单先按当前口径关，没有支付单再按旧口径关一次。
 */
public interface OnlinePaymentService {

    /** 线上单的业务类型 */
    String bizType(boolean industry);

    /**
     * 建支付单（幂等：同一调用方单号同内容重放）。支付服务没装、门店解析不出来时不建（返回 false），调用方照旧。
     *
     * @param payGroupNo 合并支付单号（= 核心订单号），作调用方单号与业务单号
     * @param storeNo    收款门店：跨店时取第一家
     * @param expireAt   支付截止（epoch 毫秒）；空 = 15 分钟后
     */
    boolean open(String payGroupNo, String storeNo, boolean industry, long amountMinor, String currency,
                 String subject, Long expireAt);

    /**
     * 订单关了，提交之后关掉 near-pay 的支付单（支付侧关前必查单，查到已付就不关；之后到账的按晚到付款自动退）。
     * 当前口径查不到支付单（切换前建的单）再按旧口径关一次。
     */
    void closeAfterCommit(String payGroupNo, boolean industry, String reason);

    /**
     * 现在就关掉支付单，不等提交（店员要先收部分款时用）；要调支付服务，不能放在事务里。
     *
     * @return 确定关掉了，或根本没有支付单；已付成、结果不明、支付服务没回都是 {@code false}
     */
    boolean closeNow(String payGroupNo, boolean industry, String reason);

    /**
     * 已付的线上单原路退一部分或全部（TDD-餐饮付款后退菜退款）。支付单按当前业务类型查，查不到再按切换前的旧类型，
     * 与关单同一口径；没装支付服务时返回 {@code null}。
     */
    PaymentPort.RefundHandle refund(boolean industry, String payOrderNo, long amountMinor, String outRefundNo,
                                    String operatorNo, String reason);

    /**
     * 线上异常付款原路退：晚到的退全额（订单改造 C7 / G4），多收的退多出的部分。外部退款号由调用方按支付单号算（重发幂等）。
     *
     * @param bizType 记在那一行上的业务类型；空 = 没记，一律当行业先付单按 {@link #refund} 找支付单。只有行业先付单会没记：
     *                多收的，以及店员已当面收齐后才补查到的晚到款
     */
    PaymentPort.RefundHandle refundLate(String bizType, String payOrderNo, long amountMinor, String outRefundNo,
                                        String operatorNo, String reason);
}
