package ai.neargo.shop.pay.client.port;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 凭据表（{@code shop.pay.internal-caller-credentials}）按调用方码取凭据，全应用只有这一种取法：各写各的时
 * 收款不分大小写、退款只认大写，键写成小写就收得进、退不出。
 */
public final class InternalCallerCredentials {

    private InternalCallerCredentials() {
    }

    /**
     * 键不区分大小写与分隔符：环境变量经宽松绑定后键会变形（{@code MALL} 变 {@code mall}）。
     * 有写法完全一致的先用它，结果不随 Map 的次序变。空白等于没配。
     */
    public static Optional<String> find(Map<String, String> credentials, String app) {
        String want = norm(app);
        Stream<String> alike = credentials.entrySet().stream()
                .filter(e -> norm(e.getKey()).equals(want)).map(Map.Entry::getValue);
        return Stream.concat(Stream.ofNullable(credentials.get(app)), alike)
                .filter(v -> v != null && !v.isBlank()).findFirst();
    }

    /** 没配直接报错、不发请求：near-pay 关闭开放模式后会按凭据拒绝，早报比 401 好查 */
    public static String require(Map<String, String> credentials, String app) {
        return find(credentials, app)
                .orElseThrow(() -> new IllegalStateException("PAY_INTERNAL_CALLER_NOT_CONFIGURED: " + app));
    }

    private static String norm(String k) {
        return k == null ? "" : k.toLowerCase(Locale.ROOT).replaceAll("[-_.]", "");
    }
}
