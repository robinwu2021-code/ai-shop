package ai.neargo.shop.commercebridge;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.commerce.starter.security.CommerceRoutePolicy;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 零售商户端「方法合规」：每个新写法与它的旧写法是同一个接口（TDD-零售接口方法合规 AC1–AC3、AC6、AC7）。
 *
 * <p>对照表 {@code retail-method-pairs.tsv} 里一行一对。两个写法经网关映射表改写后落到同一个处理方法的，
 * 准入与权限天然相同；落到两个处理方法的，逐项核对门店准入、{@code @PreAuthorize}、弃用标记。
 * 不起容器：处理方法从类上的注解读，准入直接问 {@link CommerceRoutePolicy}。
 */
class RetailMethodPairsTest {

    record Pair(String oldMethod, String oldPath, String newMethod, String newPath, String sample, String admission) {
        String label() { return oldMethod + " " + oldPath + " → " + newMethod + " " + newPath; }
    }

    /** 一个真实的处理方法：方法、路径模板、{@code params} 条件。 */
    record Handler(String verb, String pattern, List<String> params, Method method) {
        String key() { return verb + " " + pattern.replaceAll("\\{[^}]+}", "{}"); }
        String name() { return method.getDeclaringClass().getSimpleName() + "#" + method.getName(); }
    }

    private static final CommerceRoutePolicy POLICY = new CommerceRoutePolicy(ShopStoreMemberRoutes.ALL);
    private static final List<Pair> PAIRS = pairs();
    private static final Map<String, String[]> ALIASES = aliases();
    private static final List<Handler> HANDLERS = handlers("ai/neargo/shop/**/Biz*Controller");

    static List<Pair> pairs() {
        try {
            return new ClassPathResource("retail-method-pairs.tsv").getContentAsString(StandardCharsets.UTF_8).lines()
                    .filter(l -> !l.isBlank() && !l.startsWith("#")).map(l -> l.split("\t"))
                    .map(c -> new Pair(c[0], c[1], c[2], c[3], c[4], c[5])).toList();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** 映射表：{@code 方法 固定路径} → {现有端点方法, 现有端点模板}。 */
    private static Map<String, String[]> aliases() {
        try {
            Map<String, String[]> out = new HashMap<>();
            for (String line : new ClassPathResource("gateway/biz-noid-aliases.tsv")
                    .getContentAsString(StandardCharsets.UTF_8).lines().toList()) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] c = line.split("\t");
                out.put(c[0] + " " + c[1], new String[] {c.length > 3 ? c[3] : c[0], c[2]});
            }
            return out;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** B 端控制器的处理方法。按类文件找、不按组件扫描：组件扫描会按 {@code @Profile("api")} 把它们全部跳过。 */
    static List<Handler> handlers(String classes) {
        var resolver = new PathMatchingResourcePatternResolver();
        var metadata = new CachingMetadataReaderFactory(resolver);
        List<Handler> out = new ArrayList<>();
        try {
            for (var file : resolver.getResources("classpath*:" + classes + ".class")) {
                var reader = metadata.getMetadataReader(file);
                if (!reader.getAnnotationMetadata().hasAnnotation(RestController.class.getName())) continue;
                Class<?> type = Class.forName(reader.getClassMetadata().getClassName());
                var prefix = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
                String[] roots = prefix == null || prefix.path().length == 0 ? new String[] {""} : prefix.path();
                for (Method m : type.getDeclaredMethods()) {
                    var mapping = AnnotatedElementUtils.findMergedAnnotation(m, RequestMapping.class);
                    if (mapping == null) continue;
                    for (String root : roots) for (String path : mapping.path()) for (var verb : mapping.method()) {
                        out.add(new Handler(verb.name(), root + path, Arrays.asList(mapping.params()), m));
                    }
                }
            }
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
        assertThat(out).as("一个 B 端处理方法都没扫到").hasSizeGreaterThan(500);
        return out;
    }

    /** 端上的一个写法落到哪个处理方法：先按映射表改写，再按方法、路径、{@code model} 分流条件找。 */
    private static Handler land(String verb, String address) {
        String[] parts = address.split("\\?", 2);
        boolean unified = parts.length > 1 && parts[1].equals("model=unified");
        String[] alias = ALIASES.get(verb + " " + parts[0]);
        String key = (alias == null ? verb + " " + parts[0] : alias[0] + " " + alias[1]).replaceAll("\\{[^}]+}", "{}");
        var found = HANDLERS.stream().filter(h -> h.key().equals(key))
                .filter(h -> h.params().contains("model=unified") == unified).toList();
        assertThat(found).as(verb + " " + address + " 应该正好有一个处理方法").hasSize(1);
        return found.getFirst();
    }

    private static CommerceRoutePolicy.Route admission(Handler h) {
        return POLICY.match(h.verb(), h.pattern().replaceAll("\\{[^}]+}", "ID0000000000000001"));
    }

    private static String permission(Handler h) {
        var own = AnnotatedElementUtils.findMergedAnnotation(h.method(), PreAuthorize.class);
        if (own == null) own = AnnotatedElementUtils.findMergedAnnotation(h.method().getDeclaringClass(), PreAuthorize.class);
        return own == null ? "" : own.value();
    }

    @Test
    @DisplayName("★★★ 对照表的每一对，新旧写法都真的有处理方法；一共 42 对")
    void every_new_form_is_served() {
        assertThat(PAIRS).hasSize(42);
        for (Pair p : PAIRS) {
            land(p.oldMethod(), p.oldPath());
            land(p.newMethod(), p.newPath());
            assertThat(p.newMethod()).as(p.label() + "：新写法只有 GET 与 POST").isIn("GET", "POST");
            assertThat(p.newPath()).as(p.label() + "：新地址不带路径参数、不靠查询串分流").doesNotContain("{", "?");
        }
        assertThat(PAIRS.stream().map(p -> p.newMethod() + " " + p.newPath()).distinct()).hasSize(PAIRS.size());
    }

    @Test
    @DisplayName("★★★ 新写法的门店准入与旧写法相同 —— 漏登记一条就是 70006，多放一条就是放行错误")
    void admission_is_the_same_on_both_forms() {
        List<String> different = new ArrayList<>();
        for (Pair p : PAIRS) {
            Handler before = land(p.oldMethod(), p.oldPath()), after = land(p.newMethod(), p.newPath());
            if (before.method().equals(after.method())) continue;
            var was = admission(before);
            var now = admission(after);
            // 管理空间的几条靠「X-Chain-No 也算选了范围」放行，那张表同样按路径写
            boolean scopeWas = POLICY.allowsAccountRecovery(was, before.verb(), before.pattern(), "S1", "S2");
            boolean scopeNow = POLICY.allowsAccountRecovery(now, after.verb(), after.pattern(), "S1", "S2");
            boolean same = was.equals(now) && scopeWas == scopeNow;
            if ("OLD_DENIED".equals(p.admission())) {
                // 旧写法本来就没登记：必须真的是这样，新写法也真的能过，否则这个标记就是过期的
                if (was.lane() != CommerceRoutePolicy.Lane.DENY || now.lane() == CommerceRoutePolicy.Lane.DENY) {
                    different.add(p.label() + " 标了 OLD_DENIED，实际旧 " + was + "，新 " + now);
                }
            } else if (!same) {
                different.add(p.label() + "：旧 " + was + "，新 " + now);
            }
        }
        assertThat(different).isEmpty();
    }

    @Test
    @DisplayName("★★★ 新写法的权限表达式与旧写法逐字相同")
    void permission_is_the_same_on_both_forms() {
        for (Pair p : PAIRS) {
            Handler before = land(p.oldMethod(), p.oldPath()), after = land(p.newMethod(), p.newPath());
            // 空 = 登录即可（通知设置：改的永远是自己这家店的），同样要求两边一致
            assertThat(permission(after)).as(p.label()).isEqualTo(permission(before));
        }
    }

    @Test
    @DisplayName("★★ 旧处理方法标了 @Deprecated 并写明替代地址；新处理方法没有标")
    void old_handlers_are_deprecated_and_name_the_replacement() throws IOException {
        String sources;
        try (Stream<Path> files = Files.walk(Path.of("..").toRealPath())) {
            sources = String.join("\n", files.filter(f -> f.toString().contains("/src/main/java/")
                    && f.getFileName().toString().matches("Biz.*Controller\\.java")).map(f -> {
                        try {
                            return Files.readString(f);
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }).toList());
        }
        int separate = 0;
        for (Pair p : PAIRS) {
            Handler before = land(p.oldMethod(), p.oldPath()), after = land(p.newMethod(), p.newPath());
            if (before.method().equals(after.method())) continue;
            separate++;
            assertThat(before.method().isAnnotationPresent(Deprecated.class)).as(before.name() + " 应标 @Deprecated").isTrue();
            assertThat(after.method().isAnnotationPresent(Deprecated.class)).as(after.name() + " 不应标 @Deprecated").isFalse();
            assertThat(sources).as(before.name() + " 的注释要写明替代地址")
                    .contains("@deprecated 用 {@code " + p.newMethod() + " " + p.newPath());
        }
        // 30 对各有两个处理方法；其余 12 对新旧写法经映射表落到同一个处理方法
        assertThat(separate).isEqualTo(30);
    }
}
