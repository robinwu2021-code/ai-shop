package ai.neargo.shop.marketing.attribution.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.marketing.attribution.entity.MktAttribution;
import ai.neargo.shop.marketing.attribution.entity.MktAttributionLog;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;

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
            extends MemberMarketingTableMapper<ai.neargo.shop.marketing.attribution.entity.MktAttributionRule> {
    }

    public interface FissionInviteMapper
            extends BaseMapper<ai.neargo.shop.marketing.attribution.entity.MktFissionInvite> {
    }

    public interface FissionCampaignMapper
            extends BaseMapper<ai.neargo.shop.marketing.attribution.entity.MktFissionCampaign> {
    }
}
