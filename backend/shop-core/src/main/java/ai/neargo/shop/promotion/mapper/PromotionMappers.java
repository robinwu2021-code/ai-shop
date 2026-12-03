package ai.neargo.shop.promotion.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.common.config.TradeTableMapper;
import ai.neargo.shop.promotion.entity.PmtApply;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.entity.PmtCouponVersion;
import ai.neargo.shop.promotion.entity.PmtCouponIssue;
import ai.neargo.shop.promotion.entity.PmtCouponScope;
import ai.neargo.shop.promotion.entity.PmtUserCoupon;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 营销域的 Mapper 集合（嵌套接口，与 {@code MemberMappers} 同一写法）。
 *
 * <p>Mapper 只做单表 CRUD 与条件组合 —— 一旦这里出现业务分支，数据域拦截器就会被绕过。
 */
public final class PromotionMappers {

    private PromotionMappers() {
    }

    public interface CouponMapper extends BaseMapper<PmtCoupon> {
    }

    public interface CouponVersionMapper extends BaseMapper<PmtCouponVersion> {
    }

    /** 范围规则。**没有任何一行 = 全店**，与 {@code scope_type=ALL} 一致 */
    public interface CouponScopeMapper extends BaseMapper<PmtCouponScope> {
        @org.apache.ibatis.annotations.Update("""
                UPDATE pmt_coupon_scope SET deleted=0, version=version+1,
                    updated_at=CURRENT_TIMESTAMP, updated_by=#{actor}
                WHERE tenant_no=#{tenant} AND coupon_no=#{couponNo}
                    AND scope_type=#{kind} AND ref_no=#{ref} AND deleted=1
                """)
        int restoreScope(@Param("tenant") String tenant, @Param("couponNo") String couponNo,
                         @Param("kind") String kind, @Param("ref") String ref, @Param("actor") String actor);
    }

    public interface UserCouponMapper extends BaseMapper<PmtUserCoupon> {
        @Select("SELECT id FROM pmt_user_coupon WHERE coupon_no=#{couponNo} LIMIT 1 FOR UPDATE")
        Long firstIssuedId(@Param("couponNo") String couponNo);
    }

    public interface CouponIssueMapper extends BaseMapper<PmtCouponIssue> {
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

    public interface EnrollmentGoodsMapper extends BaseMapper<ai.neargo.shop.promotion.entity.PmtEnrollmentGoods> {

        /**
         * 物理删一份报名的货。理由：
         * 唯一键不含 deleted，逻辑删之后重报同一件货必撞键。报名的货是纯派生数据（报名单说了算）。
         */
        @org.apache.ibatis.annotations.Delete(
                "DELETE FROM pmt_enrollment_goods WHERE enrollment_no = #{enrollmentNo}")
        int hardDeleteByEnrollment(@org.apache.ibatis.annotations.Param("enrollmentNo") String enrollmentNo);
    }

    /** 优惠发生记录。**只增不改**，撤销是往 {@code reverted_at} 上写一笔 */
    public interface ApplyMapper extends BaseMapper<PmtApply> {

        /** Called only after a duplicate insert; the unique receipt exists, so no absent-row gap is locked. */
        @Select("""
                SELECT * FROM pmt_apply
                WHERE tenant_no = #{tenantNo} AND apply_no = #{applyNo}
                FOR UPDATE
                """)
        PmtApply itemReceipt(@Param("tenantNo") String tenantNo, @Param("applyNo") String applyNo);

        /**
         * 这个活动被关单退回了几份（待办设计 P4）。
         *
         * <p>关单退配额时那一行被<b>逻辑删</b>（ActivityPricingServiceImpl#release），
         * 所以数的是 {@code deleted = 1} 的活动行 —— 走 BaseMapper 的查询会被 @TableLogic 滤掉，
         * 只能这样直接写。运营据此知道「已用 5 份」里有几份是没付款就关掉的。
         */
        @org.apache.ibatis.annotations.Select("""
                SELECT COUNT(*) FROM pmt_apply
                WHERE promo_no = #{activityNo} AND promo_type = 'ACTIVITY' AND deleted = 1
                """)
        int releasedCount(@org.apache.ibatis.annotations.Param("activityNo") String activityNo);
    }
}
