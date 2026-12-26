package ai.neargo.shop.promotion.api.ops;

import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.promotion.service.OpsCouponService;
import ai.neargo.shop.promotion.dto.CouponIssueVO;
import ai.neargo.shop.promotion.dto.CouponSaveCmd;
import ai.neargo.shop.promotion.dto.OpsCouponVO;
import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.promotion.dto.CouponVO;
import ai.neargo.shop.spi.platform.AuditLogPort;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;


/**
 * 平台端 · 营销治理（P-7.1）：优惠券。
 *
 * <p>此前平台对券零干预：商家发了一张面额超过商品价的券，运营只能去改数据库。现在有四类动作：
 * <ul>
 *   <li><b>停</b>（{@code status}）——出事时的止损手段，不改内容</li>
 *   <li><b>建 / 改</b>（{@code POST /ops/coupons}）——只建<b>平台券</b>（{@code funder=PLATFORM}）</li>
 *   <li><b>调预算</b>（{@code /ops/coupons/{no}/budget}）——建券时已经把
 *       「预算 ≥ 最大敞口」钉死了，这条端点是后续单独调整用</li>
 *   <li><b>发</b>（{@code issue} / {@code coupon-issues}）——只有 {@code SINGLE_USER}
 *       能真发到人手里，其余三种当场拒绝（见 {@code OpsCouponService.issue}）</li>
 * </ul>
 *
 * <p>暂停券**不影响已领到手的券**——那是用户已有的权益，
 * 平台单方面作废会引发比「多发了几张券」严重得多的纠纷。
 *
 * <p>商家活动的治理在新模型的 {@code OpsPromotionController}；旧活动（{@code mkt_campaign}）的
 * 四个接口已下线（TDD-旧活动接口下线）。
 */
@Profile("ops")
@RestController
@Validated
public class OpsMarketingController {

    private final OpsCouponService couponService;
    private final AuditLogPort auditLogPort;

    public OpsMarketingController(OpsCouponService couponService, AuditLogPort auditLogPort) {
        this.couponService = couponService;
        this.auditLogPort = auditLogPort;
    }

    /**
     * @param status  为空给全部；{@code ACTIVE} / {@code PAUSED} / {@code ENDED}
     * @param keyword 可选：券名包含，或券号完全相同
     */
    @GetMapping("/ops/coupons")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_READ + "')")
    public PageData<OpsCouponVO> coupons(@RequestParam(required = false) String status,
                                      @RequestParam(required = false) String keyword,
                                      @RequestParam(defaultValue = "false") boolean showArchived,
                                      @RequestParam(defaultValue = "1") long page,
                                      @RequestParam(defaultValue = "50") long size) {
        // 运营端列表页按 {records,total} 渲染 —— 返回裸数组会被当成空页
        return PageData.ofAll(couponService.list(status, keyword, showArchived), page,
                PageBounds.size(size, PageBounds.LIST_MAX));
    }

    /**
     * 建券 / 改券（平台券）。三条硬校验（TDD-营销预算前置）：折扣券必须填封顶、
     * 发行量必须 &gt;0、预算非零时必须 ≥ 敞口。{@code couponNo} 为空＝新建。
     */
    @PostMapping("/ops/coupons")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_UPDATE + "')")
    public OpsCouponVO saveCoupon(@RequestBody CouponSaveCmd cmd) {
        boolean isNew = cmd.couponNo() == null || cmd.couponNo().isBlank();
        OpsCouponVO vo = couponService.save(cmd, SecurityUtils.currentUserNo());
        auditLogPort.record(isNew ? "COUPON_CREATE" : "COUPON_UPDATE", vo.couponNo(),
                vo.name() + "｜" + vo.type());
        return vo;
    }

    /**
     * 改券预算。0 = 不限；不能改到低于已发放金额。
     *
     * <p>补这条端点之前，V21 的预算列、领券那条 UPDATE 里的闸门、页面上的预算进度条
     * <b>三样都在，唯独运营改不了它</b> —— 预算恒为 0，闸门永远不生效。
     */
    @PostMapping("/ops/coupons/{couponNo}/budget")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_UPDATE + "')")
    public OpsCouponVO setCouponBudget(@PathVariable String couponNo, @RequestBody BudgetReq req) {
        OpsCouponVO vo = couponService.setBudget(couponNo, req.budget() == null ? 0 : req.budget());
        auditLogPort.record("COUPON_BUDGET", couponNo, "预算改为 " + vo.budget() + " 分");
        return vo;
    }

    /** 改券状态。暂停即刻生效：券从领券中心消失，领取被拒。 */
    @PostMapping("/ops/coupons/{couponNo}/status")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_UPDATE + "')")
    public CouponVO setCouponStatus(@PathVariable String couponNo, @RequestBody StatusReq req) {
        CouponVO vo = couponService.setStatus(couponNo, req.status(), req.reason());
        auditLogPort.record("COUPON_STATUS", couponNo, req.status() + "｜" + req.reason());
        return vo;
    }

    /**
     * 主动发券（P-7.1.2）。客服的补偿券走同一条，所以**操作人必须留痕**（矩阵 §2.3）。
     *
     * <p>只有 {@code SINGLE_USER} 能真发 —— 其余三种在入口处就给不出收件人，
     * 返回 10501「还没做完」而不是 10400，理由见 {@code OpsCouponService.issue}。
     */
    @PostMapping("/ops/coupons/{couponNo}/issue")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_ISSUE + "')")
    public CouponIssueVO issueCoupon(@PathVariable String couponNo, @RequestBody IssueReq req) {
        String operator = SecurityUtils.currentUserNo();
        CouponIssueVO vo = couponService.issue(couponNo, req.target(), req.targetDesc(),
                req.userNo(), req.count() == null ? 0 : req.count(), operator);
        auditLogPort.record("COUPON_ISSUE", couponNo,
                "发放 " + vo.count() + " 张｜" + req.target() + "｜" + nz(req.targetDesc()));
        return vo;
    }

    /** 发放记录。留痕的**消费方** —— 没有它，记了也没人看得到 */
    @GetMapping("/ops/coupon-issues")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_READ + "')")
    public PageData<CouponIssueVO> couponIssues(@RequestParam(required = false) String couponNo,
                                                @RequestParam(defaultValue = "1") long page,
                                                @RequestParam(defaultValue = "50") long size) {
        return PageData.ofAll(couponService.issues(couponNo), page, PageBounds.size(size, PageBounds.LIST_MAX));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /*
     * 归档 = **软删除**，不是停用：停用的券还在列表里等着被恢复，
     * 归档的从默认列表消失。两者正交，一张券可以「已暂停 + 已归档」。
     * 业务数据与关联记录一条不动 —— 契约里禁止 delete*（工程约定 §10.6），
     * 因为运营端的「删」几乎总是「不想看见了」，而不是「这条数据错了」。
     */
    @PostMapping("/ops/coupons/{couponNo}/archive")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_UPDATE + "')")
    public java.util.Map<String, Object> archiveCoupon(@PathVariable String couponNo) {
        long at = couponService.setArchived(couponNo, true);
        auditLogPort.record("COUPON_ARCHIVE", couponNo, "归档");
        return java.util.Map.of("couponNo", couponNo, "archivedAt", at);
    }

    @PostMapping("/ops/coupons/{couponNo}/unarchive")
    @PreAuthorize("@perm.can('" + Perms.MARKETING_COUPON_UPDATE + "')")
    public java.util.Map<String, Object> unarchiveCoupon(@PathVariable String couponNo) {
        couponService.setArchived(couponNo, false);
        auditLogPort.record("COUPON_UNARCHIVE", couponNo, "恢复");
        return java.util.Map.of("couponNo", couponNo);
    }

    /**
     * @param userNo SINGLE_USER 时的收券人。**其余目标类型给不出它** ——
     *               ops-web 的「定向说明」是自由文本，所以那三种当场拒绝
     */
    public record IssueReq(String target, String targetDesc, String userNo, Integer count) {
    }

    /** 预算（分）。0 = 不限 */
    public record BudgetReq(Long budget) {
    }

    public record StatusReq(String status, String reason) {
    }
}
