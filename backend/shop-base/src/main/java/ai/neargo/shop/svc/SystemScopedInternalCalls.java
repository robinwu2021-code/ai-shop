package ai.neargo.shop.svc;

import ai.neargo.shop.food.scope.FoodScopeBodyScanner;
import ai.neargo.shop.food.scope.FoodScopeCredentials;

import org.springframework.http.ResponseEntity;

import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * 入站校验：服务令牌与 SYSTEM 范围凭证两道都过才执行操作，凭证绑住路径与请求体。
 *
 * <p>各业务的密钥不同，同一进程里会有多个实例。做成 Bean 时，注入点要用 {@code @Qualifier}，
 * 条件装配要写 Bean 名 —— 按类型会拿到别家的密钥。
 */
public final class SystemScopedInternalCalls {
    private final String token;
    private final List<byte[]> keys;
    private final Clock clock;

    /**
     * @param currentKey 当前密钥的配置原值
     * @param previousKey 轮换窗口里的旧密钥，可空
     */
    public SystemScopedInternalCalls(
            String token, String currentKey, String previousKey, Clock clock) {
        this.token = token;
        this.clock = clock;
        this.keys =
                Stream.of(currentKey, previousKey)
                        .map(FoodScopeCredentials::key)
                        .filter(Objects::nonNull)
                        .toList();
    }

    public ResponseEntity<?> invoke(
            String givenToken, String scope, String path, byte[] body, Supplier<?> operation) {
        try {
            return InternalServiceResponses.invoke(
                    token,
                    givenToken,
                    () -> {
                        var claims =
                                FoodScopeCredentials.verify(
                                        scope,
                                        keys,
                                        FoodScopeCredentials.digest("POST", path, body),
                                        clock.instant().getEpochSecond());
                        if (claims.realm() != FoodScopeCredentials.Realm.SYSTEM)
                            throw new FoodScopeCredentials.Rejected(
                                    403, "SYSTEM scope required");
                        FoodScopeCredentials.requireBodyMatches(
                                claims, FoodScopeBodyScanner.scan(body));
                        return operation.get();
                    });
        } catch (FoodScopeCredentials.Rejected failure) {
            return ResponseEntity.status(failure.status()).build();
        }
    }
}
