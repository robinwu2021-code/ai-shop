package ai.neargo.shop.marketing.attribution.impl;

import ai.neargo.shop.numbering.InvitationDocumentNumberReservationAdvisor;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.marketing.attribution.FissionInviteService;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.marketing.attribution.entity.MktAttributionRule;
import ai.neargo.shop.marketing.attribution.mapper.AttributionMappers.AttributionRuleMapper;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import ai.neargo.shop.marketing.coupon.CouponService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Set;

/**
 * 见 {@link FissionInviteService}。活动是 {@code pmt_activity} 的 FISSION 行，台账是 {@code pmt_invite}，
 * 都在会员营销库（TDD-会员营销库收敛 P6-F）；奖励仍发旧券（主库）。
 *
 * <p>记一次邀请跑在编号事务（主库，发券）里，邀请行单写会员营销库。已知取舍：券已发出而邀请行写入失败时，
 * 同一被邀请人重试会再发 —— 窗口只在写库异常时出现。
 */
@Service
public class FissionInviteServiceImpl implements FissionInviteService {
    private CoreMarketingDocumentNumbers documentNumbers;
    @org.springframework.beans.factory.annotation.Autowired
    public void setDocumentNumbers(CoreMarketingDocumentNumbers documentNumbers) {
        this.documentNumbers = documentNumbers;
    }


    private static final Logger log = LoggerFactory.getLogger(FissionInviteServiceImpl.class);

    /** 新客因子，与 AttributionRuleServiceImpl 的 FACTORS 同一套取值 */
    private static final String F_DEVICE = "DEVICE";
    private static final String F_PHONE = "PHONE";

    private final InviteMapper inviteMapper;
    private final ActivityMapper activityMapper;
    private final AttributionRuleMapper ruleMapper;
    private final CouponService couponService;

    public FissionInviteServiceImpl(InviteMapper inviteMapper,
                                    ActivityMapper activityMapper,
                                    AttributionRuleMapper ruleMapper,
                                    CouponService couponService) {
        this.inviteMapper = inviteMapper;
        this.activityMapper = activityMapper;
        this.ruleMapper = ruleMapper;
        this.couponService = couponService;
    }

    @Override
    public void record(String fissionNo, String inviterNo, String inviteeNo,
                       String deviceId, String phoneTail) {
        if (blank(fissionNo) || blank(inviterNo) || blank(inviteeNo)) {
            return;
        }
        PmtActivity campaign = InvitationDocumentNumberReservationAdvisor.hasSnapshot()
                ? InvitationDocumentNumberReservationAdvisor.currentCampaign()
                        .filter(selected -> fissionNo.equals(selected.getActivityNo())).orElse(null)
                : DataScopeContext.executeWithoutScope(() ->
                activityMapper.selectOne(FissionServiceImpl.campaigns()
                        .eq(PmtActivity::getActivityNo, fissionNo).last("limit 1")));
        if (campaign == null || !PmtActivity.RUNNING.equals(campaign.getStatus())) {
            return;
        }
        int upperBound = Math.addExact(Math.max(0, nz(campaign.getInviterRewardCount())),
                Math.max(0, nz(campaign.getInviteeRewardCount())));
        documentNumbers.transaction(java.util.Map.of(DocumentType.MARKETING_USER_COUPON, upperBound), () -> {
            recordNumbered(fissionNo, inviterNo, inviteeNo, deviceId, phoneTail, campaign);
            return null;
        });
    }

    private void recordNumbered(String fissionNo, String inviterNo, String inviteeNo,
            String deviceId, String phoneTail, PmtActivity campaign) {
        /*
         * **自己邀自己直接不落行。** 它不是「非新客」那一类（那类要落行让运营看得见），
         * 而是压根不成立的一次邀请 —— 落进去只会让 invitedCount 虚高。
         */
        if (inviterNo.equals(inviteeNo)) {
            return;
        }
        /*
         * **幂等靠先查一次 + 唯一键兜底**，两道都要：
         * 先查挡住绝大多数重复（省掉一次异常），唯一键挡住并发那一次 ——
         * 只有前者的话，同一个人同时点两下邀请链接会落两行、发两次奖。
         */
        boolean exists = DataScopeContext.executeWithoutScope(() ->
                inviteMapper.exists(Wrappers.<PmtInvite>lambdaQuery()
                        .eq(PmtInvite::getActivityNo, fissionNo)
                        .eq(PmtInvite::getInviteeUserNo, inviteeNo)));
        if (exists) {
            return;
        }

        boolean isNew = isNewUser(deviceId, phoneTail);
        PmtInvite row = new PmtInvite();
        row.setActivityNo(fissionNo);
        row.setInviterUserNo(inviterNo);
        row.setInviteeUserNo(inviteeNo);
        row.setDeviceId(deviceId);
        row.setPhoneTail(phoneTail);
        row.setIsNewUser(isNew ? 1 : 0);
        row.setStatus(isNew ? PmtInvite.INVITED : PmtInvite.INVALID);
        row.setInvalidReason(isNew ? null : PmtInvite.NOT_NEW_USER);

        /*
         * **非新客照样落行、但不发奖**（表结构注释里的原话）。
         * 不落行的话，运营只会看到一个莫名其妙偏低的 invitedCount，
         * 而「邀了 100 个只有 3 个算数」这件事在数据里看不见。
         */
        if (isNew) {
            grantReward(campaign, row);
        }
        try {
            DataScopeContext.executeWithoutScope(() -> inviteMapper.insert(row));
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // 并发下的第二次：唯一键 uk_pmt_invite_invitee 挡住了，这不是异常情况
            log.debug("[裂变] 重复邀请被唯一键挡下 fission={} invitee={}", fissionNo, inviteeNo);
        }
    }

    /**
     * 发奖。**失败只记不抛** —— 表结构给 reward_error 留了一列就是为此：
     * 券停用、预算耗尽都是常态，让它去回滚一次已经完成的注册，代价方向完全反了。
     */
    private void grantReward(PmtActivity campaign, PmtInvite row) {
        if (!PmtActivity.BENEFIT_COUPON.equals(campaign.getBenefitType())
                || blank(campaign.getBenefitRef())) {
            return;
        }
        try {
            int inviter = nz(campaign.getInviterRewardCount());
            int invitee = nz(campaign.getInviteeRewardCount());
            for (int i = 0; i < inviter; i++) {
                couponService.grantTo(row.getInviterUserNo(), campaign.getBenefitRef());
            }
            for (int i = 0; i < invitee; i++) {
                couponService.grantTo(row.getInviteeUserNo(), campaign.getBenefitRef());
            }
            if (inviter + invitee > 0) {
                row.setStatus(PmtInvite.REWARDED);
                row.setRewardType(PmtActivity.BENEFIT_COUPON);
                row.setRewardRef(campaign.getBenefitRef());
                row.setRewardedAt(java.time.LocalDateTime.now());
            }
        } catch (RuntimeException e) {
            row.setStatus(PmtInvite.INVITED);
            // 截断到列宽（255）：写不进去的话这一列就永远是空的，而它是唯一的线索
            String msg = String.valueOf(e.getMessage());
            row.setRewardError(msg.length() > 200 ? msg.substring(0, 200) : msg);
            log.warn("[裂变] 发奖失败 fission={} inviter={} 券={} 原因={}",
                    campaign.getActivityNo(), row.getInviterUserNo(), campaign.getBenefitRef(), msg);
        }
    }

    /**
     * 新客判定。**因子由运营配**（归因规则里的 newUserFactors，取值 DEVICE / PHONE）——
     * 不是我在这里写死一套。
     *
     * <p>「一个因子都没选 = 所有人都是新客」这件事在配置那一层就被
     * {@code ATTRIBUTION_FACTOR_REQUIRED} 拦住了，所以这里读到空集时
     * **按不是新客处理**（不发奖），而不是反过来 —— 配置缺失时宁可少发，
     * 不可无限发。
     */
    private boolean isNewUser(String deviceId, String phoneTail) {
        Set<String> factors = factors();
        if (factors.isEmpty()) {
            return false;
        }
        if (factors.contains(F_DEVICE) && !blank(deviceId) && seenBefore(
                Wrappers.<PmtInvite>lambdaQuery().eq(PmtInvite::getDeviceId, deviceId))) {
            return false;
        }
        if (factors.contains(F_PHONE) && !blank(phoneTail) && seenBefore(
                Wrappers.<PmtInvite>lambdaQuery().eq(PmtInvite::getPhoneTail, phoneTail))) {
            return false;
        }
        return true;
    }

    private boolean seenBefore(com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<PmtInvite> w) {
        return Boolean.TRUE.equals(DataScopeContext.executeWithoutScope(() -> inviteMapper.exists(w)));
    }

    private Set<String> factors() {
        MktAttributionRule rule = DataScopeContext.executeWithoutScope(() ->
                ruleMapper.selectOne(Wrappers.<MktAttributionRule>lambdaQuery()
                        .eq(MktAttributionRule::getRuleKey, MktAttributionRule.MAIN).last("limit 1")));
        String raw = rule == null ? null : rule.getNewUserFactors();
        if (blank(raw)) {
            return Set.of();
        }
        return Set.copyOf(List.of(raw.split(",")).stream().map(String::trim)
                .filter(x -> !x.isEmpty()).toList());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.MEMBER_MARKETING_TX_MANAGER)
    public void onFirstOrder(String userNo, String orderNo) {
        if (blank(userNo) || blank(orderNo)) {
            return;
        }
        /*
         * **只回填还没有首单的行。** 第二单不该覆盖第一单 —— 那会把「转化」
         * 悄悄变成「最近一单」，而两者在报表上长得一模一样。
         */
        List<PmtInvite> rows = DataScopeContext.executeWithoutScope(() ->
                inviteMapper.selectList(Wrappers.<PmtInvite>lambdaQuery()
                        .eq(PmtInvite::getInviteeUserNo, userNo)
                        .isNull(PmtInvite::getQualifyOrderNo)));
        for (PmtInvite row : rows) {
            row.setQualifyOrderNo(orderNo);
            row.setQualifiedAt(java.time.LocalDateTime.now());
            DataScopeContext.executeWithoutScope(() -> inviteMapper.updateById(row));
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
