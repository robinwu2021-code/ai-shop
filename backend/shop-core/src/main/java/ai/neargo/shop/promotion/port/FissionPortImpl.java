package ai.neargo.shop.promotion.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.mapper.PromotionMappers;
import ai.neargo.shop.promotion.service.FissionInviteService;
import ai.neargo.shop.promotion.service.impl.FissionServiceImpl;
import ai.neargo.shop.spi.marketing.FissionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** 见 {@link FissionPort}。 */
@Component
public class FissionPortImpl implements FissionPort {

    private static final Logger log = LoggerFactory.getLogger(FissionPortImpl.class);

    private final FissionInviteService inviteService;
    private final PromotionMappers.ActivityMapper activityMapper;

    public FissionPortImpl(FissionInviteService inviteService, PromotionMappers.ActivityMapper activityMapper) {
        this.inviteService = inviteService;
        this.activityMapper = activityMapper;
    }

    @Override
    public long couponReferences(String tenantNo, String couponNo) {
        return DataScopeContext.executeWithoutScope(() -> activityMapper.selectCount(
                FissionServiceImpl.campaigns()
                        .eq(PmtActivity::getTenantNo, tenantNo)
                        .eq(PmtActivity::getBenefitRef, couponNo)));
    }

    @Override
    public void onRegister(String inviterNo, String inviteeNo, String deviceId, String phoneTail) {
        if (inviterNo == null || inviterNo.isBlank()) {
            return;   // 自然注册，不是邀请
        }
        try {
            /*
             * **落到「当前启用的那个活动」上。** 同时启用多个的话取第一个 ——
             * 运营端的设计是同一时间只跑一个邀请有礼（`enabledOnly` 那个开关），
             * 这里不去发明「按什么规则挑一个」，那是产品决定。
             */
            PmtActivity running = DataScopeContext.executeWithoutScope(() -> activityMapper.selectOne(
                    FissionServiceImpl.campaigns().eq(PmtActivity::getStatus, PmtActivity.RUNNING)
                            .orderByDesc(PmtActivity::getId).last("limit 1")));
            if (running != null) {
                inviteService.record(running.getActivityNo(), inviterNo, inviteeNo, deviceId, phoneTail);
            }
        } catch (RuntimeException e) {
            // 失败不打断注册：让一次营销统计挡住用户注册，代价方向完全反了
            log.warn("[裂变] 记邀请失败 inviter={} invitee={}：{}", inviterNo, inviteeNo, e.toString());
        }
    }
}
