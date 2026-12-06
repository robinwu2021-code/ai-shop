package ai.neargo.shop.payclient;

import java.util.Optional;

/** Actual authorized source submission: freeze an original locally, then send it outside local locks. */
public interface PayServiceApplicationService {
    /**
     * 台湾 P0 S5b：支付商户只在首次写主体草稿时由 near-pay 建（{@code EntityProfileService.ensureMerchant}），
     * 两个旧 {@code apply} 入口先查这个主体在 near-pay 是否已有商户，有就原样返回、不再送申请。
     * 只查不建；near-pay 不可达时抛 {@code RESOURCE_DEPENDENCY_UNAVAILABLE}，不当成「没有商户」去重建。
     */
    Optional<PaySourceLinkApi.Result> existing(String entityNo);

    PaySourceLinkApi.Result apply(String entityNo,PayServiceApplyRequests.ApplyReq form,String realm,String actorNo);

    /** UME 迁移建档（TDD-UME迁移建档）：不带资料，只限 UME 导入主体；支付侧按固定事件号幂等 */
    PaySourceLinkApi.Result migrate(String entityNo,String actorNo);
}
