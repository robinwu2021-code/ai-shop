package ai.neargo.shop.common.config;

import com.baomidou.mybatisplus.core.toolkit.ParameterUtils;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import java.sql.SQLException;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;

/**
 * 分页，但不认「负数条数 = 不分页」。
 *
 * <p>MyBatis-Plus 把 {@code size < 0} 当成「全部查出来」。条数是调用方从查询串传进来的，
 * 控制器大多只写了上限（{@code Math.min(size, 50)}），于是 {@code size=-1} 就能一次取走整张表，
 * 商品列表这类接口还不用登录。在这里统一兜成 1 条，与各处手写的 {@code Math.max(1, …)} 同一口径。
 *
 * <p>只管下限。上限各接口不同，仍由各自的入口定；真要取全部，用 {@code selectList}，不要传负数。
 * {@code size = 0}（只要总数）照旧。
 */
class FlooredPaginationInterceptor extends PaginationInnerInterceptor {

    /** 先于 {@code beforeQuery} 与 count 执行，页对象在这里改过，后面几步看到的都是改后的值 */
    @Override
    public boolean willDoQuery(Executor executor, MappedStatement ms, Object parameter, RowBounds rowBounds,
                               ResultHandler resultHandler, BoundSql boundSql) throws SQLException {
        ParameterUtils.findPage(parameter).filter(page -> page.getSize() < 0).ifPresent(page -> page.setSize(1));
        return super.willDoQuery(executor, ms, parameter, rowBounds, resultHandler, boundSql);
    }
}
