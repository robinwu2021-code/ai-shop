package ai.neargo.shop.trade.payment;

import ai.neargo.shop.trade.payment.OrderPaymentCodes.Status;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 线下记账对外的取值与 {@code ord_payment} 里取值的互换，只在这里定义（TDD-收款事实与异常收款统一 §1.3、§1.5）。
 * 对外的词已装机的 App 与发票桥接都认，不能改成表里的词。两边相同的词（现金、其他）原样返回。
 */
public final class OfflineReceiptCodes {

    /** 对外的收款方式，入参校验用：现金、银行转账、店里自己的刷卡机、其他 */
    public static final String METHODS = "CASH|BANK_TRANSFER|EXTERNAL_POS|OTHER";

    private static final Map<String, String> SHOWN_STATUS = Map.of(
            Status.CONFIRMED, OfflineReceipt.RECORDED,
            Status.CANCELLED, OfflineReceipt.VOIDED,
            Status.REVERSED, OfflineReceipt.REFUNDED);
    private static final Map<String, String> SHOWN_METHOD = Map.of(
            "TRANSFER", "BANK_TRANSFER",
            "CARD", "EXTERNAL_POS");
    private static final Map<String, String> STORED_STATUS = inverse(SHOWN_STATUS);
    private static final Map<String, String> STORED_METHOD = inverse(SHOWN_METHOD);

    private OfflineReceiptCodes() {
    }

    public static String shownStatus(String stored) {
        return swap(SHOWN_STATUS, stored);
    }

    public static String storedStatus(String shown) {
        return swap(STORED_STATUS, shown);
    }

    public static String shownMethod(String stored) {
        return swap(SHOWN_METHOD, stored);
    }

    public static String storedMethod(String shown) {
        return swap(STORED_METHOD, shown);
    }

    private static String swap(Map<String, String> words, String word) {
        return word == null ? null : words.getOrDefault(word, word);
    }

    private static Map<String, String> inverse(Map<String, String> words) {
        return words.entrySet().stream().collect(Collectors.toUnmodifiableMap(Map.Entry::getValue, Map.Entry::getKey));
    }
}
