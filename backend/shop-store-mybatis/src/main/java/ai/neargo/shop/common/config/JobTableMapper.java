package ai.neargo.shop.common.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 标记：这个 Mapper 的表在任务库 {@code n_job}（{@link ModuleDataSources#JOB}）。
 *
 * <p>与 {@link RiskTableMapper} 同一个用意：{@code ai.neargo.shop.job} 包里还有表在主库的 Mapper（运行记录），
 * 全局扫描按这个类型排除，任务库的扫描按这个类型收到 {@code job} 句柄上。
 */
public interface JobTableMapper<T> extends BaseMapper<T> {
}
