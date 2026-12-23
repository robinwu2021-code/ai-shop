package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.entity.MktAttributionRule;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtInvite;
import ai.neargo.shop.promotion.mapper.AttributionMappers.AttributionRuleMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.InviteMapper;
import ai.neargo.shop.promotion.service.FissionInviteService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 见 {@link FissionInviteService}。活动是 {@code pmt_activity} 的 FISSION 行，台账是 {@code pmt_invite}，
 * 都在会员营销库（TDD-会员营销库收敛 P6-F），奖励券也在那里。
 *
 * <p>登记时只记关系，不发奖；奖励由 {@link FissionRewardServiceImpl} 在好友首单付清满期限后发。
 */
@Service
public class FissionInviteServiceImpl implements FissionInviteService {

    private static final Logger log = LoggerFactory.getLogger(FissionInviteServiceImpl.class);

    /** 新客因子，与 AttributionRuleServiceImpl 的 FACTORS 同一套取值 */
    private static final String F_DEVICE = "DEVICE";
    private static final String F_PHONE = "PHONE";

    private final InviteMapper inviteMapper;
    private final ActivityMapper activityMapper;
    private final AttributionRuleMapper ruleMapper;

    public FissionInviteServiceImpl(InviteMapper inviteMapper,
                                    ActivityMapper activityMapper,
                                    AttributionRuleMapper ruleMapper) {
        this.inviteMapper = inviteMapper;
        this.activityMapper = activityMapper;
        this.ruleMapper = ruleMapper;
    }

    @Override
    public void record(String fissionNo, String inviterNo, String inviteeNo,
                       String deviceId, String phoneTail) {
        if (blank(fissionNo) || blank(inviterNo) || blank(inviteeNo)) {
            return;
        }
        PmtActivity campaign = DataScopeContext.executeWithoutScope(() ->
                activityMapper.selectOne(FissionServiceImpl.campaigns()
                        .eq(PmtActivity::getActivityNo, fissionNo).last("limit 1")));
        if (campaign == null || !PmtActivity.RUNNING.equals(campaign.getStatus())) {
            return;
        }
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
         * 只有前者的话，同一个人同时点两下邀请链接会落两行。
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
        row.setRewardOn(PmtInvite.REWARD_ON_FIRST_PAID);

        /*
         * **非新客照样落行、但不发奖**（表结构注释里的原话）。
         * 不落行的话，运营只会看到一个莫名其妙偏低的 invitedCount，
         * 而「邀了 100 个只有 3 个算数」这件事在数据里看不见。
         */
        try {
            DataScopeContext.executeWithoutScope(() -> inviteMapper.insert(row));
        } catch (DuplicateKeyException e) {
            // 并发下的第二次：唯一键 uk_pmt_invite_invitee 挡住了，这不是异常情况
            log.debug("[裂变] 重复邀请被唯一键挡下 fission={} invitee={}", fissionNo, inviteeNo);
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

    private boolean seenBefore(LambdaQueryWrapper<PmtInvite> w) {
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
            row.setQualifiedAt(LocalDateTime.now());
            DataScopeContext.executeWithoutScope(() -> inviteMapper.updateById(row));
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
