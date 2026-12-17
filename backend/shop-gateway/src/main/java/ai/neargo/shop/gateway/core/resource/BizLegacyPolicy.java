package ai.neargo.shop.gateway.core.resource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;

/** 双判期间的不可变旧策略。只解析框架已有的权限语法，不执行文件或数据库中的 SpEL。 */
public final class BizLegacyPolicy {
    private BizLegacyPolicy() {}

    private record Key(String method, String pattern, String handler) {}
    private static final String STORE_PREFIX = "@perm.memberOfSelectedStore(#store) and ";
    private static final Map<Key, PermRule> RULES = load();

    /** MVC 模板、HTTP 方法和处理器必须同时匹配，别名不能借用另一路由的权限。 */
    public static Optional<PermRule> find(String method, String pattern, String handler) {
        return Optional.ofNullable(RULES.get(new Key(method, pattern, handler)));
    }

    private static Map<Key, PermRule> load() {
        try {
            var resource = new ClassPathResource("gateway/biz-p0-legacy.tsv");
            Map<Key, PermRule> result = new HashMap<>();
            for (String line : resource.getContentAsString(StandardCharsets.UTF_8).lines().toList()) {
                String[] fields = line.split("\t", -1);
                String expr = fields[3];
                if (expr.startsWith(STORE_PREFIX)) expr = expr.substring(STORE_PREFIX.length());
                var rule = PermRuleParser.parse(expr, PermRuleParser.BIZ_METHODS).orElseThrow();
                var key = new Key(fields[0], fields[1], fields[2]);
                if (result.putIfAbsent(key, rule) != null) throw new IllegalStateException("重复的商家策略 " + key);
            }
            return Map.copyOf(result);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
