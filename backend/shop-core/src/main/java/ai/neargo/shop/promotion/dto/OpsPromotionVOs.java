package ai.neargo.shop.promotion.dto;

import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO.SkipReason;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import java.util.List;

/** 运营侧的券与活动视图（P8）。 */
public final class OpsPromotionVOs {

    private OpsPromotionVOs() {
    }

    /**
     * 运营看到的一张券。
     *
     * @param maxExposureMinor 最大敞口 = 发行量 × 单张最大优惠
     * @param flags            <b>异常标记</b>：{@code NO_BUDGET} 没设预算、
     *                         {@code UNLIMITED} 不限量、{@code BUDGET_TIGHT} 预算快见底、
     *                         {@code HIGH_VALUE} 单张优惠超过阈值。
     *                         平台要在出事之前看见，而商家自己只看得到他那一张
     */
    public record OpsCouponVO(String couponNo, String entityNo, String entityName, String title,
                              String benefitMode, long benefitValue, Long benefitCapMinor,
                              Integer totalCount, int receivedCount, Long budgetMinor,
                              Long maxExposureMinor, String status, List<String> flags, String documentNo) {
        public OpsCouponVO(String couponNo, String entityNo, String entityName, String title,
                              String benefitMode, long benefitValue, Long benefitCapMinor,
                              Integer totalCount, int receivedCount, Long budgetMinor,
                              Long maxExposureMinor, String status, List<String> flags) { this(couponNo, entityNo, entityName, title, benefitMode, benefitValue, benefitCapMinor, totalCount, receivedCount, budgetMinor, maxExposureMinor, status, flags, null); }
        public OpsCouponVO withDocumentNo(String number) { return new OpsCouponVO(couponNo, entityNo, entityName, title, benefitMode, benefitValue, benefitCapMinor, totalCount, receivedCount, budgetMinor, maxExposureMinor, status, flags, number); }

    }

    /**
     * 运营看到的一场活动。
     *
     * @param audienceCount 受众条数。<b>0 = 对所有人生效</b> —— 这一列要显示出来，
     *                      「给所有人」与「没设置」在库里长得一样，但含义差很远
     * @param flags         {@code ALWAYS_ON_UNCAPPED} 长期且没限量没预算、
     *                      {@code QUOTA_NEARLY_OUT} 限量快用完、{@code ENDED_BY_QUOTA} 已到量、
     *                      {@code ALWAYS_ON_FREE_CUT} 常驻 + 无门槛 + 直减（每一单都减，最容易被薅，置顶）
     * @param quotaReleased 被关单退回的份数（P4）。{@code quotaUsed} 已经不含它们 ——
     *                      这个数让运营知道「真实卖出」与「曾经被占过」差多少
     * @param storeNo       只对这家门店生效；空 = 全主体
     * @param startAt       开始时间（毫秒）；长期活动为空
     * @param endAt         结束时间（毫秒）；长期活动为空
     * @param goodsCount    圈定的商品条数
     * @param categoryCount 圈定的类目条数。与 {@code goodsCount} 都为 0 = 不限商品
     */
    public record OpsActivityVO(String activityNo, String entityNo, String entityName,
                                String name, String triggerType, String benefitType,
                                String scheduleType, Integer quota, int quotaUsed,
                                Long budgetMinor, long budgetUsedMinor, int audienceCount,
                                String status, String endedReason, List<String> flags,
                                int quotaReleased, String storeNo, Long startAt, Long endAt,
                                int goodsCount, int categoryCount, String documentNo) {
    }

    /**
     * 运营看到的一次发券。
     *
     * @param issueMode   {@code SINGLE_USER} 平台发给一个人 / {@code TARGETED} 商家按人群批量发
     * @param targetDesc  发给一个人时填的说明；批量发放为空
     * @param segmentNo   批量发放选的是一个人群时的人群号
     * @param audiences   批量发放选的受众项（取或）；发给一个人时为空数组
     * @param skipped     跳过多少人，原因分项在 {@code skipReasons}
     * @param maxExposureAmount 这一批最多会花掉多少
     */
    public record OpsCouponIssueVO(String issueNo, String documentNo, String couponNo, String title,
                                   String entityNo, String entityName, String issueMode, String targetDesc,
                                   String segmentNo, List<AudienceItem> audiences, int planned, int issued,
                                   int skipped, List<SkipReason> skipReasons, long maxExposureAmount,
                                   String currency, String operatorNo, long issuedAt) {
    }
}
