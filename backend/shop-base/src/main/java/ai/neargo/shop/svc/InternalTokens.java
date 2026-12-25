package ai.neargo.shop.svc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** 服务间令牌的常量时间比较。令牌从哪个头、哪项配置来，由调用方决定。 */
public final class InternalTokens {

    private InternalTokens() {
    }

    /** 期望值没配（空或空白）时一律不匹配：漏配不能变成放行。 */
    public static boolean matches(String expected, String given) {
        return expected != null
                && !expected.isBlank()
                && given != null
                && MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8),
                        given.getBytes(StandardCharsets.UTF_8));
    }
}
