package ai.neargo.shop.spi.notify;

import ai.neargo.shop.common.PhoneRegions;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 短信路由表 {@code shop.sms.routes}：{@code 区号=渠道}，逗号分隔，最长前缀优先；没配的区号不发。
 * 例：{@code +886=mitake,+86=ali}。见 TDD-短信按号码区号路由。
 */
public final class SmsRoutes {

    public static final String PROPERTY = "shop.sms.routes";
    public static final Set<String> CHANNELS = Set.of("mitake", "ali", "stub");

    private final Map<String, String> routes;

    private SmsRoutes(Map<String, String> routes) {
        this.routes = routes;
    }

    public static SmsRoutes parse(String config) {
        var parsed = new LinkedHashMap<String, String>();
        if (config != null) {
            for (String entry : config.split(",")) {
                if (entry.isBlank()) {
                    continue;
                }
                String[] kv = entry.trim().split("=", 2);
                if (kv.length != 2 || !kv[0].trim().matches("\\+[0-9]{1,4}") || !CHANNELS.contains(kv[1].trim())) {
                    throw new IllegalArgumentException(PROPERTY + " 条目不合法（应为 +区号=mitake|ali|stub）：" + entry.trim());
                }
                if (parsed.put(kv[0].trim(), kv[1].trim()) != null) {
                    throw new IllegalArgumentException(PROPERTY + " 区号重复：" + kv[0].trim());
                }
            }
        }
        return new SmsRoutes(Map.copyOf(parsed));
    }

    /** 这个号码按路由表该走哪个渠道；号码认不出或区号没配都是空 */
    public Optional<String> channelOf(String phone) {
        return PhoneRegions.e164(phone).flatMap(e164 -> routes.keySet().stream()
                .filter(e164::startsWith)
                .max(Comparator.comparingInt(String::length))
                .map(routes::get));
    }

    /** 按区号排好的路由条目（运营端只读展示用） */
    public List<Map.Entry<String, String>> entries() {
        return routes.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList();
    }

    public Set<String> channels() {
        return Set.copyOf(routes.values());
    }
}
