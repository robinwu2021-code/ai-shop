package ai.neargo.shop.realtime;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 登记表 {@code realtime-registry.json} 的只读视图（TDD-实时通知模块SSE §2.3）：
 * 端代码、业务代码、路由矩阵、允许的目标与个数上限都只在那一个文件里声明。
 */
public final class RealtimeRegistry {

    /** 端代码的登记 */
    public record ClientSpec(String code, String entry, boolean device, String deviceType) { }

    /** MESSAGE 载荷的一个字段：字符串上限或列表上限 */
    public record FieldSpec(String name, int max, boolean required, boolean list) { }

    /** 业务代码的登记 */
    public record BizSpec(String code, DeliveryClass deliveryClass, String source, Set<String> clients,
                          Set<String> targets, String defaultTarget, int ttlSeconds, List<FieldSpec> payload) {
        public boolean anySource() {
            return "*".equals(source);
        }
    }

    public static final String ENTRY_BIZ = "BIZ";
    public static final String ENTRY_MP = "MP";

    private static final RealtimeRegistry STANDARD = load("/realtime-registry.json");

    private final Map<String, ClientSpec> clients;
    private final Map<String, BizSpec> bizCodes;
    private final Map<String, Integer> targetLimits;

    private RealtimeRegistry(Map<String, ClientSpec> clients, Map<String, BizSpec> bizCodes,
                             Map<String, Integer> targetLimits) {
        this.clients = Map.copyOf(clients);
        this.bizCodes = Map.copyOf(bizCodes);
        this.targetLimits = Map.copyOf(targetLimits);
    }

    public static RealtimeRegistry standard() {
        return STANDARD;
    }

    public Optional<BizSpec> biz(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(bizCodes.get(code));
    }

    public Optional<ClientSpec> client(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(clients.get(code));
    }

    public Set<String> clientCodes() {
        return clients.keySet();
    }

    public Set<String> bizCodes() {
        return bizCodes.keySet();
    }

    /** 某个端代码那一列：矩阵里允许它收的业务 */
    public Set<String> bizCodesFor(String clientCode) {
        Set<String> out = new LinkedHashSet<>();
        bizCodes.values().stream().filter(b -> b.clients().contains(clientCode)).forEach(b -> out.add(b.code()));
        return out;
    }

    /** 目标值个数上限；不认识的目标代码为 -1 */
    public int targetLimit(String kind) {
        return kind == null ? -1 : targetLimits.getOrDefault(kind, -1);
    }

    static RealtimeRegistry load(String resource) {
        try (InputStream in = RealtimeRegistry.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("missing " + resource);
            JsonNode root = JsonMapper.builder().build().readTree(in);
            Map<String, ClientSpec> clients = new LinkedHashMap<>();
            for (var e : root.path("clients").properties()) {
                JsonNode c = e.getValue();
                clients.put(e.getKey(), new ClientSpec(e.getKey(), c.path("entry").asString(),
                        c.path("device").asBoolean(), c.path("deviceType").asString(null)));
            }
            Map<String, BizSpec> biz = new LinkedHashMap<>();
            for (var e : root.path("bizCodes").properties()) {
                JsonNode b = e.getValue();
                List<FieldSpec> payload = new java.util.ArrayList<>();
                for (var f : b.path("payload").properties()) {
                    JsonNode p = f.getValue();
                    payload.add(new FieldSpec(f.getKey(), p.path("max").asInt(), p.path("required").asBoolean(),
                            p.path("list").asBoolean()));
                }
                biz.put(e.getKey(), new BizSpec(e.getKey(), DeliveryClass.valueOf(b.path("class").asString()),
                        b.path("source").asString(), strings(b.path("clients")), strings(b.path("targets")),
                        b.path("defaultTarget").asString(null), b.path("ttlSeconds").asInt(600),
                        List.copyOf(payload)));
            }
            Map<String, Integer> limits = new LinkedHashMap<>();
            for (var e : root.path("targetLimits").properties()) limits.put(e.getKey(), e.getValue().asInt());
            return new RealtimeRegistry(clients, biz, limits);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Set<String> strings(JsonNode array) {
        Set<String> out = new LinkedHashSet<>();
        array.forEach(n -> out.add(n.asString()));
        return Set.copyOf(out);
    }
}
