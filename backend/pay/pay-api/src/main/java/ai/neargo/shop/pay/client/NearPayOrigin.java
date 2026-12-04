package ai.neargo.shop.pay.client;

import java.net.URI;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 带用户令牌的转发器（{@link BizOnboardingForwarder}、{@code PayChannelAccountClaimForwarder}）对 near-pay 地址的要求
 * （TDD-主应用对接near-pay-v2 §2.3 D5）。
 *
 * <ul>
 *   <li>只能是纯 origin：没有用户信息、路径、查询串、片段；</li>
 *   <li>https 任何主机都可以；本机回环可以用 http；</li>
 *   <li>私网 IPv4 字面量（10/8、172.16/12、192.168/16）用 http 只在 {@code allowPrivateHttp} 打开时可以 ——
 *       明文会把商家会话令牌暴露在内网，开不开由部署决定（{@code shop.pay.forwarders.allow-private-http}，缺省关）。
 *       域名不解析，按公网对待。</li>
 * </ul>
 */
public final class NearPayOrigin {

    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "localhost", "[::1]");

    private NearPayOrigin() {}

    /** @return 去掉结尾斜杠的 origin；不合要求抛 {@link IllegalArgumentException} */
    public static String check(String origin, boolean allowPrivateHttp) {
        URI uri;
        try {
            uri = URI.create(origin);
        } catch (IllegalArgumentException bad) {
            throw new IllegalArgumentException("near-pay origin required");
        }
        String host = uri.getHost(), scheme = uri.getScheme();
        boolean http = "http".equals(scheme);
        if (host == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !(uri.getPath() == null || uri.getPath().isEmpty() || uri.getPath().equals("/"))
                || !("https".equals(scheme) || http && (LOOPBACK.contains(host) || allowPrivateHttp && privateIpv4(host))))
            throw new IllegalArgumentException("near-pay origin required");
        return uri.toString().replaceAll("/$", "");
    }

    /**
     * 每次调用现查地址（{@code ServiceLocator.baseUrlOf(PAY)}），与网关透传、门店同步同一来源。
     * 查不到时这一次调用失败（{@link IllegalStateException}），不影响启动。
     */
    public static Supplier<String> resolving(Supplier<Optional<String>> address, boolean allowPrivateHttp) {
        return () -> check(address.get().orElseThrow(() -> new IllegalStateException("near-pay address unavailable")),
                allowPrivateHttp);
    }

    /**
     * 转发前取这一次的地址。查不到或不合要求按「连不上」报（{@link java.io.IOException}），
     * 由转发入口照常回 502，不把配置问题变成 500 或 400。
     */
    public static String current(Supplier<String> origin) throws java.io.IOException {
        try {
            return origin.get();
        } catch (IllegalArgumentException | IllegalStateException unavailable) {
            throw new java.io.IOException("near-pay address unavailable: " + unavailable.getMessage());
        }
    }

    static boolean privateIpv4(String host) {
        String[] p = host.split("\\.");
        if (p.length != 4) return false;
        int[] o = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!p[i].matches("\\d{1,3}")) return false;
            o[i] = Integer.parseInt(p[i]);
            if (o[i] > 255) return false;
        }
        return o[0] == 10 || o[0] == 172 && o[1] >= 16 && o[1] <= 31 || o[0] == 192 && o[1] == 168;
    }
}
