package ai.neargo.shop.portal.biz;

import ai.neargo.shop.common.Phones;
import ai.neargo.shop.commercebridge.MemberQueryScopeAuthority;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.member.dto.MemberVOs.MemberDetailVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import ai.neargo.shop.member.dto.MemberVOs.MemberStatsVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.service.MemberService;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.member.dto.MemberVOs.MergePreviewVO;
import ai.neargo.shop.member.dto.MemberVOs.TagVO;
import ai.neargo.shop.member.service.MemberTagService;
import ai.neargo.shop.member.dto.MemberVOs;
import ai.neargo.shop.member.service.MemberReachService;
import ai.neargo.shop.member.service.ScheduledReachService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.validation.annotation.Validated;
import ai.neargo.shop.member.service.MemberAudienceService;
import ai.neargo.shop.member.dto.MemberVOs.AudiencePreviewVO;
import ai.neargo.shop.member.dto.MemberVOs.BatchTagVO;
import ai.neargo.shop.member.dto.MemberVOs.SegmentDetailVO;
import ai.neargo.shop.member.dto.MemberVOs.TagUsageVO;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.member.dto.MemberVOs.MemberSettingVO;
import ai.neargo.shop.member.dto.MemberVOs.SegmentVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商家侧会员（P1：名单 / 统计 / 详情）。
 *
 * <p><b>权限沿用 {@code biz:customer}</b>（客户资产）：会员就是「我的客户」那一页的升级版，
 * 新造一个码只会让每个角色都要重新配一遍。店员没有这个码 —— 那台共用手机就在柜台上。
 *
 * <p>控制器只做「取参数、判权、调 service、拼 VO」。会员、标签、人群、口径都在同一屏里操作，
 * 所以它们在同一个控制器（按权限与使用者切，不按资源切）。
 */
@Profile("api")
@Validated
@RestController
public class BizMemberController {

    private final MemberService memberService;
    private final MemberTagService tagService;

    private final ai.neargo.shop.member.service.MemberSegmentService segmentService;
    private final MemberReachService reachService;
    private final ScheduledReachService scheduledReach;
    private final MemberAudienceService audienceService;
    private final MerchantQueryPort merchantQuery;
    private final MemberQueryScopeAuthority queryScope;

    public BizMemberController(MemberService memberService, MemberTagService tagService,
                               ai.neargo.shop.member.service.MemberSegmentService segmentService,
                               MemberReachService reachService, ScheduledReachService scheduledReach,
                               MemberAudienceService audienceService,
                               MerchantQueryPort merchantQuery,
                               MemberQueryScopeAuthority queryScope) {
        this.queryScope = queryScope;
        this.merchantQuery = merchantQuery;
        this.segmentService = segmentService;
        this.reachService = reachService;
        this.scheduledReach = scheduledReach;
        this.audienceService = audienceService;
        this.memberService = memberService;
        this.tagService = tagService;
    }

    /**
     * 会员列表。
     *
     * <p><b>按手机号查必须给完整号</b> —— 前缀模糊会把会员库变成一本通讯录。
     * 门店维度：主体开了「按门店经营」时端上必须传 {@code storeNo}，
     * 否则四个数字与列表按主体算，而他看的是一家店。
     *
     * @param gradeCode 商家发布的等级编码
     * @param ungraded  true = 只要没有等级的，不能与 {@code gradeCode} 同时给
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/members")
    public PageData<MemberVO> members(@RequestParam(required = false) String storeNo,
                                      @RequestParam(required = false) String level,
                                      @RequestParam(required = false) String source,
                                      @RequestParam(required = false) String status,
                                      @RequestParam(required = false) String phone,
                                      @RequestParam(required = false) String tagNos,
                                      @RequestParam(required = false) Long lastOrderBefore,
                                      @RequestParam(required = false) Long lastOrderAfter,
                                      @RequestParam(required = false) Long spentMin,
                                      @RequestParam(required = false) Long spentMax,
                                      @RequestParam(required = false) Integer idleDays,
                                      @RequestParam(required = false) @Size(min = 1, max = 32) String gradeCode,
                                      @RequestParam(defaultValue = "false") boolean ungraded,
                                      @RequestParam(defaultValue = "1") long page,
                                      @RequestParam(defaultValue = "20") long size) {
        if (gradeCode != null && ungraded) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return noScope(() -> {
            queryScope.require(storeNo);
            return memberService.list(BizContext.requireMerchantNo(),
                    new MemberQuery(storeNo, level, source, status, phone, split(tagNos),
                            lastOrderBefore, lastOrderAfter, spentMin, spentMax, page, size, null, null, idleDays,
                            gradeCode, ungraded));
        });
    }

    /** 四层人数 + 可触达 + 本月新增。数字即入口，端上点一个就按那一层筛 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/members/stats")
    public MemberStatsVO stats(@RequestParam(required = false) String storeNo) {
        return noScope(() -> {
            queryScope.require(storeNo);
            return memberService.stats(BizContext.requireMerchantNo(), storeNo);
        });
    }

    /** 详情：各店往来 + 来源轨迹（谁发的链接、哪个员工录的）+ 标签与备注 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/members/{memberNo}")
    public MemberDetailVO detail(@PathVariable String memberNo) {
        return noScope(() -> {
            queryScope.require(null); // 详情是会员在各店的往来，与不带门店的列表同口径
            return memberService.detail(BizContext.requireMerchantNo(), memberNo)
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        });
    }

    // ---------------------------------------------------------------- 录入与标签（P2）

    /**
     * 手工录入一个手机号。
     *
     * <p>本人还没在平台出现过时记为**线索**：<b>不可触达、不进任何受众</b> ——
     * 录入手机号不等于拿到推送许可。端上要在**保存之前**把这句说清楚，
     * 否则他会以为发不出去是功能坏了。
     *
     * <p>已存在就返回那一条并把备注并进去，不报错 —— 店员重复录入是常态。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/members")
    public MemberVO enroll(@jakarta.validation.Valid @RequestBody EnrollReq req) {
        return noScope(() -> {
            BizContext ctx = BizContext.current();
            String store = req.storeNo() != null ? req.storeNo() : ctx.currentStoreNo();
            requireMemberPhone(req.phone(), store);
            var m = memberService.enroll(BizContext.requireMerchantNo(), req.phone(), req.remark(),
                    req.tagNos(), req.storeNo() != null ? req.storeNo() : ctx.currentStoreNo(),
                    SecurityUtils.currentUserNo());
            return memberService.detail(BizContext.requireMerchantNo(), m.getMemberNo())
                    .map(d -> d.member())
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        });
    }

    /**
     * 改备注 / 拉黑与恢复。**线索不能被商家点一下转正** —— 那只能由本人绑定账号触发。
     *
     * <p><b>用 PUT 不用 PATCH</b>：微信小程序的 {@code wx.request} 不支持 PATCH
     * （uni 的类型里也没有），端上根本发不出去。语义上这里确实是局部更新，
     * 但可移植性优先 —— 一个发不出去的动词没有意义。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PutMapping("/biz/members/{memberNo}")
    public MemberVO patch(@PathVariable String memberNo, @RequestBody PatchReq req) {
        return noScope(() -> {
            memberService.patch(BizContext.requireMerchantNo(), memberNo, req.remark(), req.status());
            return memberService.detail(BizContext.requireMerchantNo(), memberNo)
                    .map(d -> d.member())
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        });
    }

    /** 顾客当面说了生日，店员代填。只收月日 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member/birthday/update")
    public void setBirthday(@Valid @RequestBody BirthdayReq req) {
        noScope(() -> {
            memberService.setBirthday(BizContext.requireMerchantNo(), req.memberNo(), req.birthday());
            return null;
        });
    }

    /** 批量打标 / 去标。先筛出人，再一次性打 —— 一个一个点是这一页最没必要的重复劳动 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/members/tags")
    public void tag(@RequestBody TagReq req) {
        noScope(() -> {
            tagService.tag(BizContext.requireMerchantNo(), req.memberNos(), req.add(), req.remove(),
                    SecurityUtils.currentUserNo());
        });
    }

    /** 标签字典 + 每个标签多少人（COUNT 出来的，不存冗余列） */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-tags")
    public List<TagVO> tags() {
        return noScope(() -> {
            return tagService.tags(BizContext.requireMerchantNo());
        });
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-tags")
    public TagVO createTag(@RequestBody @Validated(TagEditReq.Create.class) TagEditReq req) {
        return noScope(() -> {
            return tagService.create(BizContext.requireMerchantNo(), req.name(),
                    SecurityUtils.currentUserNo());
        });
    }

    /** 改名或停用。**系统标签两样都不许** —— 它的名字就是口径 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PutMapping("/biz/member-tags/{tagNo}")
    public TagVO editTag(@PathVariable String tagNo, @RequestBody TagEditReq req) {
        return noScope(() -> {
            queryScope.require(null); // 标签是主体级对象
            String entityNo = BizContext.requireMerchantNo();
            if (req.enabled() != null) {
                return tagService.setEnabled(entityNo, tagNo, req.enabled());
            }
            return tagService.rename(entityNo, tagNo, req.name());
        });
    }

    /**
     * 合并两个标签。
     *
     * <p><b>{@code confirm=false} 是试算</b>：返回影响面不落库。
     * 界面必须先把「多少人会改、其中多少人两个都有」摆出来再让他按 —— 合并不可逆。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-tags/{tagNo}/merge")
    public MergePreviewVO mergeTag(@PathVariable String tagNo, @RequestBody MergeReq req) {
        return noScope(() -> {
            queryScope.require(null); // 标签是主体级对象
            // 走编排层：合并的同时把引用源标签的人群条件与活动受众改指过去，否则它们从此一个人都命中不了
            return audienceService.mergeTag(BizContext.requireMerchantNo(), tagNo, req.intoTagNo(),
                    Boolean.TRUE.equals(req.confirm()), SecurityUtils.currentUserNo());
        });
    }

    /** @param tagNos 录入时顺手打上的标签 */
    /**
     * 逗号分隔 → 列表。<b>GET 上不用重复参数</b>（{@code tagNos=a&tagNos=b}）：
     * 端上那个 http 客户端把 `data` 直接拼查询串，数组会被拼成 `[object Object]`。
     */
    private static List<String> split(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return java.util.Arrays.stream(csv.split(",")).map(String::trim)
                .filter(x -> !x.isEmpty()).toList();
    }

    // ------------------------------------------------------------------ 触达（P7）

    /**
     * 试算：这一次能发给多少人、多少人被拦下、分别为什么。<b>不发送</b>。
     *
     * <p>发消息是唯一会打扰真实用户的动作，所以它必须先算后发 ——
     * 只报一个「发送成功」，商家会以为人群里每个人都收到了。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-reach/plan")
    public MemberReachService.ReachPlan planReach(@RequestBody ReachReq req) {
        return noScope(() -> {
            return req.hasAudiences()
                    ? reachService.plan(BizContext.requireMerchantNo(), req.audiences(), req.scene())
                    : reachService.plan(BizContext.requireMerchantNo(), req.segmentNo(), req.scene());
        });
    }

    /**
     * 真发。<b>要 {@code biz:campaign} 而不是 {@code biz:customer}</b>：
     * 看会员的店员都有 customer 码，而给几百个人推消息不是店员该按的按钮。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/member-reach/send")
    public MemberReachService.ReachResult sendReach(@RequestBody ReachReq req,
            @RequestHeader(value = "Idempotency-Key", required = false)
            @Pattern(regexp = "\\S(?:.{0,62}\\S)?") String key) {
        return noScope(() -> reachService.send(BizContext.requireMerchantNo(),
                req.hasAudiences() ? req.audiences() : MemberReachService.legacyAudience(req.segmentNo()),
                req.audienceDesc(), req.scene(), req.title(), req.body(), SecurityUtils.currentUserNo(), key));
    }

    /**
     * @param segmentNo 旧入参：一个人群号（空 = 全部会员）。旧版 App 还在传
     * @param audiences 新入参：受众项（取或）。给了就以它为准
     * @param audienceDesc 选人面板上显示的那句受众描述（「沉睡 · 爱囤货」），原样记进批次头，
     *                     「发出去的」列表直接显示 —— 标签名、分层名的译法都在端上
     */
    /**
     * 会员接口一律绕开数据域执行。
     *
     * <p>商家会话的数据域是 SELF（商家账号号），而 {@code mbr_*} 只按 {@code entity_no} 登记了 MERCHANT ——
     * 锚点对不上时拦截器 fail-closed 拼 {@code 1=0}：<b>写得进去、读不出来</b>。线上表现是新建的标签列表里看不见、
     * 再建同名的撞唯一键 500，添加会员写入后回读报「不存在」（2026-09-19 真机发现，BizMemberSessionFlowTest）。
     *
     * <p>绕开是安全的：这里每个接口都用 {@code BizContext.requireMerchantNo()} 显式按本店过滤，
     * 数据域在这一层没有要守的东西（它守的是运营端「谁能看哪些商家」）。
     */
    private static <T> T noScope(java.util.function.Supplier<T> body) {
        return ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(body::get);
    }

    private static void noScope(Runnable body) {
        ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() -> {
            body.run();
            return null;
        });
    }

    public record ReachReq(String segmentNo, String scene, String title, String body,
                           List<AudienceItem> audiences, String audienceDesc) {

        public ReachReq {
            if (audiences != null && audiences.isEmpty() && (segmentNo == null || segmentNo.isBlank())) {
                throw BizException.of(ErrorCode.MEMBER_AUDIENCE_REQUIRED);
            }
        }

        boolean hasAudiences() {
            return audiences != null && !audiences.isEmpty();
        }
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/member-reach/schedule")
    public ScheduledReachResult scheduleReach(@Valid @RequestBody ScheduledReachService.Request req,
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "\\S(?:.{0,62}\\S)?") String key) {
        return noScope(() -> new ScheduledReachResult(scheduledReach.schedule(BizContext.requireMerchantNo(), req, SecurityUtils.currentUserNo(), key)));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CAMPAIGN + "')")
    @PostMapping("/biz/member-reach/task/{taskNo}/cancel")
    public void cancelScheduledReach(@PathVariable String taskNo) {
        noScope(() -> scheduledReach.cancel(BizContext.requireMerchantNo(), taskNo));
    }

    public record ScheduledReachResult(String taskNo) {}

    /** 「发出去的」列表（原型 m19）。只有消息；券的批次走 {@code /biz/coupon-issues} */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-reach/task")
    public List<MemberReachService.ReachTaskVO> reachTasks(@RequestParam(defaultValue = "1") long page,
                                                           @RequestParam(defaultValue = "20") long size) {
        return noScope(() -> {
            return reachService.tasks(BizContext.requireMerchantNo(), page, size);
        });
    }

    /** 一次触达的效果（原型 m20）：发出 · 来了 · 成单，下单的人，没来的人数 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-reach/task/{taskNo}")
    public MemberReachService.ReachTaskVO reachTask(@PathVariable String taskNo) {
        return noScope(() -> {
            return reachService.task(BizContext.requireMerchantNo(), taskNo)
                    .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        });
    }

    // ------------------------------------------------------------------ 选人与标签（会员标签与定向营销 批 B）

    /**
     * 选人面板的试算（原型 m12 / m13）：命中多少、收得到多少、收不到的为什么。
     * 活动场景只给命中数（活动不推送）；含「非本店会员」时人数为空（数不出来）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/members/audience-preview")
    public AudiencePreviewVO previewAudience(@RequestBody AudiencePreviewReq req) {
        return noScope(() -> {
            return audienceService.preview(BizContext.requireMerchantNo(), req.audiences(), req.scene(),
                    Boolean.TRUE.equals(req.forActivity()));
        });
    }

    public record AudiencePreviewReq(List<AudienceItem> audiences, String scene, Boolean forActivity) {
    }

    /**
     * 批量打 / 去一个标签（原型 m06、m20）。{@code confirm=false} 只试算 ——
     * 确认框上要写「其中 5 人已有，实际新增 32 人」，就是它算的。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/members/tags/batch")
    public BatchTagVO batchTag(@RequestBody BatchTagReq req) {
        return noScope(() -> {
            if (req.rule() != null && (req.memberNos() == null || req.memberNos().isEmpty()))
                queryScope.require(req.scopeStoreNo());
            return audienceService.batchTag(BizContext.requireMerchantNo(), req.memberNos(), req.rule(),
                    req.scopeStoreNo(), req.tagNo(), !"REMOVE".equals(req.action()),
                    Boolean.TRUE.equals(req.confirm()), SecurityUtils.currentUserNo());
        });
    }

    /**
     * @param memberNos 圈人方式一：会员号（效果页「下单的 3 人」）
     * @param rule      圈人方式二：筛选条件（会员名单「这 37 人」），当场按条件筛
     * @param action    ADD（默认）/ REMOVE
     */
    public record BatchTagReq(List<String> memberNos, MemberQuery rule, String scopeStoreNo,
                              String tagNo, String action, Boolean confirm) {
    }

    /** 标签用在哪（原型 m08）：停用 / 合并之前先看见引用它的活动与人群 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-tags/{tagNo}/usage")
    public TagUsageVO tagUsage(@PathVariable String tagNo) {
        return noScope(() -> {
            return audienceService.tagUsage(BizContext.requireMerchantNo(), tagNo);
        });
    }

    /** 人群详情（原型 m11）：条件、此刻人数（当场算）、用在哪 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-segments/{segmentNo}")
    public SegmentDetailVO segmentDetail(@PathVariable String segmentNo) {
        return noScope(() -> {
            queryScope.require(segmentScope(segmentNo));
            return audienceService.segmentDetail(BizContext.requireMerchantNo(), segmentNo);
        });
    }

    // ------------------------------------------------------------------ 人群（P3）

    /**
     * 会员经营口径。<b>改它会改变「新客」的含义</b> ——
     * 按门店时，在别的店买过的人在这家店仍算新客。端上必须把这句话写出来。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-settings")
    public MemberSettingVO settings() {
        return noScope(() -> {
            return memberService.settings(SecurityUtils.requireUser().tenantNo(), BizContext.requireMerchantNo());
        });
    }

    /**
     * 改口径要 {@code biz:store:admin} 而不是 {@code biz:customer}：
     * 它一改，全主体的分层与所有活动受众跟着变 —— 那是主体结构，不是店员该按的开关。
     * 看会员的人（店员）都有 customer 码，挂在那个码上等于人人可改。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/member-settings/update")
    public MemberSettingVO updateSettings(@RequestBody SettingReq req) {
        return noScope(() -> {
            return memberService.saveSettings(SecurityUtils.requireUser().tenantNo(), BizContext.requireMerchantNo(),
                    req.memberScope(), req.autoJoinOnOrder());
        });
    }

    /** @deprecated 用 {@code POST /biz/member-settings/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PutMapping("/biz/member-settings")
    public MemberSettingVO saveSettings(@RequestBody SettingReq req) {
        return updateSettings(req);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @GetMapping("/biz/member-segments")
    public List<SegmentVO> segments() {
        return noScope(() -> {
            return segmentService.list(BizContext.requireMerchantNo());
        });
    }

    /**
     * 存人群。<b>存的是条件不是名单</b> —— 名单每天都在变，
     * 发券那一刻会重算（那一刻命中了谁记在发放记录里）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-segments")
    public SegmentVO saveSegment(@RequestBody SegmentReq req) {
        return noScope(() -> {
            queryScope.require(req.scopeStoreNo());
            return segmentService.save(BizContext.requireMerchantNo(), req.segmentNo(), req.name(),
                    req.scopeStoreNo(), req.rule() == null ? emptyRule() : req.rule());
        });
    }

    /*
     * 用 POST /remove 而不是 DELETE：端上那个 http 客户端只有 GET/POST/PUT
     * （小程序的 RequestOptions 不认 PATCH，为它退过一次改动）。
     * 为一个端点给传输层加一种方法，代价大过它省下的那点语义。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-segments/{segmentNo}/remove")
    public void removeSegment(@PathVariable String segmentNo) {
        noScope(() -> {
            queryScope.require(segmentScope(segmentNo));
            segmentService.remove(BizContext.requireMerchantNo(), segmentNo);
        });
    }

    /** 试算：这组条件此刻命中多少人。发券前那句「命中 N 人」就是它 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.CUSTOMER + "')")
    @PostMapping("/biz/member-segments/preview")
    public MemberVOs.SegmentPreviewVO previewSegment(@RequestBody SegmentReq req) {
        return noScope(() -> {
            queryScope.require(req.scopeStoreNo());
            return segmentService.preview(BizContext.requireMerchantNo(), req.scopeStoreNo(),
                    req.rule() == null ? emptyRule() : req.rule());
        });
    }

    /** 人群自己的门店范围；查不到按主体级（null）判，再交给原逻辑。 */
    private String segmentScope(String segmentNo) {
        return segmentService.list(BizContext.requireMerchantNo()).stream()
                .filter(s -> s.segmentNo().equals(segmentNo)).findFirst()
                .map(MemberVOs.SegmentVO::scopeStoreNo).orElse(null); // 主体人群的范围本来就是 null
    }

    private static MemberQuery emptyRule() {
        return new MemberQuery(null, null, null, null, null, List.of(),
                null, null, null, null, 1, 0);
    }

    public record SettingReq(String memberScope, Boolean autoJoinOnOrder) {
    }

    public record SegmentReq(String segmentNo, String name, String scopeStoreNo, MemberQuery rule) {
    }

    /**
     * 按门店市场校验会员手机号（商户App服务端能力清单 P0）：大陆仍是 11 位号段规则，
     * 其它市场用国际宽判据。此前写在注解上只认大陆号，台湾门店建不了会员。
     * 空号码不在这里拦 —— 与原注解一致（{@code @Pattern} 放行 null），交给服务层判。
     */
    private void requireMemberPhone(String phone, String storeNo) {
        if (phone == null) {
            return;
        }
        String market = storeNo == null ? null
                : merchantQuery.storeProfileOf(storeNo).map(MerchantQueryPort.StoreProfile::market).orElse(null);
        if (!Phones.valid(phone, market)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    public record EnrollReq(String phone, String remark, List<String> tagNos, String storeNo) {
    }

    public record PatchReq(String remark, String status) {
    }

    /** @param birthday {@code MM-DD}；空 = 清空 */
    public record BirthdayReq(@NotBlank String memberNo, @Pattern(regexp = MemberVOs.BIRTHDAY) String birthday) {
    }

    public record TagReq(List<String> memberNos, List<String> add, List<String> remove) {
    }

    /**
     * {@code enabled} 非空 = 停用/恢复；否则按 {@code name} 改名。
     * 名字约束只挂在建标签（{@link Create}）上：编辑可只传 {@code enabled}，改名路径的名字由服务判
     */
    public record TagEditReq(@NotBlank(groups = Create.class) @Size(max = 32, groups = Create.class) String name,
                             Boolean enabled) {
        public interface Create { }
    }

    /** @param confirm 空或 false = 只试算，返回影响面不落库 */
    public record MergeReq(String intoTagNo, Boolean confirm) {
    }
}
