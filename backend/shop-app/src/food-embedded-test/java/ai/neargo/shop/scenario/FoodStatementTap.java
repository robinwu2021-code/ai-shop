package ai.neargo.shop.scenario;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.web.context.request.RequestContextHolder;

/** 数接口请求经 MyBatis 发出的语句，也能趁送单走到某一步时改点东西。后台任务不算；拼 SQL 直接查的（占位、发号等）不经过这里 */
final class FoodStatementTap implements InnerInterceptor {
    /** 计价准备每一轮都先问一次门店有没有计价配置，数它就是数轮数 */
    private static final String PREPARED = "PricingDefinitionMapper.selectCount";

    private final Map<String, Integer> statements = new ConcurrentHashMap<>();
    private final AtomicReference<Late> late = new AtomicReference<>();
    /** 所有库共用的那一个；它建得很早，测试的后处理器碰不到，只能直接加 */
    private final MybatisPlusInterceptor plugins;

    private record Late(String table, String column, Runnable change) { }

    FoodStatementTap(MybatisPlusInterceptor plugins) {
        this.plugins = plugins;
        replace(all -> all.add(this));
    }

    void remove() {
        late.set(null);
        replace(all -> all.remove(this));
    }

    /** 整份换掉而不是原地加：后台任务可能正在遍历 */
    private void replace(Consumer<List<InnerInterceptor>> change) {
        var all = new ArrayList<>(plugins.getInterceptors());
        change.accept(all);
        plugins.setInterceptors(all);
    }

    /** 库存清单存下之后、最后核对之前做一次 */
    void afterPlanned(Runnable change) {
        late.set(new Late("", "demand_plan_snapshot", change));
    }

    /** 建单意图认下之后、占库存之前做一次；不记库存的单没有清单，用这个 */
    void afterClaimed(Runnable change) {
        late.set(new Late("ord_create_intent", "next_attempt_at", change));
    }

    boolean waiting() {
        return late.get() != null;
    }

    void clear() {
        statements.clear();
    }

    /** 这一步发了几条语句，按语句分；取走就清零 */
    Map<String, Integer> taken() {
        var taken = Map.copyOf(statements);
        statements.clear();
        return taken;
    }

    static int preparations(Map<String, Integer> taken) {
        return taken.getOrDefault(PREPARED, 0);
    }

    // 数的是「问了几次」：同一事务里重复问同一批编号会命中一级缓存，命中与否看编号的先后，不能当准
    @Override
    public void beforeQuery(Executor executor, MappedStatement statement, Object parameter, RowBounds rows,
            ResultHandler handler, BoundSql sql) {
        asked(statement, sql.getSql());
    }

    @Override
    public void beforeUpdate(Executor executor, MappedStatement statement, Object parameter) {
        String sql = statement.getBoundSql(parameter).getSql();
        asked(statement, sql);
        var waiting = late.get();
        if (waiting == null || RequestContextHolder.getRequestAttributes() == null
                || !sql.contains(waiting.table()) || !sql.contains(waiting.column())
                || !sql.stripLeading().regionMatches(true, 0, "UPDATE", 0, 6)) return;
        if (late.compareAndSet(waiting, null)) waiting.change().run();
    }

    private void asked(MappedStatement statement, String sql) {
        // 品类有定时过期的缓存，哪一次赶上过期就多查一句，与菜单大小无关
        if (RequestContextHolder.getRequestAttributes() == null || sql.contains("FROM prd_category ")) return;
        statements.merge(statement.getId().endsWith(PREPARED) ? PREPARED : shape(sql), 1, Integer::sum);
    }

    /** 同一条语句问几个编号都算同一条 */
    private static String shape(String sql) {
        return sql.replaceAll("\\s+", " ").replaceAll("\\?(\\s*,\\s*\\?)+", "?");
    }
}
