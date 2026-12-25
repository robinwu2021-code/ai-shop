import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.SimpleMetadataReaderFactory;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.lang.annotation.Annotation;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;

/**
 * 从打好的包里读出：每个接口要什么参数、每个实体落哪张表哪些列。只读包，不启动应用。
 * 用法：java -cp "解开的包/BOOT-INF/classes:解开的包/BOOT-INF/lib/*" Shapes.java 输出.json
 */
public class Shapes {
    static final int DEPTH = 7;

    public static void main(String[] args) throws Exception {
        var out = new LinkedHashMap<String, Object>();
        out.put("endpoints", endpoints());
        out.put("tables", tables());
        Files.writeString(Path.of(args[0]), json(out));
    }

    static List<Class<?>> scan(Class<? extends Annotation> type) throws Exception {
        var reader = new SimpleMetadataReaderFactory();
        var found = new ArrayList<Class<?>>();
        // 不用 Spring 自带的组件扫描：它会照条件注解把没开的功能滤掉
        for (var file : new PathMatchingResourcePatternResolver().getResources("classpath*:ai/neargo/**/*.class")) {
            var about = reader.getMetadataReader(file).getAnnotationMetadata();
            if (!about.hasAnnotation(type.getName()) && !about.hasMetaAnnotation(type.getName())) continue;
            try {
                found.add(Class.forName(about.getClassName(), false, Shapes.class.getClassLoader()));
            } catch (Throwable missing) {
                System.err.println("跳过 " + about.getClassName() + " " + missing);
            }
        }
        return found;
    }

    static List<Object> endpoints() throws Exception {
        var names = new DefaultParameterNameDiscoverer();
        var all = new ArrayList<Object>();
        for (var type : scan(RestController.class)) {
            var top = AnnotatedElementUtils.findMergedAnnotation(type, RequestMapping.class);
            String[] prefixes = top == null || top.path().length == 0 ? new String[] {""} : top.path();
            for (var method : type.getDeclaredMethods()) {
                var mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
                if (mapping == null) continue;
                var params = new ArrayList<Object>();
                String[] called = names.getParameterNames(method);
                for (int i = 0; i < method.getParameterCount(); i++) {
                    var p = method.getParameters()[i];
                    String name = called == null ? p.getName() : called[i];
                    var one = new LinkedHashMap<String, Object>();
                    if (p.isAnnotationPresent(RequestBody.class)) {
                        one.put("in", "body");
                        one.put("required", p.getAnnotation(RequestBody.class).required());
                    } else if (p.isAnnotationPresent(PathVariable.class)) {
                        one.put("in", "path");
                        String given = p.getAnnotation(PathVariable.class).value();
                        name = given.isEmpty() ? name : given;
                    } else if (p.isAnnotationPresent(RequestParam.class)) {
                        var a = p.getAnnotation(RequestParam.class);
                        name = a.value().isEmpty() ? a.name().isEmpty() ? name : a.name() : a.value();
                        one.put("in", MultipartFile.class.isAssignableFrom(p.getType()) ? "file" : "query");
                        one.put("required", a.required() && a.defaultValue().equals(ValueConstants.DEFAULT_NONE));
                    } else if (p.isAnnotationPresent(RequestHeader.class)) {
                        var a = p.getAnnotation(RequestHeader.class);
                        name = a.value().isEmpty() ? a.name().isEmpty() ? name : a.name() : a.value();
                        one.put("in", "header");
                        one.put("required", a.required());
                    } else if (p.isAnnotationPresent(ModelAttribute.class) || ours(p.getType())) {
                        one.put("in", "form");
                    } else continue;
                    one.put("name", name);
                    one.put("type", shape(p.getParameterizedType(), Map.of(), DEPTH));
                    params.add(one);
                }
                String[] paths = mapping.path().length == 0 ? new String[] {""} : mapping.path();
                for (String prefix : prefixes) for (String path : paths) for (var verb : mapping.method()) {
                    String joined = path.isEmpty() || path.startsWith("/") || prefix.isEmpty()
                            ? prefix + path : prefix + "/" + path;
                    all.add(new LinkedHashMap<>(Map.of("method", verb.name(), "path", joined, "params", params,
                            "code", type.getSimpleName() + "#" + method.getName())));
                }
            }
        }
        return all;
    }

    static boolean ours(Class<?> type) {
        return type.getName().startsWith("ai.neargo") && (type.isRecord()
                || type.getSimpleName().matches(".*(Req|Request|Query|Filter|Cmd|Command)$"));
    }

    static Object shape(Type type, Map<String, Type> bound, int depth) {
        if (type instanceof TypeVariable<?> v) {
            var real = bound.get(v.getName());
            return real == null || real == type ? Map.of("t", "any") : shape(real, Map.of(), depth);
        }
        if (type instanceof WildcardType w) return shape(w.getUpperBounds()[0], bound, depth);
        if (type instanceof GenericArrayType a)
            return Map.of("t", "list", "of", shape(a.getGenericComponentType(), bound, depth - 1));
        Class<?> raw = (Class<?>) (type instanceof ParameterizedType p ? p.getRawType() : type);
        Type[] inner = type instanceof ParameterizedType p ? p.getActualTypeArguments() : new Type[0];
        if (raw == Optional.class) return shape(inner[0], bound, depth);
        if (Collection.class.isAssignableFrom(raw))
            return Map.of("t", "list", "of", inner.length == 0 ? Map.of("t", "any") : shape(inner[0], bound, depth - 1));
        if (raw.isArray()) return raw == byte[].class ? Map.of("t", "string")
                : Map.of("t", "list", "of", shape(raw.getComponentType(), bound, depth - 1));
        if (raw.isEnum()) return Map.of("t", "enum", "values",
                Arrays.stream(raw.getEnumConstants()).map(e -> ((Enum<?>) e).name()).toList());
        if (Map.class.isAssignableFrom(raw)) return Map.of("t", "map");
        if (raw == boolean.class || raw == Boolean.class) return Map.of("t", "bool");
        if (raw.isPrimitive() || Number.class.isAssignableFrom(raw)) return Map.of("t", "number");
        if (!raw.getName().startsWith("ai.neargo")) return Map.of("t", switch (raw.getSimpleName()) {
            case "String", "CharSequence" -> "string";
            case "LocalDate" -> "date";
            case "LocalTime" -> "time";
            case "LocalDateTime" -> "datetime";
            case "Instant", "OffsetDateTime", "ZonedDateTime" -> "instant";
            case "YearMonth" -> "month";
            case "UUID" -> "uuid";
            default -> "any";
        });
        if (depth == 0) return Map.of("t", "deep");
        var known = new HashMap<String, Type>();
        for (int i = 0; i < raw.getTypeParameters().length && i < inner.length; i++)
            known.put(raw.getTypeParameters()[i].getName(), inner[i]);
        var fields = new ArrayList<Object>();
        for (Class<?> c = raw; c != null && c != Object.class; c = c.getSuperclass())
            for (var field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) continue;
                var one = new LinkedHashMap<String, Object>();
                one.put("name", field.getName());
                for (var a : field.getAnnotations()) {
                    String mark = a.annotationType().getSimpleName();
                    if (mark.matches("NotNull|NotBlank|NotEmpty")) one.put("required", true);
                    if (mark.equals("Pattern")) one.put("pattern", value(a, "regexp"));
                    if (mark.equals("JsonProperty") && !"".equals(value(a, "value"))) one.put("name", value(a, "value"));
                    if (mark.equals("Min")) one.put("min", value(a, "value"));
                    if (mark.equals("Size")) one.put("size", value(a, "min") + ".." + value(a, "max"));
                }
                if (field.getType().isPrimitive()) one.put("required", true);
                if (field.isAnnotationPresent(JsonUnwrapped.class)
                        && shape(field.getGenericType(), known, depth - 1) instanceof Map<?, ?> flat
                        && flat.get("fields") instanceof List<?> inside) {
                    fields.addAll(inside);
                    continue;
                }
                one.put("type", shape(field.getGenericType(), known, depth - 1));
                fields.add(one);
            }
        return Map.of("t", "object", "name", raw.getSimpleName(), "fields", fields);
    }

    static Object value(Annotation a, String name) {
        try {
            return a.annotationType().getMethod(name).invoke(a);
        } catch (ReflectiveOperationException e) {
            return "";
        }
    }

    static List<Object> tables() throws Exception {
        var all = new ArrayList<Object>();
        for (var type : scan(TableName.class)) {
            var columns = new TreeSet<String>();
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass())
                for (var field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())) continue;
                    var named = field.getAnnotation(TableField.class);
                    var id = field.getAnnotation(TableId.class);
                    if (named != null && !named.exist()) continue;
                    String given = named != null ? named.value() : id != null ? id.value() : "";
                    columns.add((given.isEmpty() ? field.getName().replaceAll("([a-z0-9])([A-Z])", "$1_$2") : given)
                            .replace("`", "").toLowerCase());
                }
            all.add(Map.of("table", type.getAnnotation(TableName.class).value().replace("`", ""),
                    "entity", type.getName(), "columns", new ArrayList<>(columns)));
        }
        return all;
    }

    static String json(Object v) {
        if (v == null) return "null";
        if (v instanceof Map<?, ?> m) {
            var s = new StringJoiner(",", "{", "}");
            m.forEach((k, x) -> s.add(json(k.toString()) + ":" + json(x)));
            return s.toString();
        }
        if (v instanceof Collection<?> c) {
            var s = new StringJoiner(",", "[", "]");
            c.forEach(x -> s.add(json(x)));
            return s.toString();
        }
        if (v instanceof Number || v instanceof Boolean) return v.toString();
        var s = new StringBuilder("\"");
        for (char c : v.toString().toCharArray())
            s.append(c == '"' || c == '\\' ? "\\" + c : c < 32 ? String.format("\\u%04x", (int) c) : c);
        return s.append('"').toString();
    }
}
