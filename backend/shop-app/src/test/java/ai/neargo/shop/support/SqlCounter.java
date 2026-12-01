package ai.neargo.shop.support;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.ibatis.executor.statement.StatementHandler;

/**
 * 数一次请求里 MyBatis 实际发出的 SQL（同线程；MockMvc 请求与测试同线程）。
 * 挂在 {@link MybatisPlusInterceptor} 上，所以各模块句柄（交易、商品、平台…）发出的都算；JdbcTemplate 直连的不算。
 */
public final class SqlCounter implements InnerInterceptor {

    private static final ThreadLocal<List<String>> SEEN = new ThreadLocal<>();
    private static final Pattern TABLE = Pattern.compile("(?i)\\b(?:from|join|into|update)\\s+`?([a-z][a-z0-9_]*)`?");

    /** 开始记录 */
    public static void start() {
        SEEN.set(new ArrayList<>());
    }

    /** 停止并取回这段时间发出的 SQL */
    public static List<String> stop() {
        List<String> out = SEEN.get();
        SEEN.remove();
        return out == null ? List.of() : out;
    }

    /** 每张表被几条语句碰到（一条联表语句给每张表各记一次） */
    public static Map<String, Integer> byTable(List<String> sqls) {
        Map<String, Integer> out = new TreeMap<>();
        for (String sql : sqls) {
            Matcher m = TABLE.matcher(sql);
            java.util.Set<String> once = new java.util.HashSet<>();
            while (m.find()) {
                if (once.add(m.group(1).toLowerCase(java.util.Locale.ROOT))) {
                    out.merge(m.group(1).toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
                }
            }
        }
        return out;
    }

    @Override
    public void beforePrepare(StatementHandler sh, Connection connection, Integer transactionTimeout) {
        List<String> seen = SEEN.get();
        if (seen != null) {
            seen.add(sh.getBoundSql().getSql());
        }
    }

    /** 给拦截器挂上计数器（幂等）；没在记录时计数器什么都不做 */
    public static void install(MybatisPlusInterceptor mpi) {
        if (mpi.getInterceptors().stream().noneMatch(SqlCounter.class::isInstance)) {
            mpi.addInnerInterceptor(new SqlCounter());
        }
    }
}
