package ai.neargo.shop.food.mapper;

import ai.neargo.shop.common.config.IndustryTableMapper;
import ai.neargo.shop.food.entity.FnbChannelImportGuard;
import ai.neargo.shop.food.entity.FnbChannelOrderSource;
import ai.neargo.shop.food.entity.FnbChannelParty;

/** 与购物车同库，保证版本校验和原始资料写入在同一事务提交。 */
public final class DiningChannelMappers {
    private DiningChannelMappers() {}

    public interface ChannelImportGuardMapper extends IndustryTableMapper<FnbChannelImportGuard> {}

    public interface ChannelOrderSourceMapper extends IndustryTableMapper<FnbChannelOrderSource> {}

    public interface ChannelPartyMapper extends IndustryTableMapper<FnbChannelParty> {}
}
