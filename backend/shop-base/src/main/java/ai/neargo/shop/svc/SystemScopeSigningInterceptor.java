package ai.neargo.shop.svc;

import ai.neargo.shop.food.scope.FoodScopeBodyScanner;
import ai.neargo.shop.food.scope.FoodScopeCredentials;

import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Set;

/**
 * 后台进程之间的出站签名：只给点名的 POST 路径签 SYSTEM 范围凭证（{@link FoodScopeCredentials#HEADER}），
 * 其余路径、方法或带查询串的请求直接抛错，不发出去。
 *
 * <p>密钥没配或太短时签名抛错，请求同样不发出。带登录身份的调用不走这里 —— 那要按当前人的主体、门店签。
 */
public final class SystemScopeSigningInterceptor implements ClientHttpRequestInterceptor {
    private final byte[] key;
    private final Clock clock;
    private final Set<String> routes;

    /**
     * @param configuredKey 签名密钥的配置原值
     * @param routes 允许签名的完整路径，逐条点名
     */
    public SystemScopeSigningInterceptor(String configuredKey, Clock clock, Set<String> routes) {
        this.key = FoodScopeCredentials.key(configuredKey);
        this.clock = clock;
        this.routes = Set.copyOf(routes);
    }

    @Override
    public ClientHttpResponse intercept(
            HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String path = request.getURI().getRawPath();
        if (!"POST".equals(request.getMethod().name())
                || request.getURI().getRawQuery() != null
                || !routes.contains(path))
            throw new IllegalStateException("Unexpected scope-signed route");
        var claims =
                new FoodScopeCredentials.Claims(
                        FoodScopeCredentials.Realm.SYSTEM,
                        null,
                        List.of(),
                        null,
                        clock.instant().getEpochSecond() + FoodScopeCredentials.TTL_SECONDS,
                        FoodScopeCredentials.digest("POST", path, body));
        FoodScopeCredentials.requireBodyMatches(claims, FoodScopeBodyScanner.scan(body));
        request.getHeaders()
                .set(FoodScopeCredentials.HEADER, FoodScopeCredentials.sign(claims, key));
        return execution.execute(request, body);
    }
}
