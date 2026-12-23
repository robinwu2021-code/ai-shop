package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.promotion.service.FissionRewardService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 见 {@link FissionRewardService}。进度全在 {@code pmt_invite} 上：付清记下首单，任务按首单付清时间挑到期的行。
 *
 * <p>防重分两层：发出后行状态变成 REWARDED，不再被挑中；券已发出而状态没写成时，重试带着同一个键，
 * {@link CouponGrantService#reward} 认得出来。改动前登记的行 {@code reward_on} 是 REGISTER，从不被挑中。
 */
@Service
public class FissionRewardServiceImpl implements FissionRewardService {

    private static final Logger log = LoggerFactory.getLogger(FissionRewardServiceImpl.class);
    /** 发不出多半是券停用或超量，要等人处理，不必每小时都试 */
    private static final Duration RETRY_AFTER = Duration.ofHours(6);
    private static final int ERROR_MAX = 200;

    private final InviteMapper invites;
    private final ActivityMapper activities;
    private final CouponGrantService coupons;
    private final Duration rewardAfter;

    public FissionRewardServiceImpl(InviteMapper invites, ActivityMapper activities, CouponGrantService coupons,
            @Value("${shop.fission.reward-after-days:7}") int rewardAfterDays) {
        this.invites = invites;
        this.activities = activities;
        this.coupons = coupons;
        this.rewardAfter = Duration.ofDays(rewardAfterDays);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void onOrderPaid(String inviteeNo, String orderNo, long paidAtMs) {
        LocalDateTime paidAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(paidAtMs), ZoneOffset.UTC);
        DataScopeContext.executeWithoutScope(() -> {
            for (PmtInvite row : lockOpen(inviteeNo)) {
                if (!earlier(paidAt, orderNo, row)) {
                    continue;
                }
                // 更早的一张才是首单：连同后来那张的退款结论一起换掉
                invites.update(Wrappers.<PmtInvite>lambdaUpdate().eq(PmtInvite::getId, row.getId())
                        .set(PmtInvite::getFirstPaidOrderNo, orderNo)
                        .set(PmtInvite::getFirstPaidAt, paidAt)
                        .set(PmtInvite::getStatus, PmtInvite.QUALIFIED)
                        .set(PmtInvite::getInvalidReason, null));
            }
            return null;
        });
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void onOrderFullyRefunded(String inviteeNo, String orderNo) {
        LocalDateTime now = now();
        DataScopeContext.executeWithoutScope(() -> {
            for (PmtInvite row : lockOpen(inviteeNo)) {
                // 满期限后才退的不影响：奖励已经挣到了，只是任务可能还没跑到
                if (orderNo.equals(row.getFirstPaidOrderNo()) && row.getFirstPaidAt().plus(rewardAfter).isAfter(now)) {
                    invites.update(Wrappers.<PmtInvite>lambdaUpdate().eq(PmtInvite::getId, row.getId())
                            .set(PmtInvite::getStatus, PmtInvite.INVALID)
                            .set(PmtInvite::getInvalidReason, PmtInvite.FIRST_ORDER_REFUNDED));
                }
            }
            return null;
        });
    }

    /** 这位好友还没有发奖结论的邀请（首单退掉的也在内：可能还有更早付清的单没到） */
    private List<PmtInvite> lockOpen(String inviteeNo) {
        return invites.selectList(Wrappers.<PmtInvite>lambdaQuery()
                .eq(PmtInvite::getInviteeUserNo, inviteeNo)
                .eq(PmtInvite::getRewardOn, PmtInvite.REWARD_ON_FIRST_PAID)
                .and(w -> w.in(PmtInvite::getStatus, PmtInvite.INVITED, PmtInvite.QUALIFIED)
                        .or().eq(PmtInvite::getInvalidReason, PmtInvite.FIRST_ORDER_REFUNDED))
                .last("FOR UPDATE"));
    }

    /** 合并支付的几张单付清时间相同，按单号取小的，结果与到达先后无关 */
    private static boolean earlier(LocalDateTime paidAt, String orderNo, PmtInvite row) {
        if (row.getFirstPaidAt() == null) {
            return true;
        }
        int byTime = paidAt.compareTo(row.getFirstPaidAt());
        return byTime < 0 || byTime == 0 && orderNo.compareTo(row.getFirstPaidOrderNo()) < 0;
    }

    @Override
    public Result grantDue(int limit) {
        return DataScopeContext.executeWithoutScope(() -> {
            LocalDateTime now = now();
            // 没失败过的重试时间为空，排在最前，不会被一直发不出的挡住
            List<PmtInvite> due = invites.selectList(Wrappers.<PmtInvite>lambdaQuery()
                    .eq(PmtInvite::getRewardOn, PmtInvite.REWARD_ON_FIRST_PAID)
                    .eq(PmtInvite::getStatus, PmtInvite.QUALIFIED)
                    .le(PmtInvite::getFirstPaidAt, now.minus(rewardAfter))
                    .and(w -> w.isNull(PmtInvite::getRewardRetryAt).or().le(PmtInvite::getRewardRetryAt, now))
                    .orderByAsc(PmtInvite::getRewardRetryAt, PmtInvite::getId)
                    .last("LIMIT " + limit));
            int granted = 0;
            for (PmtInvite row : due) {
                if (grant(row, now)) {
                    granted++;
                }
            }
            return new Result(granted, due.size() - granted);
        });
    }

    private boolean grant(PmtInvite row, LocalDateTime now) {
        PmtActivity campaign;
        try {
            campaign = campaignOf(row);
            // 双方的键不同；键里带好友编号，邀请人邀了几个就得几份
            coupons.reward(row.getInviterUserNo(), campaign.getBenefitRef(), nz(campaign.getInviterRewardCount()),
                    row.getActivityNo(), "INVITER:" + row.getInviteeUserNo());
            coupons.reward(row.getInviteeUserNo(), campaign.getBenefitRef(), nz(campaign.getInviteeRewardCount()),
                    row.getActivityNo(), "INVITEE:" + row.getInviteeUserNo());
        } catch (RuntimeException e) {
            String reason = String.valueOf(e.getMessage());
            invites.update(Wrappers.<PmtInvite>lambdaUpdate().eq(PmtInvite::getId, row.getId())
                    .set(PmtInvite::getRewardError, reason.substring(0, Math.min(reason.length(), ERROR_MAX)))
                    .set(PmtInvite::getRewardRetryAt, now.plus(RETRY_AFTER)));
            log.warn("[裂变] 发奖失败，{} 后重试 activity={} invitee={} 原因={}",
                    RETRY_AFTER, row.getActivityNo(), row.getInviteeUserNo(), reason);
            return false;
        }
        invites.update(Wrappers.<PmtInvite>lambdaUpdate().eq(PmtInvite::getId, row.getId())
                .set(PmtInvite::getStatus, PmtInvite.REWARDED)
                .set(PmtInvite::getRewardType, PmtActivity.BENEFIT_COUPON)
                .set(PmtInvite::getRewardRef, campaign.getBenefitRef())
                .set(PmtInvite::getRewardedAt, LocalDateTime.now())
                .set(PmtInvite::getRewardError, null)
                .set(PmtInvite::getRewardRetryAt, null));
        return true;
    }

    /** 活动停用了也照发：好友是在活动进行时登记的 */
    private PmtActivity campaignOf(PmtInvite row) {
        PmtActivity campaign = activities.selectOne(FissionServiceImpl.campaigns()
                .eq(PmtActivity::getActivityNo, row.getActivityNo()).last("LIMIT 1"));
        if (campaign == null || !PmtActivity.BENEFIT_COUPON.equals(campaign.getBenefitType())
                || campaign.getBenefitRef() == null || campaign.getBenefitRef().isBlank()) {
            throw new IllegalStateException("活动不存在或没有配置奖励券");
        }
        return campaign;
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
