package ai.neargo.shop.food.api.contract;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.classreading.CachingMetadataReaderFactory;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Pocket 在调的餐饮接口，入参与返回的形状锁住（TDD-餐饮点餐主链 §2 M0）。
 *
 * <p>主链要逐个模块换库、拆事务、换接口格式，而 Pocket 是唯一的调用方、又不在这个仓库里 ——
 * 改坏了这边的测试看不出来。这里把每个接口的路径参数、请求头、查询参数、请求体与返回的字段
 * 展开成文本，和 {@code pocket-contract-shape.txt} 逐字比。有意改契约（只加不减）时用
 * {@code -Dfood.contract.update=true} 重新生成，差异会出现在提交里给人看。
 *
 * <p>扫描面：字段名与类型。不含 JSON 序列化配置、校验注解与取值范围。
 */
class PocketContractShapeTest {
    private static final Path ENDPOINTS = Path.of("src/test/resources/contract/pocket-endpoints.txt");
    private static final Path SHAPE = Path.of("src/test/resources/contract/pocket-contract-shape.txt");

    @Test
    void endpointsPocketCallsKeepTheirShape() throws Exception {
        Map<String, Method> handlers = handlers();
        var actual = new ArrayList<String>();
        var missing = new ArrayList<String>();
        for (String endpoint : lines(ENDPOINTS)) {
            Method handler = handlers.get(key(endpoint));
            if (handler == null) {
                missing.add(endpoint);
                continue;
            }
            actual.add(endpoint);
            for (Parameter parameter : handler.getParameters()) {
                String input = input(parameter);
                if (input != null) {
                    actual.add("  " + input);
                }
            }
            actual.add("  -> " + shape(handler.getGenericReturnType(), Map.of(), new ArrayDeque<>()));
        }
        assertThat(missing).as("Pocket 在调的接口找不到处理方法：旧路径要留作弃用映射").isEmpty();
        if (Boolean.getBoolean("food.contract.update")) {
            Files.write(SHAPE, actual);
        }
        assertThat(String.join("\n", actual)).isEqualTo(String.join("\n", Files.readAllLines(SHAPE)));
    }

    private static Map<String, Method> handlers() throws IOException, ClassNotFoundException {
        // 控制器带 @Profile 与 @Conditional，组件扫描会把它们滤掉；这里直接读类文件。
        var readers = new CachingMetadataReaderFactory();
        Map<String, Method> handlers = new HashMap<>();
        for (var resource : new PathMatchingResourcePatternResolver()
                .getResources("classpath*:ai/neargo/shop/food/api/biz/*.class")) {
            Class<?> controller = Class.forName(readers.getMetadataReader(resource).getClassMetadata().getClassName());
            if (!controller.isAnnotationPresent(RestController.class)) {
                continue;
            }
            RequestMapping base = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
            String[] prefixes = base == null || base.path().length == 0 ? new String[] {""} : base.path();
            for (Method method : controller.getDeclaredMethods()) {
                RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) {
                    continue;
                }
                for (var verb : mapping.method()) {
                    for (String prefix : prefixes) {
                        for (String path : mapping.path()) {
                            handlers.put(key(verb + " " + prefix + path), method);
                        }
                    }
                }
            }
        }
        return handlers;
    }

    /** 路径变量的名字不是契约，只比位置。 */
    private static String key(String endpoint) {
        return endpoint.replaceAll("\\{[^}]+}", "{}");
    }

    private static String input(Parameter parameter) {
        Type type = parameter.getParameterizedType();
        PathVariable path = parameter.getAnnotation(PathVariable.class);
        if (path != null) {
            return "path " + shape(type, Map.of(), new ArrayDeque<>());
        }
        RequestHeader header = parameter.getAnnotation(RequestHeader.class);
        if (header != null) {
            String name = header.name().isEmpty() ? header.value() : header.name();
            return "header " + name + (header.required() ? "" : "?") + ":" + shape(type, Map.of(), new ArrayDeque<>());
        }
        RequestParam query = parameter.getAnnotation(RequestParam.class);
        if (query != null) {
            String name = query.name().isEmpty() ? query.value() : query.name();
            return "query " + name + (query.required() ? "" : "?") + ":" + shape(type, Map.of(), new ArrayDeque<>());
        }
        if (parameter.getAnnotation(RequestBody.class) != null) {
            return "body " + shape(type, Map.of(), new ArrayDeque<>());
        }
        if (parameter.getType().getName().startsWith("ai.neargo.")) {
            return "query " + shape(type, Map.of(), new ArrayDeque<>());
        }
        return null;
    }

    private static String shape(Type type, Map<String, Type> bound, Deque<Class<?>> open) {
        if (type instanceof TypeVariable<?> variable) {
            Type actual = bound.get(variable.getName());
            return actual == null ? variable.getName() : shape(actual, Map.of(), open);
        }
        if (type instanceof WildcardType wildcard) {
            return shape(wildcard.getUpperBounds()[0], bound, open);
        }
        if (type instanceof ParameterizedType parameterized) {
            Class<?> raw = (Class<?>) parameterized.getRawType();
            Type[] arguments = parameterized.getActualTypeArguments();
            if (Collection.class.isAssignableFrom(raw)) {
                return "[" + shape(arguments[0], bound, open) + "]";
            }
            if (Map.class.isAssignableFrom(raw)) {
                return "{" + shape(arguments[0], bound, open) + ":" + shape(arguments[1], bound, open) + "}";
            }
            Map<String, Type> inner = new HashMap<>();
            for (int i = 0; i < arguments.length; i++) {
                Type argument = arguments[i];
                inner.put(raw.getTypeParameters()[i].getName(),
                        argument instanceof TypeVariable<?> v && bound.containsKey(v.getName())
                                ? bound.get(v.getName()) : argument);
            }
            return members(raw, inner, open);
        }
        Class<?> raw = (Class<?>) type;
        if (raw.isArray()) {
            return "[" + shape(raw.getComponentType(), bound, open) + "]";
        }
        if (raw.isEnum()) {
            return raw.getSimpleName() + Arrays.stream(raw.getEnumConstants()).map(String::valueOf)
                    .collect(Collectors.joining("|", "(", ")"));
        }
        if (!raw.getName().startsWith("ai.neargo.")) {
            return raw.getSimpleName();
        }
        return members(raw, bound, open);
    }

    private static String members(Class<?> raw, Map<String, Type> bound, Deque<Class<?>> open) {
        if (open.contains(raw)) {
            return raw.getSimpleName() + "^";
        }
        open.push(raw);
        List<String> members = new ArrayList<>();
        if (raw.isRecord()) {
            for (RecordComponent component : raw.getRecordComponents()) {
                if (component.getAccessor().getAnnotation(JsonIgnore.class) == null) {
                    JsonProperty renamed = component.getAccessor().getAnnotation(JsonProperty.class);
                    members.add(name(renamed, component.getName()) + ":"
                            + shape(component.getGenericType(), bound, open));
                }
            }
        } else {
            for (Class<?> owner = raw; owner != null && owner != Object.class; owner = owner.getSuperclass()) {
                for (Field field : owner.getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers()) && field.getAnnotation(JsonIgnore.class) == null) {
                        members.add(name(field.getAnnotation(JsonProperty.class), field.getName()) + ":"
                                + shape(field.getGenericType(), bound, open));
                    }
                }
            }
        }
        open.pop();
        return raw.getSimpleName() + "{" + String.join(",", members) + "}";
    }

    private static String name(JsonProperty renamed, String declared) {
        return renamed == null || renamed.value().isEmpty() ? declared : renamed.value();
    }

    private static List<String> lines(Path file) throws IOException {
        return Files.readAllLines(file).stream().map(String::trim)
                .filter(line -> !line.isEmpty() && !line.startsWith("#")).toList();
    }
}
