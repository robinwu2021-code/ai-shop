package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.payclient.nearpay.NearPayClients;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * 商城声明的 near-pay 内部接口，必须在 near-pay 的接口清单里（零售-支付已删接口清查.md）。
 *
 * <p>near-pay 2026-12 删掉了整个权益接口，商城这边编译、单测都绿，直到报价在现场回 10404 才发现。清单
 * {@code contract/near-pay-internal-api.txt} 由 {@code scripts/gen-near-pay-internal-api.py} 从 near-pay 的代码生成，
 * near-pay 改了接口就重新生成；标 {@code RETIRED} 的（路径还在、一律回「已下线」）也算没有。
 *
 * <p>已知没有、又暂时不改的，写在 {@code contract/near-pay-internal-api-gone.txt} 里并注明原因。
 */
class NearPayInternalApiContractTest {

    /** 不走声明式客户端、自己拼请求的：{@code NearPayStoreSyncConsumer.PATH} */
    private static final String STORE_SYNC = "POST /internal/pay/v2/store-projections/sync";

    @Test
    @DisplayName("★★★ 商城声明的内部支付接口，near-pay 都有；没有的要先登记原因")
    void everyDeclaredCallExistsInNearPay() {
        Set<String> unknown = new TreeSet<>(declared());
        unknown.removeAll(live());
        unknown.removeAll(Set.copyOf(lines("near-pay-internal-api-gone.txt")));
        assertThat(unknown).as("near-pay 没有这些接口，调到就是 10404 或 410。先查谁会走到：会走到的改掉，走不到的登记原因")
                .isEmpty();
    }

    @Test
    @DisplayName("★★ 登记表只留真的没有、商城又还声明着的")
    void theGoneListHasNoStaleRows() {
        Set<String> stale = new TreeSet<>(lines("near-pay-internal-api-gone.txt"));
        var declared = declared();
        var live = live();
        stale.removeIf(row -> declared.contains(row) && !live.contains(row));
        assertThat(stale).as("商城已经不声明、或 near-pay 又有了：从登记表里删掉").isEmpty();
    }

    /** 清单里在用的（不含已下线） */
    private static Set<String> live() {
        return lines("near-pay-internal-api.txt").stream().filter(row -> !row.endsWith(" RETIRED"))
                .collect(Collectors.toSet());
    }

    private static Set<String> declared() {
        Set<String> calls = new TreeSet<>(Set.of(STORE_SYNC));
        Arrays.stream(NearPayClients.class.getDeclaredMethods()).filter(m -> m.isAnnotationPresent(Bean.class))
                .map(Method::getReturnType).filter(Class::isInterface)
                .flatMap(api -> Arrays.stream(api.getMethods()))
                .map(NearPayInternalApiContractTest::call)
                .filter(call -> call != null && call.contains(" /internal/pay/")).forEach(calls::add);
        assertThat(calls).as("认不出声明式客户端了，先改本测试").hasSizeGreaterThan(50);
        return calls;
    }

    private static String call(Method method) {
        var exchange = AnnotatedElementUtils.findMergedAnnotation(method, HttpExchange.class);
        if (exchange == null) return null;
        var type = AnnotatedElementUtils.findMergedAnnotation(method.getDeclaringClass(), HttpExchange.class);
        String path = (type == null ? "" : type.url()) + exchange.url();
        return exchange.method() + " " + path.replaceAll("\\{[^}]*}", "{}");
    }

    private static List<String> lines(String file) {
        try (var in = new ClassPathResource("contract/" + file).getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip).filter(row -> !row.isEmpty() && !row.startsWith("#")).toList();
        } catch (IOException e) {
            throw new IllegalStateException(file, e);
        }
    }
}
