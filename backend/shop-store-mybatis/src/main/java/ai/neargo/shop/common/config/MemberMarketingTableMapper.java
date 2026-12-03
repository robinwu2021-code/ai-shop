package ai.neargo.shop.common.config;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

/**
 * 标记：这个 Mapper 的表在会员营销库（{@link ModuleDataSources#MEMBER_MARKETING} 句柄）。
 *
 * <p>会员营销表的 Mapper 实现本接口或 {@code MemberMarketingSqlMapper}，由 {@code ModuleMapperScanConfig}
 * 按包加标记接口收到这个句柄（商品领域的评价、专题、收藏等）。
 */
public interface MemberMarketingTableMapper<T> extends BaseMapper<T> {
}
