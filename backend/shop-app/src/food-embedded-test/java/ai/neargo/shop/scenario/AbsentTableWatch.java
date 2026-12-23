package ai.neargo.shop.scenario;

import com.mysql.cj.MysqlConnection;
import com.mysql.cj.Query;
import com.mysql.cj.interceptors.QueryInterceptor;
import com.mysql.cj.jdbc.JdbcConnection;
import com.mysql.cj.log.Log;
import com.mysql.cj.protocol.Resultset;
import com.mysql.cj.protocol.ServerSession;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 装在测试连接上（{@code queryInterceptors}）：用到正式库没有的表就记一行，哪个库、读还是写、哪段代码。只记不拦，
 * 一次跑完就能列全；哪张表算没有，由 {@link FoodSplitDatabases#absent} 说。
 */
public class AbsentTableWatch implements QueryInterceptor {
    private static final Logger LOG = LoggerFactory.getLogger(AbsentTableWatch.class);
    private static final Pattern TABLE = Pattern.compile(
            "(?i)\\b(FROM|JOIN|INTO|UPDATE)\\s+(?:`?\\w+`?\\.)?`?([a-z]{2,8}_\\w+)`?");
    private static final Pattern LOCK = Pattern.compile("(?i)\\bFOR\\s+(?:UPDATE|SHARE)\\b");

    private JdbcConnection connection;

    @Override
    public QueryInterceptor init(MysqlConnection conn, Properties props, Log log) {
        connection = (JdbcConnection) conn;
        return this;
    }

    @Override
    public <T extends Resultset> T preProcess(Supplier<String> sql, Query query) {
        return null;
    }

    @Override
    public <T extends Resultset> T postProcess(Supplier<String> sql, Query query, T original, ServerSession session) {
        String text = sql == null ? null : sql.get();
        String database = connection.getDatabase();
        Set<String> absent = text == null ? Set.of() : FoodSplitDatabases.absent(database);
        if (absent.isEmpty()) return null;
        var found = TABLE.matcher(text);
        while (found.find()) {
            String table = found.group(2).toLowerCase(Locale.ROOT);
            if (!absent.contains(table)) continue;
            boolean write = "INTO".equalsIgnoreCase(found.group(1)) || "UPDATE".equalsIgnoreCase(found.group(1));
            LOG.warn("[absent] {} {} {} {}", database, table,
                    write ? "WRITE" : LOCK.matcher(text).find() ? "LOCK" : "READ", callers());
        }
        return null;
    }

    private static String callers() {
        return StackWalker.getInstance().walk(frames -> frames.map(f -> f.getClassName() + "#" + f.getMethodName())
                .filter(name -> name.startsWith("ai.neargo.") && !name.contains("$$") && !name.contains("lambda$")
                        && !name.contains(".common.") && !name.contains("AbsentTableWatch"))
                .map(name -> name.substring(name.lastIndexOf('.') + 1)).distinct().limit(7)
                .collect(Collectors.joining(" < ")));
    }

    @Override
    public boolean executeTopLevelOnly() {
        return false;
    }

    @Override
    public void destroy() { }
}
