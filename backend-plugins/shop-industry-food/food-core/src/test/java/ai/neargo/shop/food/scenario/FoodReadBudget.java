package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.Configuration;

/** 记录这次请求真正发给数据库的查询，包括 MyBatis 展开后的动态条件。 */
@Intercepts(@Signature(type = StatementHandler.class, method = "prepare",
        args = {java.sql.Connection.class, Integer.class}))
final class FoodReadBudget implements Interceptor {
    private static final Pattern TABLE = Pattern.compile("(?i)\\b(?:FROM|JOIN)\\s+(fnb_\\w+)");
    private final List<String> statements = new ArrayList<>();
    private final long started = System.nanoTime();

    FoodReadBudget(Configuration config) {
        config.addInterceptor(this);
    }

    @Override
    public Object intercept(Invocation call) throws Throwable {
        statements.add(((StatementHandler) call.getTarget()).getBoundSql().getSql());
        return call.proceed();
    }

    void verify(String action, int max) {
        System.out.printf("%s: %d SQL, %.2f ms%n", action, statements.size(), (System.nanoTime() - started) / 1e6);
        assertThat(statements).isNotEmpty().hasSizeLessThanOrEqualTo(max);
        statements.forEach(FoodReadBudget::verifyTables);
    }

    static void verifyTables(String sql) {
        var tables = TABLE.matcher(sql).results().map(m -> m.group(1).toLowerCase(Locale.ROOT)).distinct().toList();
        assertThat(tables).hasSizeLessThanOrEqualTo(3);
    }
}
