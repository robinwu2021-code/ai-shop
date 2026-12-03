package ai.neargo.shop.common.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 标记：这个 Mapper 的表在服务库的风控模块（{@link ModuleDataSources#RISK}，TDD-违禁词换到服务库）。
 *
 * <p>与 {@link CommonTableMapper} 同一个用意：违禁词的 Mapper 与主库、平台库的 Mapper 同在 {@code PlatformMappers}，
 * 按包绑定会把它们一起带走。全局扫描按这个类型排除，风控的扫描按这个类型收到 {@code risk} 句柄上。
 */
public interface RiskTableMapper<T> extends BaseMapper<T> {
}
