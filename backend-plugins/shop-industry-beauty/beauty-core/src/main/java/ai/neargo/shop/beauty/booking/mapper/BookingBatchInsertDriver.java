package ai.neargo.shop.beauty.booking.mapper;

import com.baomidou.mybatisplus.core.MybatisXMLLanguageDriver;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import org.apache.ibatis.mapping.SqlSource;
import org.apache.ibatis.session.Configuration;
import org.springframework.util.ConcurrentLruCache;

/** 仅供预约桶和单元的单行 VALUES 模板使用。每条语句独立缓存，绝不保留请求参数或 BoundSql。 */
public final class BookingBatchInsertDriver extends MybatisXMLLanguageDriver {
    private static final String VALUES = " VALUES";

    @Override
    public SqlSource createSqlSource(Configuration config, String script, Class<?> parameterType) {
        int values = script.indexOf(VALUES);
        if (values < 0 || !script.contains("#{rows[0].")) {
            throw new IllegalArgumentException("Expected a single booking VALUES template");
        }
        String prefix = script.substring(0, values) + VALUES + " ";
        String row = script.substring(values + VALUES.length()).strip();
        var plans = new ConcurrentLruCache<Integer, SqlSource>(8, size -> {
            var sql = new StringJoiner(",", prefix, "");
            for (int i = 0; i < size; i++) {
                sql.add(row.replace("#{rows[0].", "#{rows[" + i + "]."));
            }
            return super.createSqlSource(config, sql.toString(), Map.class);
        });
        return parameter -> {
            var rows = (List<?>) ((Map<?, ?>) parameter).get("rows");
            if (rows.isEmpty() || rows.size() > BookingMappers.INSERT_BATCH_SIZE) {
                throw new IllegalArgumentException("Unexpected booking batch size: " + rows.size());
            }
            return plans.get(rows.size()).getBoundSql(parameter);
        };
    }
}
