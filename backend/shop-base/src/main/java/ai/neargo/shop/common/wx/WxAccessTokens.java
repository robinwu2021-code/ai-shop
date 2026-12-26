package ai.neargo.shop.common.wx;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/**
 * 微信小程序 access_token 的唯一来源。同一进程里，接口地址 + appid + 密钥都相同的通道拿到同一个
 * {@link WxAccessToken}；任何一项不同就是另一份，不混用。
 *
 * <p>自己不读配置、不看开关：哪个通道开着由各网关自己决定，没有通道来要就不会外呼。
 */
@Component
public class WxAccessTokens {

    private final Map<Account, WxAccessToken> tokens = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public WxAccessTokens() {
        this(System::currentTimeMillis);
    }

    WxAccessTokens(LongSupplier clock) {
        this.clock = clock;
    }

    public WxAccessToken of(String host, String appid, String secret) {
        Account account = new Account(host.replaceAll("/+$", ""), appid.trim(), secret.trim());
        return tokens.computeIfAbsent(account,
                a -> new WxAccessToken(a.host, a.appid, a.secret, clock));
    }

    private record Account(String host, String appid, String secret) {
        /** 默认的 toString 会带出密钥 */
        @Override
        public String toString() {
            return host + "#" + appid;
        }
    }
}
