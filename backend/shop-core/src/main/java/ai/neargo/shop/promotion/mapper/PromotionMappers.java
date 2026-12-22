package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;

/**
 * 营销域的 Mapper 集合（嵌套接口，与 {@code MemberMappers} 同一写法）。
 *
 * <p>Mapper 只做单表 CRUD 与条件组合 —— 一旦这里出现业务分支，数据域拦截器就会被绕过。
 */
public final class PromotionMappers {

    private PromotionMappers() {
    }

    public interface ActivityMapper extends MemberMarketingTableMapper<ai.neargo.shop.promotion.entity.PmtActivity> {
    }

    // 商家活动的受众、作用范围、组合规则已按发布版本存进 pmt_activity_scope / pmt_activity_version
    //（TDD-会员营销库收敛 P6-R2），经 MerchantActivityScopes 读写；原三张表的 Mapper 已删。

    /** 集单的一期。唯一键 (tenant_no, activity_no, period_date) 兜住并发建期 */
    public interface PeriodMapper extends TradeTableMapper<ai.neargo.shop.promotion.entity.PmtPeriod> {
    }

    /** 平台活动报名单。唯一键 (tenant_no, activity_no, entity_no)：一个商家对一个活动只报一次 */
    /** 裂变邀请台账（会员营销库，TDD-会员营销库收敛 P6-F） */
    public interface InviteMapper extends MemberMarketingTableMapper<ai.neargo.shop.promotion.entity.PmtInvite> {
    }

    public interface EnrollmentMapper extends MemberMarketingTableMapper<ai.neargo.shop.promotion.entity.PmtEnrollment> {
    }
}
