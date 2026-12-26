package ai.neargo.shop.merchant.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.merchant.service.MerchantGovernService;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.approval.StoreOpeningApprovalSubject;
import ai.neargo.shop.spi.approval.ApprovalPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.merchant.service.StoreOperationalReviewService.ReviewVO;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.RequestBody;
import ai.neargo.shop.spi.platform.AuditLogPort;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台端 · 门店档案（P-11.2.1，TDD-运营端门店与商品治理）。
 *
 * <p><b>只读为主</b>：门店资料、价格、库存运营一律不改 —— 平台的边界是
 * 「裁、定、兜」，不替商家运营。仅有的写动作是解除强制下线（{@link #restore}），
 * 压下那一侧走违规处置（{@code POST /ops/merchant/violations}，
 * {@code action=STORE_OFFLINE}）—— 处置动作与留痕必须是同一次提交。
 *
 * <p>门店的**经营数据**不在这里：{@code MerchantOrderService} 在 trade 域
 * （兄弟模块够不着），见 {@code OpsStoreStatsController}，前端合并展示。
 */
@Profile("ops")
@RestController
@Validated
public class OpsStoreController {

    private final MerchantGovernService governService;
    private final StoreOperationalReviewService operationalReviews;
    private ObjectProvider<ApprovalPort> approvals;

    @Autowired(required = false)
    public void setApprovals(ObjectProvider<ApprovalPort> value) {
        this.approvals = value;
    }
    private final AuditLogPort auditLogPort;
    private final ai.neargo.shop.merchant.service.StoreFulfillmentService fulfillmentService;

    public OpsStoreController(MerchantGovernService governService, AuditLogPort auditLogPort,
                              ai.neargo.shop.merchant.service.StoreFulfillmentService fulfillmentService,
                              StoreOperationalReviewService operationalReviews) {
        this.governService = governService;
        this.operationalReviews = operationalReviews;
        this.auditLogPort = auditLogPort;
        this.fulfillmentService = fulfillmentService;
    }

    /** Explicit operating admission; entity qualification and payment onboarding are separate. */
    @GetMapping("/ops/stores/{storeNo}/operational-review")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public ReviewVO operationalReview(@PathVariable String storeNo) {
        return operationalReviews.read(storeNo);
    }

    @PostMapping("/ops/stores/{storeNo}/operational-review/submit")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_APPLY_AUDIT + "')")
    public ReviewVO submitOperationalReview(@PathVariable String storeNo) {
        return operationalReviews.submit(storeNo);
    }

    @PostMapping("/ops/stores/{storeNo}/operational-review/decide")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_APPLY_AUDIT + "')")
    public ReviewVO decideOperationalReview(
            @PathVariable String storeNo, @Valid @RequestBody OperationalDecisionReq req) {
        var port = approvals == null ? null : approvals.getIfAvailable();
        if (port != null && port.enabled(StoreOpeningApprovalSubject.SUBJECT_TYPE)) {
            // 接入审批后在这里直接决定会绕过审批中心（T1）
            throw BizException.of(ErrorCode.APPROVAL_IN_OPSKIT);
        }
        return operationalReviews.decide(storeNo,req.approved(),req.reason());
    }
    public record OperationalDecisionReq(@NotNull Boolean approved,
            @NotBlank @Size(max=500) String reason) {}

    /**
     * 商家履约配置（方案 v4，P0 只读）：门店 × 送货方式矩阵。
     * 运营接到履约投诉时的第一入口 —— 先看这家店到底开了哪几路，再谈处置。
     */
    @GetMapping("/ops/merchant/fulfillment")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public java.util.List<ai.neargo.shop.merchant.service.StoreFulfillmentService.StoreFulfillmentVO> fulfillment(
            @RequestParam @NotBlank String merchantNo) {
        return fulfillmentService.byMerchant(merchantNo);
    }

    /**
     * 跨主体门店检索。带 {@code merchantNo} 就是「该主体的全部门店」——
     * 商家详情抽屉与独立检索页共用这一条。<b>含停用的</b>：治理视角更不能看不见。
     */
    /**
     * 锁路 / 解锁（P2）。**用锁不用删**：商家配置原样保留，处置结束一键恢复。
     * 锁着时买家侧不可选、商家侧置灰不可自行打开。
     */
    @PostMapping("/ops/store/channel/lock")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_FULFILLMENT_UPDATE + "')")
    public java.util.Map<String, Object> lockChannel(@Valid @RequestBody ChannelReq req) {
        String storeNo = req.storeNo();
        String channel = req.channel();
        fulfillmentService.setLocked(storeNo, channel, true);
        auditLogPort.record("CHANNEL_LOCK", storeNo + ":" + channel,
                req.reason() == null ? "锁路" : "锁路：" + req.reason(), true);
        return java.util.Map.of("storeNo", storeNo, "channel", channel, "locked", true);
    }

    @PostMapping("/ops/store/channel/unlock")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_FULFILLMENT_UPDATE + "')")
    public java.util.Map<String, Object> unlockChannel(@Valid @RequestBody ChannelReq req) {
        String storeNo = req.storeNo();
        String channel = req.channel();
        fulfillmentService.setLocked(storeNo, channel, false);
        auditLogPort.record("CHANNEL_UNLOCK", storeNo + ":" + channel, "解锁", true);
        return java.util.Map.of("storeNo", storeNo, "channel", channel, "locked", false);
    }

    /** 门店号与送货方式都在请求体里（09-API设计 §0.6）；{@code reason} 只有锁路时用。 */
    public record ChannelReq(@NotBlank @Size(max = 64) String storeNo,
                             @NotBlank @Size(max = 32) String channel, String reason) {
    }

    /** 只带门店号的写请求体（路径不放编号，09-API设计 §0.6）。 */
    public record StoreNoReq(@NotBlank @Size(max = 64) String storeNo) {
    }

    @GetMapping("/ops/stores")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public PageData<MerchantGovernService.StoreGovernVO> stores(
            @RequestParam(required = false) String merchantNo,
            @RequestParam(required = false) String chainNo,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String lifecycle,
            @RequestParam(required = false) String businessState,
            @RequestParam(required = false) Boolean offline,
            @RequestParam(required = false) Boolean acceptingOrders,
            @RequestParam(required = false) String businessMode,
            @RequestParam(required = false) String communityNo,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) @jakarta.validation.constraints.Pattern(regexp = "[0-9]{8}") String loginCode,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        // 旧参数 status 过渡期按生命周期收（09-API设计 §7）；两个都带以 lifecycle 为准
        String life = lifecycle != null && !lifecycle.isBlank() ? lifecycle : status;
        // 按门店代码查（19 号方案 O1）：走关键字那条匹配，门店代码与门店号、店名不会撞（8 位纯数字）
        if (loginCode != null && !loginCode.isBlank()) keyword = loginCode;
        return governService.searchStores(merchantNo, chainNo,
                new MerchantGovernService.StoreStateFilter(life, businessState, offline, acceptingOrders),
                businessMode, communityNo, keyword, page, PageBounds.size(size, 100));
    }

    /**
     * 运营停业 / 恢复营业（09-API设计 §7，O-D2-10/11）。路径不带编号（09 §0.6）：门店号在请求体里。
     * 原因必填并留痕（critical）—— 它改变一家店能不能卖。
     */
    @PostMapping("/ops/store/business-state")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_BAN + "')")
    public MerchantGovernService.StoreGovernVO businessState(@Valid @RequestBody BusinessStateReq req) {
        var vo = governService.setBusinessState(req.storeNo(), req.state(), req.reason(),
                SecurityUtils.currentUserNo());
        auditLogPort.record("STORE_BUSINESS_STATE", req.storeNo(), req.state() + "：" + req.reason(), true);
        return vo;
    }

    public record BusinessStateReq(@NotBlank @Size(max = 64) String storeNo,
                                   @NotBlank @jakarta.validation.constraints.Pattern(regexp = "OPEN|PAUSED") String state,
                                   @NotBlank @Size(max = 500) String reason) {
    }

    /**
     * 关店（09-API设计 §7，O-D2-14）：终态。前置检查未完成订单 / 售后，不过返回 70111 + 检查项清单。
     * P1 后接双人复核（O-D9-25）。
     */
    @PostMapping("/ops/store/close")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_BAN + "')")
    public MerchantGovernService.StoreGovernVO close(@Valid @RequestBody CloseReq req) {
        var vo = governService.closeStore(req.storeNo(), req.reason(), SecurityUtils.currentUserNo());
        auditLogPort.record("STORE_CLOSE", req.storeNo(),
                req.reason() == null || req.reason().isBlank() ? "关店" : "关店：" + req.reason(), true);
        return vo;
    }

    public record CloseReq(@NotBlank @Size(max = 64) String storeNo, @Size(max = 500) String reason) {
    }

    /** 门店详情：门面 + 配送规则 + 经营模式 + 收款商户号。 */
    @GetMapping("/ops/store")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public MerchantGovernService.StoreDetailVO storeDetail(@RequestParam @NotBlank String storeNo) {
        return governService.storeDetail(storeNo);
    }

    /**
     * 解除门店强制下线（只清 offline_violation_no），恢复被平台压下的货架行。
     * 商家在处置期间自主下架的商品不动。
     */
    @PostMapping("/ops/store/restore")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_BAN + "')")
    public MerchantGovernService.StoreGovernVO restore(@Valid @RequestBody StoreNoReq req) {
        String storeNo = req.storeNo();
        var vo = governService.restoreStore(storeNo, SecurityUtils.currentUserNo());
        // 解除与压下同样要留痕：critical —— 它改变一家店能不能卖
        auditLogPort.record("STORE_RESTORE", storeNo, "解除门店强制下线", true);
        return vo;
    }
}
