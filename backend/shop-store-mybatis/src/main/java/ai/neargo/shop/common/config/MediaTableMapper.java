package ai.neargo.shop.common.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 标记：这个 Mapper 的表是服务库的图片记账（{@link ModuleDataSources#MEDIA}，TDD-图片记账换到服务库）。
 *
 * <p>与 {@link RiskTableMapper} 同一个用意：同包的回收批次还在主库，按包绑定会把它一起带走。
 * 全局扫描按这个类型排除，图片记账的扫描按这个类型收到 {@code media} 句柄上。
 */
public interface MediaTableMapper<T> extends BaseMapper<T> {
}
