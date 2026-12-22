package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 付款后允许跳回的来源（{@code shop.food.h5.return-origins}），按协议、主机、端口精确比。
 * 只收 https；本机 localhost 可用 http。清单为空时，带跳回地址的一律拒。
 */
public final class ReturnOrigins {
    private final Set<String> allowed;

    private ReturnOrigins(Set<String> allowed) {
        this.allowed = allowed;
    }

    /** 配置写错（带路径、非 https、解析不了）直接抛，让应用起不来，而不是静默少一个来源。 */
    public static ReturnOrigins of(Collection<String> configured) {
        return new ReturnOrigins(configured.stream().map(String::trim).filter(s -> !s.isEmpty())
                .map(ReturnOrigins::configuredOrigin).collect(Collectors.toUnmodifiableSet()));
    }

    /** 地址不在清单里时抛 10400；空地址表示不跳回。 */
    public void require(String returnUrl) {
        if (returnUrl == null) return;
        String origin = origin(returnUrl);
        if (origin == null || !allowed.contains(origin)) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static String configuredOrigin(String value) {
        String origin = origin(value);
        URI uri = origin == null ? null : URI.create(value);
        if (uri == null || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("shop.food.h5.return-origins 只能写来源，例如 https://h5.example.com：" + value);
        }
        return origin;
    }

    private static String origin(String value) {
        final URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException invalid) {
            return null;
        }
        if (uri.getScheme() == null || uri.getHost() == null || uri.getRawUserInfo() != null) return null;
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        boolean https = "https".equals(scheme);
        if (!https && !("http".equals(scheme) && "localhost".equals(host))) return null;
        int port = uri.getPort() == -1 ? (https ? 443 : 80) : uri.getPort();
        return scheme + "://" + host + ":" + port;
    }
}
