package ai.neargo.shop.payclient;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.AcquiringOrderApi;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PaymentInternalApi;
import ai.neargo.shop.paybridge.PaymentCollectionProperties;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import ai.neargo.shop.trade.service.CollectionEntry;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 与 nearpay 约定的字符串、路径、字段都在 {@code contract/near-pay-contract.json}；nearpay 仓库有同一份清单和对应的测试
 * （{@code pay-svc} 的 {@code AiShopContractTest}）。这里测 ai-shop 发的、认的都在清单里；改约定先改清单，两边一起改。
 */
class NearPayContractTest {

    static final JsonNode CONTRACT = read();

    @Test
    void valuesWeSend() {
        assertThat(keys(CONTRACT.get("presentAs")))
                .containsExactlyInAnyOrder(CollectionEntry.QR, CollectionEntry.LINK, CollectionEntry.STANDEE);
        assertThat(list(CONTRACT.get("terminalMethods")))
                .containsExactlyInAnyOrder(StoreTerminalPaymentPort.CARD, StoreTerminalPaymentPort.WALLET_QR);
        var events = source("shop-gateway/src/main/java/ai/neargo/shop/paybridge/impl/OrderPaymentResultServiceImpl.java");
        for (String type : list(CONTRACT.get("bizTypes"))) {
            if ("FOOD_CHECK".equals(type)) assertThat(ai.neargo.shop.spi.pay.PaymentPort.FOOD_CHECK).isEqualTo(type);
            else assertThat(events).as(type).containsPattern("\"" + type + "\"|\\b" + type + "\\b");
        }
    }

    @Test
    void eventsWeSubscribeToAndRead() {
        assertThat(new PaymentCollectionProperties.Mq().getRoutingKeys())
                .containsExactlyInAnyOrderElementsOf(list(CONTRACT.get("routingKeys")));
        Set<String> known = new LinkedHashSet<>(List.of("brand", "last4", "entryMode"));
        CONTRACT.get("eventFields").forEach(f -> known.addAll(list(f)));
        var m = Pattern.compile("(?:\\.path\\(|text\\(\\w+, )\"(\\w+)\"")
                .matcher(source("shop-gateway/src/main/java/ai/neargo/shop/paybridge/impl/OrderPaymentResultServiceImpl.java"));
        Set<String> read = new LinkedHashSet<>();
        while (m.find()) read.add(m.group(1));
        assertThat(read).isNotEmpty();
        assertThat(known).as("事件里读了清单没有的字段").containsAll(read);
    }

    @Test
    void rejectionsWeUnderstand() {
        CONTRACT.get("rejectCodes").properties().forEach(e ->
                assertThat(ErrorCode.valueOf(e.getKey()).code()).as(e.getKey()).isEqualTo(e.getValue().asInt()));
        assertThat(PayRefusals.REASONS.keySet()).containsExactlyInAnyOrderElementsOf(list(CONTRACT.get("refundReasons")));
    }

    /** 路径、我们发的字段、我们读的字段都与清单逐个相同 */
    @Test
    void endpointsAndFields() {
        Map<String, java.lang.reflect.Method> ours = new HashMap<>();
        for (Class<?> api : List.of(AcquiringOrderApi.class, PaymentInternalApi.class, PayBizInternalApi.class)) {
            for (var method : api.getDeclaredMethods()) {
                var post = method.getAnnotation(PostExchange.class);
                if (post != null) ours.put("POST " + (post.value().isEmpty() ? post.url() : post.value()), method);
            }
        }
        CONTRACT.get("endpoints").properties().forEach(e -> {
            var method = ours.get(e.getKey());
            assertThat(method).as(e.getKey()).isNotNull();
            Class<?> body = Arrays.stream(method.getParameters()).filter(p -> p.isAnnotationPresent(RequestBody.class))
                    .findFirst().orElseThrow().getType();
            Class<?> view = (Class<?>) ((ParameterizedType) method.getGenericReturnType()).getActualTypeArguments()[0];
            assertThat(fields(body)).as("请求 " + e.getKey())
                    .containsExactlyInAnyOrderElementsOf(list(e.getValue().get("request")));
            assertThat(fields(view)).as("应答 " + e.getKey())
                    .containsExactlyInAnyOrderElementsOf(list(e.getValue().get("response")));
        });
    }

    private static List<String> fields(Class<?> record) {
        return Arrays.stream(record.getRecordComponents())
                .filter(c -> !c.getAccessor().isAnnotationPresent(JsonIgnore.class)).map(RecordComponent::getName).toList();
    }

    private static List<String> list(JsonNode array) {
        List<String> out = new java.util.ArrayList<>();
        array.forEach(v -> out.add(v.asString()));
        return out;
    }

    private static List<String> keys(JsonNode object) {
        return object.properties().stream().map(Map.Entry::getKey).toList();
    }

    private static String source(String path) {
        try {
            return Files.readString(Path.of("..").resolve(path));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static JsonNode read() {
        try (var in = NearPayContractTest.class.getResourceAsStream("/contract/near-pay-contract.json")) {
            return JsonMapper.builder().build().readTree(in);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
