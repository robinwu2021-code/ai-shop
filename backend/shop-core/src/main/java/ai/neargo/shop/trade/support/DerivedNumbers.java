package ai.neargo.shop.trade.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 由来源算出来的编号：同样的来源永远得到同一个号，重复提交靠库里的唯一键挡住，不用另建防重表。
 * 前缀两位加摘要前 30 位，正好占满 {@code varchar(32)}。
 */
public final class DerivedNumbers {

    private DerivedNumbers() {
    }

    /** 订单行号 {@code ord_item.line_no}；{@code lineKey} 在这张订单里唯一即可。 */
    public static String line(String storeOrderNo, String lineKey) {
        return of("LN", storeOrderNo + "|" + lineKey);
    }

    /** 待交付单元号 {@code ord_fulfillment_unit.unit_no}：这一行的第几份。 */
    public static String deliveryUnit(String lineNo, int ordinal) {
        return of("FU", lineNo + "|" + ordinal);
    }

    public static String of(String prefix, String source) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            return prefix + HexFormat.of().formatHex(digest).substring(0, 30);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
