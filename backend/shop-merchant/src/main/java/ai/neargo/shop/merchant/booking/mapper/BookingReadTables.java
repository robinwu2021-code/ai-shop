package ai.neargo.shop.merchant.booking.mapper;

import com.baomidou.mybatisplus.core.toolkit.PluginUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.sql.SQLException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Read routing for the personnel and reservation catalog during the split-table rollout. */
@Component("bookingReadTablesInterceptor")
@ConditionalOnProperty(name = {"shop.booking.rsv-read.platform-schema", "shop.booking.rsv-read.trade-schema"})
public class BookingReadTables implements InnerInterceptor {
    private static final ThreadLocal<Boolean> SCOPED = new ThreadLocal<>();
    private static final Pattern TABLE = Pattern.compile(
            "(?i)(\\b(?:FROM|JOIN)\\s+)(mch_personnel_skill|mch_resource|mch_schedule_rule|"
            + "mch_personnel_store|mch_personnel_position|mch_personnel|mch_entity|mch_store)\\b"
            + "(?:\\s+(?:AS\\s+)?((?!(?:WHERE|JOIN|LEFT|RIGHT|INNER|OUTER|CROSS|ON|ORDER|GROUP|"
            + "HAVING|LIMIT|FOR|UNION|OFFSET|USING)\\b)[a-z_][a-z0-9_]*))?");

    private final String platform;
    private final String trade;

    public BookingReadTables(@Value("${shop.booking.rsv-read.platform-schema}") String platform,
                             @Value("${shop.booking.rsv-read.trade-schema}") String trade) {
        this.platform = schema(platform);
        this.trade = schema(trade);
    }

    private static String schema(String name) {
        if (!name.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Invalid booking read schema");
        }
        return "`" + name + "`.";
    }

    public static <T> T read(Supplier<T> work) {
        if (Boolean.TRUE.equals(SCOPED.get())) return work.get();
        SCOPED.set(true);
        try {
            return work.get();
        } finally {
            SCOPED.remove();
        }
    }

    String route(String sql) {
        if (!Boolean.TRUE.equals(SCOPED.get())) return sql;
        return TABLE.matcher(sql).replaceAll(match -> {
            String name = match.group(2);
            String actual = switch (name.toLowerCase(java.util.Locale.ROOT)) {
                case "mch_personnel_skill" -> trade + "rsv_personnel_skill";
                case "mch_resource" -> trade + "rsv_resource";
                case "mch_schedule_rule" -> "(SELECT * FROM " + trade
                        + "rsv_schedule_rule WHERE local_date IS NULL AND weekday_mask IS NOT NULL)";
                default -> platform + name;
            };
            String alias = match.group(3) == null ? " AS " + name : " " + match.group(3);
            return Matcher.quoteReplacement(match.group(1) + actual + alias);
        });
    }

    @Override
    public void beforeQuery(Executor executor, MappedStatement statement, Object parameters, RowBounds rowBounds,
                            ResultHandler handler, BoundSql sql) throws SQLException {
        String id = statement.getId();
        if (id.startsWith("ai.neargo.shop.merchant.booking.mapper.BookingMappers$")
                || id.startsWith("ai.neargo.shop.merchant.mapper.MerchantMappers$")) {
            PluginUtils.mpBoundSql(sql).sql(route(sql.getSql()));
        }
    }
}
