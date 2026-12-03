package ai.neargo.shop.marketing.attribution.impl;

import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.IsoTime;
import ai.neargo.shop.marketing.attribution.FissionService;
import ai.neargo.shop.marketing.coupon.entity.MktCoupon;
import ai.neargo.shop.marketing.coupon.mapper.CouponMappers.CouponMapper;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/**
 * {@link FissionService} 实现。
 *
 * <p>裂变活动是会员营销库 {@code pmt_activity} 的一行（TDD-会员营销库收敛 P6-F）：平台发起、
 * 触发类型 {@link PmtActivity#TRIGGER_FISSION}、优惠发券、长期有效；启用 = RUNNING，停用 = PAUSED，
 * 新建未启用 = DRAFT。对外仍叫 fissionNo，值就是活动号。奖励券仍是旧券模板（{@code mkt_coupon}），
 * 等旧券链迁移时再换。
 */
@Service
public class FissionServiceImpl implements FissionService {
    private CoreMarketingDocumentNumbers documentNumbers;
    @org.springframework.beans.factory.annotation.Autowired
    public void setDocumentNumbers(CoreMarketingDocumentNumbers documentNumbers) {
        this.documentNumbers = documentNumbers;
    }

    private final ai.neargo.shop.spi.entitlement.LegacyCouponWriteFencePort sourceFence;
    private final ActivityMapper activityMapper;
    private final CouponMapper couponMapper;
    private final InviteMapper inviteMapper;

    public FissionServiceImpl(
            ai.neargo.shop.spi.entitlement.LegacyCouponWriteFencePort sourceFence,
            ActivityMapper activityMapper, CouponMapper couponMapper, InviteMapper inviteMapper) {
        this.sourceFence = sourceFence;
        this.activityMapper = activityMapper;
        this.couponMapper = couponMapper;
        this.inviteMapper = inviteMapper;
    }

    /** 裂变活动的查询条件：平台、FISSION。 */
    public static LambdaQueryWrapper<PmtActivity> campaigns() {
        return Wrappers.<PmtActivity>lambdaQuery()
                .eq(PmtActivity::getOwner, PmtActivity.OWNER_PLATFORM)
                .eq(PmtActivity::getTriggerType, PmtActivity.TRIGGER_FISSION);
    }

    @Override
    public List<CampaignVO> list(boolean enabledOnly) {
        var w = campaigns()
                .eq(enabledOnly, PmtActivity::getStatus, PmtActivity.RUNNING)
                .orderByDesc(PmtActivity::getId);
        return DataScopeContext.executeWithoutScope(() -> documentNumbers.load(DocumentType.MARKETING_ACTIVITY, "PMT", "pmt_activity", activityMapper.selectList(w), PmtActivity::getActivityNo, PmtActivity::setDocumentNo))
                .stream().map(this::toVO).toList();
    }

    @Override
    public CampaignVO save(SaveCommand cmd, String operatorNo) {
        return documentNumbers.transaction(java.util.Map.of(DocumentType.MARKETING_ACTIVITY, 1), () -> saveNumbered(cmd, operatorNo));
    }

    private CampaignVO saveNumbered(SaveCommand cmd, String operatorNo) {
        if (cmd.name() == null || cmd.name().isBlank()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        /*
         * 券模板必须存在。
         *
         * 不校验的后果不是保存失败，是**发奖那一刻才失败** —— 而那时用户
         * 已经被邀请进来了，平台既发不出奖也解释不清。
         */
        MktCoupon coupon = DataScopeContext.executeWithoutScope(() ->
                couponMapper.selectOne(Wrappers.<MktCoupon>lambdaQuery()
                        .eq(MktCoupon::getCouponNo, cmd.couponNo()).last("limit 1")));
        if (coupon == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        sourceFence.requireWritable(coupon.getTenantNo(),ai.neargo.shop.spi.entitlement.EntitlementOwnerRegistryPort.SourceSystem.MKT_LEGACY,coupon.getCouponNo(),false);
        int inviter = nz(cmd.inviterCount());
        int invitee = nz(cmd.inviteeCount());
        // 两边都是 0 = 一张券都不发，那这个活动存在的意义是什么
        if (inviter < 0 || invitee < 0 || inviter + invitee == 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        PmtActivity row = cmd.fissionNo() == null || cmd.fissionNo().isBlank()
                ? null : require(cmd.fissionNo());
        boolean fresh = row == null;
        if (fresh) {
            row = new PmtActivity();
            row.setActivityNo(BizKey.next(BizKey.FISSION));
            row.setOwner(PmtActivity.OWNER_PLATFORM);
            row.setEntityNo(PmtActivity.PLATFORM_ENTITY);
            row.setTriggerType(PmtActivity.TRIGGER_FISSION);
            row.setScheduleType(PmtActivity.ALWAYS_ON);
            row.setStatus(PmtActivity.DRAFT);
            row.setQuotaUsed(0);
            row.setBudgetUsedMinor(0L);
            row.setEnrollReservedMinor(0L);
        }
        row.setName(cmd.name().trim());
        // 奖励只能是券（ADR-004：不用现金买增长）—— 不从入参取，免得端上传别的值
        row.setBenefitType(PmtActivity.BENEFIT_COUPON);
        row.setBenefitRef(cmd.couponNo());
        row.setInviterRewardCount(inviter);
        row.setInviteeRewardCount(invitee);
        PmtActivity toSave = row;
        DataScopeContext.executeWithoutScope(() ->
                fresh ? documentNumbers.bind(DocumentType.MARKETING_ACTIVITY, "PMT", "pmt_activity", toSave, toSave.getActivityNo(), activityMapper::insert, PmtActivity::setDocumentNo) : activityMapper.updateById(toSave));
        return toVO(row);
    }

    /**
     * 主库事务：旧券围栏 {@code requireWritable} 要求在主库事务里（MANDATORY，它锁的是主库旧券行）。
     * 活动行在会员营销库，单行更新，不在这个事务里 —— 围栏通过后才写，写失败不会留下半套状态。
     */
    @Override
    @Transactional
    public CampaignVO setEnabled(String fissionNo, boolean enabled, String operatorNo) {
        PmtActivity row = require(fissionNo);
        if (enabled) {
            /*
             * 启用时再查一次券：建活动到启用之间券可能已被停用或结束。
             * 指向一个停用券的活动会在发奖那一刻失败 —— 用户被邀请来了却拿不到东西。
             */
            MktCoupon coupon = DataScopeContext.executeWithoutScope(() ->
                    couponMapper.selectOne(Wrappers.<MktCoupon>lambdaQuery()
                            .eq(MktCoupon::getCouponNo, row.getBenefitRef()).last("limit 1")));
            if (coupon == null || !MktCoupon.ACTIVE.equals(coupon.getStatus())) {
                throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
            }
            sourceFence.requireWritable(row.getTenantNo(),ai.neargo.shop.spi.entitlement.EntitlementOwnerRegistryPort.SourceSystem.MKT_LEGACY,row.getBenefitRef(),false);
        }
        row.setStatus(enabled ? PmtActivity.RUNNING : PmtActivity.PAUSED);
        DataScopeContext.executeWithoutScope(() -> activityMapper.updateById(row));
        return toVO(row);
    }

    private PmtActivity require(String fissionNo) {
        PmtActivity row = DataScopeContext.executeWithoutScope(() ->
                documentNumbers.loadOne(DocumentType.MARKETING_ACTIVITY, "PMT", "pmt_activity", activityMapper.selectOne(campaigns()
                        .eq(PmtActivity::getActivityNo, fissionNo).last("limit 1")), PmtActivity::getActivityNo, PmtActivity::setDocumentNo));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return row;
    }

    private CampaignVO toVO(PmtActivity c) {
        /*
         * **两个计数从台账现算。** 活动上不留快照：留了就是第二个真源，漏更新一处就长期偏差，
         * 并发还要加锁。活动是几十条级别，两次 COUNT 换「永远不会错」很划算。
         */
        long invited = countInvites(c.getActivityNo(), false);
        long converted = countInvites(c.getActivityNo(), true);
        return new CampaignVO(c.getActivityNo(), c.getName(), c.getBenefitType(), c.getBenefitRef(),
                nz(c.getInviterRewardCount()), nz(c.getInviteeRewardCount()),
                PmtActivity.RUNNING.equals(c.getStatus()),
                (int) invited, (int) converted,
                IsoTime.toIso(c.getCreatedAt())).withDocumentNo(c.getDocumentNo());
    }

    /**
     * C 端的「邀请有礼」（§3.1）。
     *
     * <p><b>只认在跑的活动，且只取一个</b>：同时开两场的话端上没法回答「我得几张」——
     * 取最新那一场，与运营端列表的排序同源。一场都没开就是 empty，端上整条入口不出现。
     */
    @Override
    public java.util.Optional<MyFissionVO> myFission(String userNo) {
        var enabled = list(true);
        if (enabled.isEmpty()) {
            return java.util.Optional.empty();
        }
        CampaignVO c = enabled.get(0);
        /*
         * 券模板的名字与面值**要说出来**：页面上写「各得 1 张券」等于没说。
         * **不带数据域**：`mkt_coupon` 是带域表，而调用方是 C 端用户（SELF 维度）——
         * 带上的话这条 SELECT 恒为空集，症状是「活动在、奖励说不出来」。
         */
        var coupon = DataScopeContext.executeWithoutScope(() ->
                couponMapper.selectOne(Wrappers.<MktCoupon>lambdaQuery()
                        .eq(MktCoupon::getCouponNo, c.couponNo())
                        .last("limit 1")));

        long mine = countMine(c.fissionNo(), userNo, false);
        long mineConverted = countMine(c.fissionNo(), userNo, true);
        return java.util.Optional.of(new MyFissionVO(
                c.fissionNo(), c.name(), c.inviterCount(), c.inviteeCount(),
                coupon == null ? "" : coupon.getTitle(),
                coupon == null || coupon.getFaceMinor() == null ? 0L : coupon.getFaceMinor(),
                coupon == null || coupon.getThresholdMinor() == null ? 0L : coupon.getThresholdMinor(),
                (int) mine, (int) mineConverted).withDocumentNo(c.documentNo()));
    }

    /**
     * 我邀到的人数。<b>不带数据域</b>：台账是平台级的，而 C 端用户是 SELF 维度 ——
     * 带上的话查出来恒为空集，而空集与「一个都没邀到」看起来一模一样。
     */
    private long countMine(String activityNo, String userNo, boolean convertedOnly) {
        if (userNo == null || userNo.isBlank()) {
            return 0;
        }
        return DataScopeContext.executeWithoutScope(() ->
                inviteMapper.selectCount(Wrappers.<PmtInvite>lambdaQuery()
                        .eq(PmtInvite::getActivityNo, activityNo)
                        .eq(PmtInvite::getInviterUserNo, userNo)
                        .isNotNull(convertedOnly, PmtInvite::getQualifyOrderNo)));
    }

    /** 台账计数。{@code convertedOnly} = 只数已回填首单的（= 转化）。 */
    private long countInvites(String activityNo, boolean convertedOnly) {
        return DataScopeContext.executeWithoutScope(() ->
                inviteMapper.selectCount(Wrappers.<PmtInvite>lambdaQuery()
                        .eq(PmtInvite::getActivityNo, activityNo)
                        .isNotNull(convertedOnly, PmtInvite::getQualifyOrderNo)));
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
