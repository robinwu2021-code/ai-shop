package ai.neargo.shop.spi.pay;

import java.util.Set;

/**
 * near-pay 事件里的付款方式 {@code paymentMethod}（扫码篇 AS-4）：取值与 near-pay {@code PaymentMethodNames} 一致 ——
 * 渠道声明的标准付款方式，外加网页刷卡 {@code CARD_WEB}（与终端刷卡 {@code CARD} 区分）。
 * 不认识的值不落库（视图按空处理），由 {@link #known} 判。
 */
public final class PaymentMethods {

    public static final String CARD = "CARD";
    public static final String CARD_WEB = "CARD_WEB";
    public static final String APPLE_PAY = "APPLE_PAY";
    public static final String GOOGLE_PAY = "GOOGLE_PAY";
    public static final String SAMSUNG_PAY = "SAMSUNG_PAY";
    public static final String LINE_PAY = "LINE_PAY";
    public static final String TWQR = "TWQR";
    public static final String JKO_WALLET = "JKO_WALLET";
    public static final String ICASH_PAY = "ICASH_PAY";
    public static final String PI_WALLET = "PI_WALLET";
    public static final String PAYBY = "PAYBY";
    public static final String WECHAT_PAY = "WECHAT_PAY";
    public static final String ALIPAY = "ALIPAY";

    /** 用本店储值余额付；不经 near-pay，所以不在 {@link #ALL} 里 */
    public static final String STORED_VALUE = "STORED_VALUE";

    public static final Set<String> ALL = Set.of(CARD, CARD_WEB, APPLE_PAY, GOOGLE_PAY, SAMSUNG_PAY, LINE_PAY, TWQR,
            JKO_WALLET, ICASH_PAY, PI_WALLET, PAYBY, WECHAT_PAY, ALIPAY);

    private PaymentMethods() {
    }

    public static boolean known(String method) {
        return method != null && (ALL.contains(method) || STORED_VALUE.equals(method));
    }
}
