package ai.neargo.shop.trade.order.printing;

import java.util.TreeSet;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 列印事实快照的规范文本：键按字典序、紧凑写法 —— 与写入时算 {@code snapshot_hash} 的文本、以及打印中心
 * {@code PrintJsonCodec.freeze} 的口径一致。
 *
 * <p><b>读回必须先过一遍</b>（P3 review B7 / 事项 19）：交易库 {@code biz_print_fact.snapshot} 是 MySQL JSON 列，
 * 存进去后按它自己的格式返回（键按长度重排、冒号逗号后加空格），原样拿去和写入时的 hash 比一定对不上。
 * shop-core 只依赖 print-api，拿不到 print-core 的 {@code PrintJsonCodec}，这里按同一口径实现。
 */
public final class PrintSnapshotJson {

    private PrintSnapshotJson() {
    }

    public static String canonical(ObjectMapper json, String text) {
        return json.writeValueAsString(sorted(json, json.readTree(text)));
    }

    private static JsonNode sorted(ObjectMapper json, JsonNode node) {
        if (node.isObject()) {
            var out = json.createObjectNode();
            var keys = new TreeSet<String>();
            node.propertyNames().forEach(keys::add);
            keys.forEach(key -> out.set(key, sorted(json, node.get(key))));
            return out;
        }
        if (node.isArray()) {
            var out = json.createArrayNode();
            node.forEach(child -> out.add(sorted(json, child)));
            return out;
        }
        return node;
    }
}
