package ai.neargo.shop.paybridge;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 发给 near-pay 的收款单号（outOrderNo，ADR-071 第 3 条）：前缀 + SHA-256(各段以 | 连接) 前 29 位十六进制，共 32 位。
 * 同一请求重放算出同一个号（near-pay 按它幂等），不同请求、不同单不同号。门店订单出码 / 付款链接用 {@link #STORE_ORDER}
 * （门店｜门店订单号｜请求键），「＋收款」用 {@link #BIZ_COLLECT}（门店｜请求键）。
 */
public final class CollectionNumbers {

    public static final String STORE_ORDER = "SOC", BIZ_COLLECT = "BZK";

    private CollectionNumbers() {
    }

    public static String of(String prefix, String... parts) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("|", parts).getBytes(StandardCharsets.UTF_8));
            return prefix + HexFormat.of().formatHex(h).substring(0, 29).toUpperCase(Locale.ROOT);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
