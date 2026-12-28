package ai.neargo.shop.trade.support;

import com.baomidou.mybatisplus.core.MybatisXMLLanguageDriver;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.session.Configuration;
import org.springframework.util.ConcurrentLruCache;

/**
 * 固定条件的批量查询重复编译 foreach 比绑定参数本身更贵。
 * 仅复用当前语句按批大小展开的占位符，编号始终作为 JDBC 参数逐次写入新的 BoundSql。
 */
public final class BatchNumberDriver extends MybatisXMLLanguageDriver {
    public static final String NUMBERS =
            "<foreach collection='nos' item='no' open='(' separator=',' close=')'>#{no}</foreach>";

    public static final String FULL =
            "<foreach collection='full' item='no' open='(' separator=',' close=')'>#{no}</foreach>";

    private static final int MAX_CACHED_SIZE = 512;

    private record Shape(int count, int fullCount) {}

    @Override
    public SqlSource createSqlSource(Configuration configuration, String script, Class<?> parameterType) {
        SqlSource normal = super.createSqlSource(configuration, script, parameterType);
        if (!script.contains(NUMBERS)) return normal;
        boolean hasFull = script.contains(FULL);
        var plans = new ConcurrentLruCache<Shape, SqlSource>(16, shape -> {
            String expanded = script.replace(NUMBERS, placeholders(shape.count(), "batchNo"));
            if (hasFull) expanded = expanded.replace(FULL, placeholders(shape.fullCount(), "fullNo"));
            return super.createSqlSource(configuration, expanded, parameterType);
        });
        return parameter -> {
            if (!(parameter instanceof Map<?, ?> args) || !args.containsKey("nos")
                    || !(args.get("nos") instanceof Collection<?> values)
                    || values.size() > MAX_CACHED_SIZE) {
                return normal.getBoundSql(parameter);
            }
            Collection<?> full = hasFull ? (Collection<?>) args.get("full") : List.of();
            if (full == null || full.size() > MAX_CACHED_SIZE) return normal.getBoundSql(parameter);
            var bound = plans.get(new Shape(values.size(), full.size())).getBoundSql(parameter);
            bind(bound.getAdditionalParameters(), "batchNo", values);
            bind(bound.getAdditionalParameters(), "fullNo", full);
            return bound;
        };
    }

    private static String placeholders(int count, String prefix) {
        var slots = new StringJoiner(",", "(", ")").setEmptyValue("(NULL)");
        for (int i = 0; i < count; i++) slots.add("#{" + prefix + i + ",javaType=String}");
        return slots.toString();
    }

    private static void bind(Map<String, Object> parameters, String prefix, Collection<?> values) {
        int index = 0;
        for (Object value : values) parameters.put(prefix + index++, value);
    }
}
