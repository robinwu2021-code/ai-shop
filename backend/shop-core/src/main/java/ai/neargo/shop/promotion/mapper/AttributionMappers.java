package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.promotion.entity.MktAttribution;
import ai.neargo.shop.promotion.entity.MktAttributionLog;
import ai.neargo.shop.promotion.entity.MktAttributionRule;

/** 归因域的 Mapper 集合。 */
public final class AttributionMappers {

    private AttributionMappers() {
    }

    public interface AttributionMapper extends MemberMarketingTableMapper<MktAttribution> {
    }

    /** 归因留痕：用户 12-03 确认留在会员营销库（获客看板按门店分组计数，不进统一审计），TDD-会员营销库收敛 P6-A */
    public interface AttributionLogMapper extends MemberMarketingTableMapper<MktAttributionLog> {
    }

    /** 归因规则：设计清单为会员营销库保留表 */
    public interface AttributionRuleMapper
            extends MemberMarketingTableMapper<MktAttributionRule> {
    }
}
