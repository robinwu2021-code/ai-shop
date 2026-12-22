package ai.neargo.shop.portal.biz;

import ai.neargo.shop.platform.LegacyApplyGuard;
import ai.neargo.shop.merchant.service.StoreOpeningService;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.commercebridge.FoundationTarget;
import ai.neargo.shop.commercebridge.FoundationPaymentAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.platform.OpsService;
import ai.neargo.shop.platform.dto.OpsVOs.MerchantApplyVO;
import ai.neargo.shop.merchant.dto.MerchantAccountVO;
import ai.neargo.shop.merchant.dto.PaymentApplymentVO;
import ai.neargo.shop.merchant.dto.StoreVO;
import ai.neargo.shop.merchant.dto.StoreProfileVO;
import ai.neargo.shop.merchant.service.MerchantPaymentService;
import ai.neargo.shop.merchant.service.LoginIdentityService;
import org.springframework.context.i18n.LocaleContextHolder;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.StoreAdminService;
import ai.neargo.shop.merchant.service.StoreCategoryService;
import ai.neargo.shop.merchant.service.MerchantStoreService;
import ai.neargo.shop.merchant.service.MerchantService;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.platform.GeoPort;
import ai.neargo.shop.spi.user.MerchantAdminPort;
import org.springframework.beans.factory.ObjectProvider;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Objects;
import ai.neargo.shop.spi.user.CommunityQueryPort;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.dict.DictionaryPort.IndustryRow;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.common.data.scope.DataScopeContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * B 端入驻与商家资料（[API 清单 §3.1]）—— 入驻闭环的第三段。
 *
 * <p>前两段已经通了：商家提交（本类 {@code POST /biz/merchant/apply}，或运营代填）、平台审核
 * （{@code /ops/merchant/apply/{applyNo}/audit}）。缺的正是这一段 ——
 * <b>审核通过之后，商家自己在 B 端看到了什么</b>。缺了它，
 * 商家登录 B 端只会看到一个 404，既不知道过没过，也拿不到驳回原因。
 *
 * <p><b>本控制器对「还不是商家的人」必须可用</b>，这是它与其他 {@code /biz/**} 的关键差别：
 * 申请人此刻手里没有 merchantNo，如果照搬 {@link BizContext#requireMerchantNo()} 一律 403，
 * 那么被驳回的人就永远看不到驳回原因，也就永远补不了料 —— 闭环在这里断掉。
 */
@Profile("api")
@RestController
@Validated
public class BizMerchantController {

    private final boolean typedCreation;
    private final MerchantService merchantService;
    private final OpsService opsService;
    private final BizIdentityResolver identityResolver;
    private final MerchantStoreService storeService;
    private final MerchantPaymentService paymentService;
    private final FoundationPaymentAccess paymentAccess;
    private final StoreAdminService storeAdminService;
    /** 门店货架 —— 建店时一并摆上，之后商家自己调 */
    private final StoreCategoryService storeCategoryService;
    private final MerchantStaffService staffService;
    /** 资金路径 —— B 端价格字段叫什么由它决定，判据与积分能力同一根轴 */
    private final MerchantQueryPort merchantQueryPort;
    /** 范围预览要数「那片有几个买家」，归属走 C 端那条唯一判定 */
    private final CommunityQueryPort communityQueryPort;
    /** 资质：商家自己传证、看有效期、看这张证能解锁哪几类 */
    private final ai.neargo.shop.merchant.service.MerchantGovernService governService;
    /** 类目树：把门槛码翻成商家看得懂的类目名（跨域拼接放应用层） */
    private final ai.neargo.shop.product.service.CategoryTreeService categoryTrees;
    /** 无证照快速开店：建占位主体 + 默认门店，不进审核队列 */
    private final MerchantAdminPort merchantAdminPort;
    /** 多证照：本次操作作用在哪张证照上，唯一判定点（见 {@code requireOwned}） */
    private final ai.neargo.shop.merchant.service.MerchantEntityService entityService;
    /** 欠款：商家要看得到「为什么欠、扣到哪了」 */
    private final ai.neargo.shop.merchant.service.DebtService debtService;
    /** 「N 人收藏本店」（§8.2 批 2）。现算，内部绕数据域 —— B 端会话是 SELF 维度，不绕会恒 0 */
    private final ai.neargo.shop.user.service.StoreFavoriteService storeFavoriteService;

    private LoginIdentityService loginIdentities;

    @Autowired
    public void setLoginIdentities(LoginIdentityService identities) {
        this.loginIdentities = identities;
    }

    private final String defaultMarket;
    private final ObjectProvider<MarketPort> markets;

    public BizMerchantController(
                                 @Value("${commerce.store-creation.enabled:false}") boolean typedCreation,
                                 @Value("${shop.merchant.default-market:CN}") String defaultMarket,
                                 ObjectProvider<MarketPort> markets,
                                 ai.neargo.shop.merchant.service.DebtService debtService,
                                 MerchantService merchantService, OpsService opsService,
                                 BizIdentityResolver identityResolver,
                                 MerchantStoreService storeService,
                                 MerchantPaymentService paymentService, FoundationPaymentAccess paymentAccess,
                                 StoreAdminService storeAdminService,
                                 MerchantStaffService staffService,
                                 MerchantQueryPort merchantQueryPort,
                                 CommunityQueryPort communityQueryPort,
                                 StoreCategoryService storeCategoryService,
                                 ai.neargo.shop.merchant.service.MerchantGovernService governService,
                                 ai.neargo.shop.product.service.CategoryTreeService categoryTrees,
                                 MerchantAdminPort merchantAdminPort,
                                 ai.neargo.shop.merchant.service.MerchantEntityService entityService,
                                 ai.neargo.shop.user.service.StoreFavoriteService storeFavoriteService) {
        this.typedCreation = typedCreation;
        this.defaultMarket = defaultMarket.trim().toUpperCase(Locale.ROOT);
        this.markets = markets;
        this.storeFavoriteService = storeFavoriteService;
        this.entityService = entityService;
        this.categoryTrees = categoryTrees;
        this.merchantAdminPort = merchantAdminPort;
        this.governService = governService;
        this.storeCategoryService = storeCategoryService;
        this.merchantQueryPort = merchantQueryPort;
        this.communityQueryPort = communityQueryPort;
        this.storeService = storeService;
        this.paymentService = paymentService;
        this.paymentAccess = paymentAccess;
        this.storeAdminService = storeAdminService;
        this.staffService = staffService;
        this.debtService = debtService;
        this.merchantService = merchantService;
        this.opsService = opsService;
        this.identityResolver = identityResolver;
    }

    /** 旧入驻写口只读（S5a/R5）。按构造直接 new 的单元测试不带它，即不拦。 */
    private LegacyApplyGuard legacyApply;

    @Autowired(required = false)
    void useLegacyApplyGuard(LegacyApplyGuard guard) {
        this.legacyApply = guard;
    }

    /**
     * 商家资料。B 端进入任何页面前先拿它，据此决定是进经营台还是进入驻流程。
     *
     * <p><b>status 把两件事合成了一个字段</b>：审核状态（申请单）与经营状态（商家主体）。
     * 合并是对的 —— B 端要回答的只有一个问题「我现在能不能干活」，
     * 而「审核没过」和「被封了」对这个问题的答案是一样的。
     * 但两者的数据源不同，所以下面按「有没有商家主体」分岔取。
     */
    @GetMapping("/biz/merchant/profile")
    public MerchantProfileVO profile() {
        // 常规请求走 BizContext：过滤器已经按本次 token 解析过，不必再查一次库
        var user = SecurityUtils.requireUser();
        // 手机取自商家登录人（profileDetails），不读会员档案
        return profile(user, BizContext.current(), null);
    }

    /**
     * 改当前登录账号的显示名（用户名，§账号管理）。改的是「我自己」那一行——
     * 店员改自己的、店主改自己的，按 principal 定位，不碰别人。空白/超长后端拒。
     */
    @PostMapping("/biz/merchant/display-name")
    public void setDisplayName(@RequestBody DisplayNameReq req) {
        staffService.renameSelf(SecurityUtils.currentUserNo(), req.displayName());
    }

    /** @param displayName 新显示名（1–20 字，HTTPS 传输） */
    public record DisplayNameReq(String displayName) {
    }

    /**
     * 本次操作作用在哪张证照上。
     *
     * <p>薄薄一层，只为把「当前登录人」这个参数锁死 —— 归属校验本身在
     * {@link ai.neargo.shop.merchant.service.MerchantEntityService#requireOwned} 里，
     * 那是唯一一份。这里绝不能把 {@code userNo} 也做成参数：那样端上传谁的都行，
     * 校验就等于没有。
     */
    private String ownedEntity(String entityNoParam) {
        FoundationTarget.requireMatching(entityNoParam, null);
        return entityService.requireOwned(SecurityUtils.currentUserNo(), entityNoParam);
    }

    /**
     * 按 userNo 组装档案，供<b>登录接口</b>用。
     *
     * <p>登录时 {@link BizContext} 还是空的 —— 过滤器跑在发 token <b>之前</b>，
     * 那一刻请求上还没有任何凭据。所以这里用 {@link BizIdentityResolver} 现算一次作用域，
     * 与过滤器走的是同一段逻辑，不会两处口径分岔。
     */
    MerchantProfileVO profileOf(LoginUser user, String storeNo, String personalPhone) {
        return profile(user, identityResolver.resolveAuthenticated(user, storeNo), personalPhone);
    }

    /**
     * 登录时已经定了门店（门店代码登录，19 号方案 §4.3）：资料里的当前门店就是那家，而不是主体的默认店。
     * 那家店不在他的作用域里（刚被撤了角色）时回落默认店，与带了旧 X-Store-No 同一口径。
     */
    MerchantProfileVO profileAt(LoginUser user, String storeNo) {
        BizContext ctx = identityResolver.resolveAuthenticated(user, storeNo);
        if (storeNo != null && ctx.storeNos().contains(storeNo)) ctx = ctx.withStore(storeNo);
        return profile(user, ctx, null);
    }

    private MerchantProfileVO profile(LoginUser user, BizContext ctx, String personalPhone) {
        var staff = staffService.profileDetails(user);
        var apply = user.subjectKind() == SubjectKind.USR ? opsService.myApply(user.userNo()) : null;
        // 还没有成员行的老板（刚注册、未开店）：手机取自他的全局登录人
        String phone = !nz(personalPhone).isBlank() ? personalPhone
                : !nz(staff.loginPhone()).isBlank() ? staff.loginPhone() : nz(ownerLoginPhone(user));
        return build(ctx, phone, nz(staff.displayName()), apply, loginAccountOf(user), user.subjectKind().name(), loginIdentities.current(user, LocaleContextHolder.getLocale()), user.userNo());
    }

    /**
     * 老板的登录标识（AC12）：Email 帐号没有手机号，phone 是空的，App 重启后个人中心无从显示「账号」。
     * 员工会话（MCH）给 null。取自商家登录人，不读会员帐号。
     */
    private String ownerLoginPhone(LoginUser user) {
        if (user.subjectKind() != SubjectKind.USR) return null;
        var logins = auth == null ? null : auth.getIfAvailable();
        var view = logins == null ? null : DataScopeContext.executeWithoutScope(() -> logins.view(user.userNo()));
        return view == null ? null : ai.neargo.shop.common.PhoneRegions.local(view.phone());
    }

    private String loginAccountOf(LoginUser user) {
        if (user.subjectKind() != SubjectKind.USR) return null;
        var logins = auth == null ? null : auth.getIfAvailable();
        return logins == null ? null : DataScopeContext.executeWithoutScope(() -> logins.identifierOf(user.userNo()));
    }

    private MerchantProfileVO build(BizContext ctx, String phone, String displayName, MerchantApplyVO apply,
                                    String loginAccount, String subjectKind, LoginIdentityService.Identity currentIdentity, String authenticatedUserNo) {
        MerchantAccountVO account = merchantService.account(ctx.merchantNo());
        boolean pendingAgreement = agreementPending(apply)
                && java.util.Objects.equals(ctx.merchantNo(), apply.merchantNo());
        // 自提点作用域与商家作用域正交（一家店可以不做自提点），所以读作用域而不是查商家
        List<String> pickups = List.copyOf(ctx.pickupNos());

        if (account == null) {
            // 还不是商家：状态完全由申请单决定。没申请过就是 NONE —— 不是错误，是「你还没开始」
            return new MerchantProfileVO(
                    "", apply == null ? "" : apply.name(), "",
                    applyStatus(apply),
                    apply == null ? "PERSONAL" : apply.subject(), "SMALL",
                    phone, false, null,
                    apply == null ? null : apply.rejectReason(),
                    apply == null ? null : apply.industry(),
                    apply == null ? null : apply.desc(),
                    // 还没进件：资金路径未定，不猜一个默认值。
                    // 猜 AGGREGATED 的话，申请人会在入驻页看到「期望收购价」——
                    // 而他此刻还不知道自己会被分到哪条路径
                    null,
                    pendingAgreement,
                    0, displayName, null, loginAccount, subjectKind, currentIdentity, authenticatedUserNo);   // 还没进件，店都没有，谈不上收藏
        }
        return new MerchantProfileVO(
                account.merchantNo(), account.name(), account.logo(),
                bizStatus(account.status()), account.subject(), account.tier(),
                phone, !pickups.isEmpty(), pickups.isEmpty() ? null : pickups.get(0),
                null, account.industry(), account.description(),
                merchantQueryPort.fundsModeOf(account.merchantNo()),
                pendingAgreement,
                storeFavoriteService.countByMerchant(account.merchantNo()), displayName, ctx.currentStoreNo(),
                loginAccount, subjectKind, currentIdentity, authenticatedUserNo);
    }

    /**
     * 协议待补勾 = <b>代填的单子</b> 且 <b>还没勾</b>。两个条件缺一不可。
     *
     * <p>少了 {@code onBehalf} 那一半，全体存量商家都会被判成「没同意」——
     * 他们当初确实勾过，只是那一勾从没落过库。**一条对所有人恒亮的提示
     * 等于没有提示**，还会把真正要紧的那两条（能不能开张、看不看得见）挤掉。
     */
    // 包级可见：本包的 MerchantStatusMappingTest 直接钉这个「且」。
    // 私有的话，用例只能去测 VO 上的两个字段 —— 而那测的不是这个判据本身
    // （实测过：把 onBehalf 那一半去掉，那种写法一条都不红）
    static boolean agreementPending(MerchantApplyVO apply) {
        return apply != null && apply.onBehalf() && apply.agreedAt() == 0L;
    }

    /**
     * 上次入驻申请，用于<b>驳回后回填</b>。
     *
     * <p>驳回往往只是缺一张执照。让人从头重填一遍，是把「补交」变成「重来」——
     * 而重来的人有相当一部分就不回来了。
     *
     * @return 没申请过返回 null（HTTP 200 + 空体），不是 404 ——
     *         「没申请过」是正常状态，不该让前端去 catch
     */
    @GetMapping("/biz/merchant/apply")
    public MerchantApplyVO myApply() {
        return opsService.myApply(BizAuthController.personalUser().userNo());
    }

    /**
     * <b>补勾《商家服务协议》</b>（三期）。
     *
     * <p>为什么需要一个单独的动作：运营代商家进件时<b>不能替他勾协议</b>，
     * 那张单落库时 {@code agreed_at} 是空的。而商户自己走的入驻表单里
     * 今天也<b>没有</b>协议这一勾 —— 登录页那一勾一路传到
     * {@code AuthService.LoginCommand.agreed} 就断了，实现里一次都没引用过它。
     * 所以这个端点对两条路都有意义：它是这套系统第一次真的记录协议同意。
     *
     * <p><b>只能勾自己的</b>：参数取自登录身份，不接受「替谁勾」——
     * 开那个参数等于把「运营不能替商户同意」这件事从后门放回来。
     *
     * @return 同意的时刻（毫秒）；没有申请单时 0
     */
    @PostMapping("/biz/merchant/agreement/accept")
    public long acceptAgreement(@RequestBody(required = false) Target target, HttpServletRequest request) {
        var user = BizAuthController.personalUser();
        String entity = FoundationTarget.agreementEntity(request, target == null ? null : target.entityNo(),
                target == null ? null : target.storeNo());
        return opsService.acceptAgreement(user.userNo(), entity);
    }

    /**
     * 提交入驻申请。
     *
     * <p>这是唯一的自填入口：会员不再能开店，C 端那个端点已删（TDD-商家端独立登录与员工帐号 §6 偏差 15）。
     * 「一人一份进行中申请」由库上的唯一键兜底。
     *
     * @return 提交后的最新资料，前端直接替换本地状态；被驳回重提失败时状态仍是 REJECTED，
     *         前端据此留在原页显示驳回原因，而不是跳去一个空的工作台
     */
    @PostMapping("/biz/merchant/apply")
    public MerchantProfileVO apply(@RequestBody ApplyReq req, jakarta.servlet.http.HttpServletRequest request) {
        if (legacyApply != null) legacyApply.checkApp();
        String applicant = BizAuthController.personalUser().userNo();
        String entity = FoundationTarget.applicationEntity(request, req.entityNo(), req.storeNo());
        if (typedCreation && entity == null) throw BizException.of(ErrorCode.STORE_BUSINESS_TYPE_REQUIRED);
        var cmd = new OpsService.SubmitApplyCommand(
                applicant, req.name(), req.subject(),
                // B 端没有推荐人入口（能进 b-app 的人已经是商家了），传 null
                req.contactName(), req.contactPhone(), null, req.category(), req.desc(),
                req.serviceScope(), req.communityNos(), req.licenses(),
                Boolean.TRUE.equals(req.asPickupPoint()), req.industry(),
                // 手填行业（V360）只有已删的 C 端意向表问过，这里不收
                null,
                req.qualificationItems());
        opsService.createMerchantApply(cmd, entity);
        return profile();
    }

    /**
     * 无证照快速开店：填个店名就把店开起来，<b>不进审核队列</b>。
     *
     * <p>与 {@code /biz/merchant/apply} 是两条路：那条要交执照、等平台审；
     * 这条让老板先把准备工作做完（录商品、配范围、加员工），
     * <b>补齐证照之前买家看不到、也下不了单</b>。
     *
     * <p><b>刻意不要求 {@code BizContext}</b>：还没有任何主体的账号，
     * {@code BizContext.merchantNo} 是空的，所有需要它的接口都会 403 ——
     * 那正是「第一家店」的处境。这里与入驻申请一样只认登录身份
     * （{@code SecurityUtils.currentUserNo()}）。
     *
     * <p>已经有待补证照的占位主体时原样返回它，不建第二个（防连点，见 Port 注释）。
     */
    @PostMapping("/biz/merchant/quick-start")
    public MerchantProfileVO quickStart(@Valid @RequestBody QuickStartReq req) {
        var user = BizAuthController.personalUser();
        String userNo = user.userNo();
        // 校验先于建壳：市场或行业不对时什么都不建（TDD-注册地区与三步建店 AC6）
        var created = merchantAdminPort.quickStart(quickStartCommand(userNo, marketFor(userNo, req), req, industries()));
        /*
         * **不能用 profile()** —— 它读的是 BizContext，而那是过滤器在<b>请求进来那一刻</b>
         * 解析的：那时这个人还没有任何主体，merchantNo 是空的。主体是刚刚在这个请求里
         * 建出来的，ThreadLocal 里那份不会跟着变，于是端上拿到一个「建成功了但没有主体号」
         * 的响应，只能靠再刷一次才看得到自己的店。
         *
         * 走 profileOf 现算一次作用域 —— 与登录接口同一条路（那里 BizContext 也还是空的）。
         *
         * **要把刚建出来的门店号喂进解析**：这个账号名下可能已经有另一张执照
         * （多证照，比如老板开第二门生意），不带门店号的话解析出来的是他的<b>默认主体</b>——
         * 端上会拿到一个「建成功了」的响应，里面却是上一家店的名字和状态。
         */
        return profileOf(user, created.storeNo(), null);
    }

    private StoreOpeningService openings;
    @Autowired public void setOpenings(StoreOpeningService service) { this.openings=service; }
    public record OpeningReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Pattern(regexp="[A-Za-z0-9_-]{1,64}") String requestNo,
                             String entityNo,String sourceStoreNo,@jakarta.validation.Valid @jakarta.validation.constraints.NotNull QuickStartReq fields) {}
    @PostMapping("/biz/merchant/store-openings")
    @PreAuthorize("@perm.merchantAccount()")
    public StoreOpeningService.Receipt openStore(@jakarta.validation.Valid @RequestBody OpeningReq req) {
        var user=SecurityUtils.requireUser();
        if(req.entityNo()==null) BizAuthController.personalUser();
        // sourceStoreNo is optional with entityNo (09-API设计 §3.2): pocket adds a store to an existing entity without it
        String market=req.entityNo()==null ? marketFor(user.userNo(),req.fields())
            : resolveMarket(Objects.requireNonNullElse(req.fields().market(),defaultMarket),markets.getIfAvailable(),req.fields(),otherBusinessType,industries());
        return openings.open(user,req.requestNo(),req.entityNo(),req.sourceStoreNo(),quickStartCommand(user.userNo(),market,req.fields(),industries()),
            new StoreOpeningService.Contact(trimmed(req.fields().phone()),trimmed(req.fields().hours())));
    }
    /** 建店结果；请求号走查询串（09-API设计 §0.6）。 */
    @GetMapping("/biz/merchant/store-opening")
    @PreAuthorize("@perm.merchantAccount()")
    public StoreOpeningService.Receipt openingResult(@RequestParam @jakarta.validation.constraints.NotBlank String requestNo) {
        return openings.find(SecurityUtils.requireUser(),requestNo);
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code GET /biz/merchant/store-opening}
     */
    @Deprecated
    @GetMapping("/biz/merchant/store-openings/{requestNo}")
    @PreAuthorize("@perm.merchantAccount()")
    public StoreOpeningService.Receipt legacyOpeningResult(
            @PathVariable @jakarta.validation.constraints.Pattern(regexp="[A-Za-z0-9_-]{1,64}") String requestNo) {
        return openings.find(SecurityUtils.requireUser(),requestNo);
    }

    /** Which entity or store an account-level action targets; both optional. */
    public record Target(String entityNo, String storeNo) {}

    /**
     * @param storeName       店名，必填；<b>同时用作主体名</b>，补证照时再被执照上的正式名称覆盖
     * @param market          经营市场；省略 = 账号的经营地区（TDD-注册地区与三步建店）；传了就必须等于它
     * @param industryCode    平台经营行业；默认映射下必须等于 businessTypeCode（见 store-setup），或为 {@code OTHER}
     * @param subIndustryCode 子业态；同上，或为 {@code OTHER}
     * @param industryText    行业选「其他」时自填（≤20 字）；其余情况忽略
     * @param subIndustryText 子业态选「其他」时自填（≤20 字）；其余情况忽略
     * @param addressDetail   楼层门牌（≤64 字），可空
     * @param latE6           地图选点的纬度 ×1e6（TDD-双地图提供方与门店选点 AC5），可空；与 lngE6 要么都给要么都不给
     * @param lngE6           经度 ×1e6，同上
     * @param coordSys        坐标系：{@code gcj02}（高德）/ {@code wgs84}（Google）；给了坐标就必填，没给坐标时忽略
     * @param phone           门店电话，可空；只有 {@code store-openings} 存（mch_store.contact_phone，09-API设计 §3.2）
     * @param hours           营业时间文字，可空；同上（mch_store.open_hours）
     */
    public record QuickStartReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max=64) String storeName, String address, String businessTypeCode,
                                String market, String industryCode, String subIndustryCode,
                                String industryText, String subIndustryText, String addressDetail,
                                Integer latE6, Integer lngE6, String coordSys, String entityName,
                                @jakarta.validation.constraints.Size(max=32) @jakarta.validation.constraints.Pattern(regexp="[0-9+().\\s-]*") String phone,
                                @jakarta.validation.constraints.Size(max=64) String hours) {
        /** Without the store contact (phone, hours) that only {@code store-openings} persists. */
        public QuickStartReq(String storeName, String address, String businessTypeCode,
                             String market, String industryCode, String subIndustryCode,
                             String industryText, String subIndustryText, String addressDetail,
                             Integer latE6, Integer lngE6, String coordSys, String entityName) {
            this(storeName, address, businessTypeCode, market, industryCode, subIndustryCode,
                 industryText, subIndustryText, addressDetail, latE6, lngE6, coordSys, entityName, null, null);
        }
        public QuickStartReq(String storeName, String address, String businessTypeCode,
                             String market, String industryCode, String subIndustryCode,
                             String industryText, String subIndustryText, String addressDetail,
                             Integer latE6, Integer lngE6, String coordSys) {
            this(storeName, address, businessTypeCode, market, industryCode, subIndustryCode,
                 industryText, subIndustryText, addressDetail, latE6, lngE6, coordSys, null);
        }
        /** 双地图之前（三步建店）的请求形状：没有坐标 */
        public QuickStartReq(String storeName, String address, String businessTypeCode,
                             String market, String industryCode, String subIndustryCode,
                             String industryText, String subIndustryText, String addressDetail) {
            this(storeName, address, businessTypeCode, market, industryCode, subIndustryCode,
                    industryText, subIndustryText, addressDetail, null, null, null);
        }

        /** 三步建店之前的旧请求形状 */
        public QuickStartReq(String storeName, String address, String businessTypeCode,
                             String market, String industryCode, String subIndustryCode) {
            this(storeName, address, businessTypeCode, market, industryCode, subIndustryCode, null, null, null,
                    null, null, null);
        }
    }

    static final int MAX_INDUSTRY_TEXT = 20;
    static final int MAX_ADDRESS_DETAIL = 64;

    /** 顶层「其他」用的经营类型（{@code shop.merchant.other-business-type}）；空 = 不提供 */
    private String otherBusinessType = "";
    private ObjectProvider<MerchantLoginService> auth;

    @Autowired
    void setAuth(ObjectProvider<MerchantLoginService> auth) {
        this.auth = auth;
    }

    @Value("${shop.merchant.other-business-type:}")
    void setOtherBusinessType(String code) {
        this.otherBusinessType = code == null ? "" : code.trim();
    }

    /**
     * 经营市场取<b>账号</b>的地区（TDD-注册地区与三步建店 AC4/AC6）：注册时定下，请求只能显式确认它，不能换成别的；
     * 存量账号没有地区时按部署默认，与改动前一致。市场未启用时不建壳。
     */
    private String marketFor(String userNo, QuickStartReq req) {
        var logins = auth == null ? null : auth.getIfAvailable();
        String market = logins == null ? null : DataScopeContext.executeWithoutScope(() -> logins.marketOf(userNo));
        String accountMarket = market == null ? defaultMarket : market.trim().toUpperCase(Locale.ROOT);
        return resolveMarket(accountMarket, markets.getIfAvailable(), req, otherBusinessType, industries());
    }

    /** 经营类型与子行业，读统一字典；setter 注入，不动构造函数（测试按位置传参） */
    private DictionaryPort dictionary;

    @Autowired(required = false)
    void setDictionary(DictionaryPort dictionary) {
        this.dictionary = dictionary;
    }

    /** 行业表（V643）；未接入时为空，校验回落一对一默认映射 */
    private List<IndustryRow> industries() {
        return dictionary == null ? List.of() : dictionary.storeIndustries();
    }

    static String resolveMarket(String accountMarket, MarketPort markets, QuickStartReq req) {
        return resolveMarket(accountMarket, markets, req, null);
    }

    static String resolveMarket(String accountMarket, MarketPort markets, QuickStartReq req,
                                String otherBusinessType) {
        return resolveMarket(accountMarket, markets, req, otherBusinessType, List.of());
    }

    static String resolveMarket(String accountMarket, MarketPort markets, QuickStartReq req,
                                String otherBusinessType, List<IndustryRow> industries) {
        String requested = req.market() == null || req.market().isBlank() ? accountMarket : req.market();
        if (!accountMarket.equals(requested)) throw BizException.of(ErrorCode.BAD_REQUEST);
        requireIndustry(req, otherBusinessType, industries);
        if (tooLong(req.addressDetail(), MAX_ADDRESS_DETAIL)) throw BizException.of(ErrorCode.BAD_REQUEST);
        requireCoordinates(req);
        if (markets != null && markets.find(requested).filter(MarketPort.MarketBrief::enabled).isEmpty())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return requested;
    }

    /**
     * 行业两级（TDD-注册地区与三步建店 AC7/AC8）。经营类型才是判定依据，自填文字只是说明：
     * <ul>
     *   <li>行业 {@code OTHER}：子业态也必须 {@code OTHER}、两段文字都要填，经营类型必须是配置的兜底类型 ——
     *       没有可映射的行业，只能落到运营指定的那一个</li>
     *   <li>已有行业 + 子业态 {@code OTHER}：子业态文字要填，经营类型仍按默认映射等于行业</li>
     *   <li>两级都是已有项：默认一对一映射，都必须等于经营类型（改动前的规则）</li>
     * </ul>
     */
    private static void requireIndustry(QuickStartReq req, String otherBusinessType,
                                        List<IndustryRow> industries) {
        String industry = req.industryCode();
        String sub = req.subIndustryCode();
        String type = req.businessTypeCode();
        if (industry == null && sub == null) return;
        // 已登记的停用项不能被旧的一对一兼容或子行业 OTHER 分支重新放行。
        var configuredParent = industryRow(industries, industry, null);
        var configuredSub = sub == null ? null : industryRow(industries, industry, sub);
        if (configuredParent != null && !configuredParent.enabled()
                || configuredSub != null && !configuredSub.enabled())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        boolean ok;
        if (BizFoundationController.OTHER.equals(industry)) {
            ok = BizFoundationController.OTHER.equals(sub)
                    && filled(req.industryText(), MAX_INDUSTRY_TEXT)
                    && filled(req.subIndustryText(), MAX_INDUSTRY_TEXT)
                    && otherBusinessType != null && !otherBusinessType.isBlank()
                    && otherBusinessType.equals(type);
        } else if (BizFoundationController.OTHER.equals(sub)) {
            // 已登记行业：经营类型取行业表；未登记（旧形状）：行业即经营类型
            var row = industryRow(industries, industry, null);
            ok = industry != null && (row != null ? row.businessTypeCode() : industry).equals(type)
                    && filled(req.subIndustryText(), MAX_INDUSTRY_TEXT);
        } else {
            // 登记过的子行业（TDD-子行业与能力端验收 B4）：须属于该行业，经营类型须是子行业的；
            // 未登记的按旧一对一形状（B5）：行业 = 子行业 = 经营类型
            var row = industryRow(industries, industry, sub);
            ok = row != null ? row.businessTypeCode().equals(type)
                    : Objects.equals(industry, type) && Objects.equals(sub, type);
        }
        if (!ok) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static IndustryRow industryRow(List<IndustryRow> industries,
                                                             String industry, String sub) {
        if (industries == null || industry == null) return null;
        return industries.stream()
                .filter(r -> industry.equals(r.industryCode()) && Objects.equals(sub, r.subIndustryCode()))
                .findFirst().orElse(null);
    }

    /**
     * 门店要存的行业码（TDD-子行业与能力端验收 B4/B5）：登记过的两级都存；子行业「其他」只存行业；
     * 旧一对一形状、顶层「其他」、没选都不存（回显时回落经营类型）。请求须已通过 {@link #requireIndustry}。
     */
    static List<String> storedIndustry(QuickStartReq req, List<IndustryRow> industries) {
        String industry = req.industryCode();
        String sub = req.subIndustryCode();
        if (industry == null || BizFoundationController.OTHER.equals(industry)) return java.util.Arrays.asList(null, null);
        if (BizFoundationController.OTHER.equals(sub)) {
            return industryRow(industries, industry, null) != null ? java.util.Arrays.asList(industry, null)
                    : java.util.Arrays.asList(null, null);
        }
        return industryRow(industries, industry, sub) != null ? java.util.Arrays.asList(industry, sub)
                : java.util.Arrays.asList(null, null);
    }

    static final int MAX_LAT_E6 = 90_000_000;
    static final int MAX_LNG_E6 = 180_000_000;

    /**
     * 地图选点坐标（TDD-双地图提供方与门店选点 AC5）：经纬度要么都给要么都不给；给了就要在范围内，
     * 且坐标系必须是两家之一 —— 不知道坐标系的点存下来只会让距离与导航静默偏几百米。
     * 不做坐标系转换：高德 gcj02、Google wgs84 原样存，门店记 {@code coord_sys}。
     */
    private static void requireCoordinates(QuickStartReq req) {
        Integer lat = req.latE6();
        Integer lng = req.lngE6();
        if (lat == null && lng == null) return;
        boolean ok = lat != null && lng != null
                && Math.abs((long) lat) <= MAX_LAT_E6 && Math.abs((long) lng) <= MAX_LNG_E6
                && (GeoPort.GCJ02.equals(req.coordSys()) || GeoPort.WGS84.equals(req.coordSys()));
        if (!ok) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    /** 已校验的请求 → 建店命令。自填文字只在对应那一级是「其他」时才带上，其余情况不存 */
    static MerchantAdminPort.QuickStartCommand quickStartCommand(String userNo, String market, QuickStartReq req) {
        return quickStartCommand(userNo, market, req, List.of());
    }

    static MerchantAdminPort.QuickStartCommand quickStartCommand(String userNo, String market, QuickStartReq req,
                                                                 List<IndustryRow> industries) {
        var stored = storedIndustry(req, industries);
        String industryText = BizFoundationController.OTHER.equals(req.industryCode()) ? trimmed(req.industryText())
                : null;
        String subText = BizFoundationController.OTHER.equals(req.subIndustryCode()) ? trimmed(req.subIndustryText())
                : null;
        boolean located = req.latE6() != null && req.lngE6() != null;
        return new MerchantAdminPort.QuickStartCommand(userNo, req.storeName(), req.address(),
                req.businessTypeCode(), market, industryText, subText, trimmed(req.addressDetail()),
                located ? req.latE6() : null, located ? req.lngE6() : null, located ? req.coordSys() : null,
                stored.get(0), stored.get(1), req.entityName());
    }

    private static boolean filled(String text, int max) {
        return trimmed(text) != null && !tooLong(text, max);
    }

    /** 按字符（码点）计，与库里 utf8mb4 VARCHAR 的口径一致 */
    private static boolean tooLong(String text, int max) {
        String t = trimmed(text);
        return t != null && t.codePointCount(0, t.length()) > max;
    }

    private static String trimmed(String text) {
        return text == null || text.isBlank() ? null : text.trim();
    }

    // ---------------------------------------------------------------- 店铺资料

    /**
     * 店铺资料。从没保存过时返回空表单而不是 404 —— 新店打开设置页看到的应当是待填的表单。
     */
    // ---------------------------------------------------------------- 我的资质

    /**
     * 本店已登记的资质。
     *
     * <p><b>此前商家侧没有任何入口</b>：只有入驻申请那一步能传（而线上入驻申请 0 条，
     * 商家都是直接建的），传完也看不到。于是「上架被拒 → 去哪补证」这条路在
     * B 端是断的 —— 商家看到「你还没有该授权」，然后没有下一步。
     *
     * <p>顺带告诉他<b>这张证能解锁哪几类</b>（按 {@code sys_auth_code.qual_type} 反查），
     * 否则他传完仍旧不知道自己换来了什么。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @GetMapping("/biz/qualifications")
    public MyQualificationsVO qualifications(
            @RequestParam(required = false) String entityNo) {
        // 多证照：证照管理页要能直接看另一张的证件，不必先切到那张证照下的某家店去。
        // 不传 = 当前证照（原行为）；传了别人的 = 403，不是静默回落
        String merchantNo = ownedEntity(entityNo);
        /*
         * **码 → 类目名在这一层拼**，不在商家域拼：商家域不读商品域的类目
         * （见 CategoryUsagePort 的说明，那条边界立过一次）。应用层同时看得见两个域，
         * 拼接放这里既不破边界，也不用为此新开一个 port。
         *
         * 为什么非拼不可：商家看的是「食品经营许可证能解锁：肉禽蛋、水产海鲜、熟食卤味」。
         * 只给码名的话，四条「食品经营许可证」在界面上一模一样，他分不出自己缺的是哪一类。
         */
        Map<String, List<String>> namesByCode = new java.util.LinkedHashMap<>();
        for (var lv1 : categoryTrees.tree()) {
            for (var lv2 : lv1.children()) {
                String code = lv2.requiredCode();
                if (code != null && !code.isBlank()) {
                    namesByCode.computeIfAbsent(code, k -> new java.util.ArrayList<>()).add(lv2.name());
                }
            }
        }
        List<AuthCodeInfoVO> catalog = governService.authCodeCatalog().stream()
                .map(a -> new AuthCodeInfoVO(a.code(), a.name(), a.requiredQualification(),
                        a.qualType(), namesByCode.getOrDefault(a.code(), List.of())))
                .toList();
        return new MyQualificationsVO(
                governService.qualifications(merchantNo),
                merchantQueryPort.authorizedCategoryCodes(merchantNo).stream().toList(),
                catalog);
    }

    /** @param categoryNames 挂着这个码的在售类目名 —— 商家看的是类目，不是码 */
    public record AuthCodeInfoVO(String code, String name, String requiredQualification,
                                 String qualType, List<String> categoryNames) {
    }

    /**
     * 传一张证。<b>传完不自动授码</b> —— 授权是平台看过证之后的动作。
     *
     * <p>这一点要在界面上说清楚：不说的话，商家传完就去上架，撞上同一句拒绝，
     * 而这一次他会认为是系统坏了。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @PostMapping("/biz/qualifications/save")
    public ai.neargo.shop.merchant.service.MerchantGovernService.QualificationVO saveQualification(
            @RequestBody SaveQualReq req) {
        FoundationTarget.requireMatching(req.entityNo(), req.storeNo());
        String merchantNo = ownedEntity(req.entityNo());
        return governService.saveQualification(merchantNo,
                new ai.neargo.shop.merchant.service.MerchantGovernService.SaveQualificationCommand(req.qualNo(), req.qualType(),
                        req.qualName(), req.qualNumber(), req.imageUrl(), req.expireAt()),
                merchantNo);
    }

    /**
     * @param items          已登记的证
     * @param grantedCodes   已获授权的类目码 —— 端上据此把「已解锁 / 待授权」标出来
     * @param catalog        码字典：这个码要哪一类证、对应哪些类目
     */
    public record MyQualificationsVO(List<ai.neargo.shop.merchant.service.MerchantGovernService.QualificationVO> items,
                                     List<String> grantedCodes,
                                     List<AuthCodeInfoVO> catalog) {
    }

    /** @param entityNo 传给哪张证照，可空 = 当前证照（存量单证照账号永远不传） */
    public record SaveQualReq(String qualNo, String qualType, String qualName,
                              String qualNumber, String imageUrl, Long expireAt, String entityNo, String storeNo) {
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @GetMapping("/biz/store")
    public StoreProfileVO store() {
        // 门面（公告/营业时间/地址/坐标）是**门店级**的，跟着 X-Store-No 走。
        // 不带门店号时后端取默认店 —— 单店商家的端上不用感知门店号
        return storeService.profile(BizContext.requireMerchantNo(),
                BizContext.current().currentStoreNo());
    }

    /**
     * 保存店铺资料。
     *
     * <p><b>「仅本社区」却一个社区都没选时会被拒</b>（ADR-009）：那等于把自己的货
     * 对所有人隐藏，而商家看到的只会是「保存成功、商品在架、订单为零」。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @PostMapping("/biz/store")
    public StoreProfileVO saveStore(@RequestBody StoreReq req) {
        // 背景图随整张表单一起存；不传（老版本 B 端）= 不改，空串 = 清掉
        if (req.bannerUrl() != null) {
            storeService.saveBanner(BizContext.requireMerchantNo(),
                    BizContext.current().currentStoreNo(), req.bannerUrl());
        }
        return storeService.save(BizContext.requireMerchantNo(),
                BizContext.current().currentStoreNo(),
                new MerchantStoreService.SaveCommand(
                        req.announcement(), req.announcementUntil(),
                        req.openHours(), req.address(), req.addressDetail(),
                        req.featured(),
                        req.serviceScope(), req.serviceCommunityNos(), req.serviceCityCode(),
                        req.fulfillmentReach(), req.serviceAreas(), req.latE6(), req.lngE6()));
    }

    /**
     * 范围预览：<b>保存之前</b>先看这一组范围会覆盖到哪儿、那儿有多少买家。
     *
     * <p><b>用 POST 不是 GET</b>（计划里写的是 GET）：入参是一串
     * {@code {level, refCode, mode}}，塞进 query string 既难读又有长度上限。
     * 它<b>只读、不写库</b>，这一点靠注释与用例保证，不靠动词。
     *
     * <p>覆盖数走 {@code previewReachable} —— 与真正的可见性<b>同一段展开代码</b>。
     * 另算一遍的话商家会照着预览做决定，保存之后才发现覆盖到的不是他看到的那些。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @PostMapping("/biz/store/scope-preview")
    public ScopePreviewVO scopePreview(@RequestBody ScopePreviewReq req) {
        String merchantNo = BizContext.requireMerchantNo();
        var next = req.areas() == null ? java.util.List.<String[]>of()
                : req.areas().stream()
                        .map(a -> new String[]{a.level(), a.refCode(), a.mode(), a.geometry()})
                        .toList();
        /*
         * 两个数都按**当前门店**算（V381 经营范围改门店级）：店主改的是这家店的范围，
         * 拿主体并集当「改之前」的话，多店商家看到的增减是错的。
         */
        String storeNo = BizContext.current().currentStoreNo();
        var after = merchantQueryPort.previewReachable(merchantNo, storeNo, next);
        var before = merchantQueryPort.reachableCommunities(merchantNo, storeNo);
        /*
         * 两个数都给：光给「改成这样会覆盖 12 个」，商家答不出「那是多了还是少了」——
         * 而他真正要决定的是增减。差值让端上自己算，两个基数都在这儿。
         */
        return new ScopePreviewVO(
                before.size(), communityQueryPort.buyerCountIn(before),
                after.size(), communityQueryPort.buyerCountIn(after));
    }

    public record ScopePreviewReq(java.util.List<AreaItem> areas) {
        /**
         * @param mode     INCLUDE / EXCLUDE，空按 INCLUDE
         * @param geometry 仅 {@code level=POLYGON}：顶点 JSON 字符串 {@code [[lngE6,latE6],…]}（经度在前、整数 E6），
         *                 与保存、回读同一格式；不合法回 10473
         */
        public record AreaItem(String level, String refCode, String mode, String geometry) {
        }
    }

    /**
     * @param currentCommunities 现在覆盖几个聚落
     * @param currentBuyers      现在这些聚落里有几个<b>能定位的</b>买家
     * @param nextCommunities    改成这一组之后覆盖几个
     * @param nextBuyers         改成这一组之后有几个
     */
    public record ScopePreviewVO(int currentCommunities, int currentBuyers,
                                 int nextCommunities, int nextBuyers) {
    }

    /**
     * 只改公告。**与整份门面资料分开的一条路** —— 公告一天可能改两次，
     * 而地址、营业时间一年改几次；混在一个保存里，改一句话要连带提交全部字段。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @PostMapping("/biz/store/announcement")
    public StoreProfileVO saveAnnouncement(@RequestBody AnnouncementReq req) {
        return storeService.saveAnnouncement(BizContext.requireMerchantNo(),
                BizContext.current().currentStoreNo(), req.announcement(), req.announcementUntil(),
                req.alsoStoreNos());
    }

    /**
     * 从「常用」里删一条。**独立一条路而不是塞进保存** ——
     * 删掉一句候选语不该顺带把当前公告改掉。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @PostMapping("/biz/store/announcement/recent/remove")
    public StoreProfileVO dropRecentAnnouncement(@RequestBody RecentReq req) {
        return storeService.dropRecentAnnouncement(BizContext.requireMerchantNo(),
                BizContext.current().currentStoreNo(), req.text());
    }

    /**
     * @param announcementUntil 失效时刻（epoch 毫秒），空 = 长期
     * @param alsoStoreNos      同时发到这些门店（多店主体）。空 = 只发当前店 ——
     *                          「南门店今天停电」只对一家成立，所以默认不带
     */
    public record AnnouncementReq(String announcement, Long announcementUntil,
                                  java.util.List<String> alsoStoreNos) {
    }

    /** @param text 要从常用里删掉的那一句，按原文匹配 */
    public record RecentReq(String text) {
    }


    /**
     * 我的收款进件状态（每通道一条）。
     *
     * <p><b>它回答的是「我能收钱了吗、卡在哪」</b> —— 与入驻审核是两件事：
     * 入驻过了店就能开、货能上架，但通道没批就收不了钱，
     * 而这个状态此前在 B 端完全看不到。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/merchant/payment")
    public List<PaymentApplymentVO> payments(@RequestParam(required = false) String entityNo, HttpServletRequest request) {
        var target = paymentAccess.require(request, ownedEntity(entityNo), null);
        java.util.function.Supplier<List<PaymentApplymentVO>> notOpened = () -> paymentService.notOpened(target.entityNo());
        var rows = channelListing == null ? notOpened.get() : channelListing.list(target.entityNo(), notOpened);
        return rows.stream()
                .filter(row -> nz(row.storeNo()).isBlank() || target.storeNo().equals(row.storeNo()))
                .toList();
    }

    /** 主体页渠道列表读支付侧渠道账户（TDD-门店代码与商户渠道展示 C1）；没有支付商户或未装配时给「未开通」占位，不读本地进件表（TDD-B端接口新分库10500修复 D2） */
    private ai.neargo.shop.payclient.MerchantChannelListing channelListing;

    @Autowired(required = false)
    public void setChannelListing(ai.neargo.shop.payclient.MerchantChannelListing channelListing) {
        this.channelListing = channelListing;
    }

    /**
     * 我的欠款：余额与流水。
     *
     * <p><b>商家必须看得到。</b>货款被扣了一部分而他不知道为什么，
     * 第一反应是平台少给了钱 —— 而流水里每一笔都指得出源头与扣自哪一批。
     *
     * <p>放在<b>商家域</b>而不是结算域：欠款表是 {@code mch_*}，
     * 而 shop-settle 不依赖 shop-merchant（架构守卫拦）。
     * API 设计文档里原写的 {@code /biz/settle/debt} 已按这个事实改过。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/merchant/debt")
    public DebtVO debt() {
        String no = ownedEntity(null);
        return new DebtVO(debtService.balanceOf(no), debtService.txns(no));
    }

    /** @param balanceMinor 当前欠款（分）。0 = 没有欠款，端上不必显示这一块 */
    public record DebtVO(long balanceMinor,
                         List<ai.neargo.shop.merchant.service.DebtService.TxnVO> txns) {
    }

    /**
     * 本店<b>能开的全部收款通道</b>，含还没开的。
     *
     * <p>与 {@code GET /biz/merchant/payment} 的区别：那条只回答「已经开了的怎么样了」，
     * 而商家问的第一个问题往往是<b>「我还能开什么」</b> ——
     * 只给已开通的列表，页面就永远长不出「去开通支付宝」那个入口，
     * 而后端明明支持多通道。
     *
     * <p>路径用<b>单数</b>：/biz 与 /mp 的资源段一律单数（复数是 /ops 的约定），
     * 有守卫盯着。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @GetMapping("/biz/merchant/pay-channel")
    public List<PaymentApplymentVO> payChannels(@RequestParam(required = false) String entityNo, HttpServletRequest request) {
        String entity = paymentAccess.require(request, ownedEntity(entityNo), null).entityNo();
        List<PaymentApplymentVO> notOpened = paymentService.notOpened(entity);
        List<PaymentApplymentVO> rows = new java.util.ArrayList<>(
                channelListing == null ? List.of() : channelListing.list(entity, List::of));
        // 支付侧还没有的渠道补「未开通」占位：这一页要回答「我还能开什么」
        var known = rows.stream().map(PaymentApplymentVO::payChannel).collect(java.util.stream.Collectors.toSet());
        notOpened.stream().filter(row -> !known.contains(row.payChannel())).forEach(rows::add);
        return rows;
    }

    /**
     * 补交资料并提交进件。<b>已只读（台湾 P0 S4b），见 {@link #legacyPaymentWrite}。</b>
     *
     * <p>结算账号<b>明文只在这一次请求里存在</b>：转给通道，库里只留掩码，
     * 回显给任何端的也只有掩码 —— 包括商家自己（ADR-002 §5）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @PostMapping("/biz/merchant/payment")
    public PaymentApplymentVO submitPayment(@RequestBody PaymentReq req,
            @RequestParam(required = false) String storeNo, HttpServletRequest request) {
        String rowStore = nz(req.storeNo()).isBlank() ? storeNo : req.storeNo();
        paymentAccess.require(request, ownedEntity(req.entityNo()), rowStore);
        throw legacyPaymentWrite("submit");
    }

    /**
     * 为某家门店<b>单独进件</b>，拿一个独立的收款号 —— 这是「分开结算」的入口。<b>已只读（S4b）。</b>
     *
     * <p>不调它就是合并结算：门店不配号，走主体默认号。
     * 两种模式都是配置的结果，<b>没有开关</b>。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @PostMapping("/biz/merchant/payment/store/{storeNo}")
    public PaymentApplymentVO openStorePayment(@PathVariable String storeNo,
                                               @RequestBody(required = false) PaymentReq req, HttpServletRequest request) {
        var target = paymentAccess.require(request, null, storeNo);
        if (req != null) target.check(req.entityNo(), req.storeNo());
        throw legacyPaymentWrite("store");
    }

    /**
     * 主动回查通道结果。<b>已只读（S4b），回查改走 {@code POST /biz/entity/onboarding-status/refresh}。</b>
     *
     * <p>留这个入口是因为<b>回调会丢</b>。没有它的话，回调丢了商家就永远停在「审核中」，
     * 只能打电话给运营 —— 而运营也没有别的办法。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.FINANCE + "')")
    @PostMapping("/biz/merchant/payment/{payChannel}/refresh")
    public PaymentApplymentVO refreshPayment(@PathVariable String payChannel,
                                             @RequestParam(required = false) String storeNo,
                                             @RequestBody(required = false) Target target,
                                             HttpServletRequest request) {
        String rowStore = target == null || nz(target.storeNo()).isBlank() ? storeNo : target.storeNo();
        paymentAccess.require(request, target == null ? null : target.entityNo(), rowStore);
        throw legacyPaymentWrite("refresh");
    }

    private static final Logger LEGACY_PAYMENT = LoggerFactory.getLogger("ai.neargo.shop.legacy.payment-onboarding");

    /**
     * 旧收款进件三个写口只读（台湾 P0 S4b）：进件改走 near-pay 主体草稿 / 渠道申请，{@code mch_payment_merchant} 不再写。
     * 越权仍先回 403（归属校验在前）；放行的一律 {@code CLIENT_UPGRADE_REQUIRED}，旧 App 进升级页。
     * 每次拒绝记一行固定格式日志作调用量（P6 上线两个版本后据此下线读口）。
     */
    private static BizDetailedException legacyPaymentWrite(String endpoint) {
        LEGACY_PAYMENT.info("legacy_payment_onboarding_write_rejected endpoint={}", endpoint);
        return new BizDetailedException(ErrorCode.CLIENT_UPGRADE_REQUIRED,
                Map.of("reason", "LEGACY_PAYMENT_ONBOARDING_READ_ONLY"));
    }

    /**
     * @param settleAccount 结算账号明文。**不落库、不进日志**
     * @param storeNo       为哪家门店进件；**为空 = 主体级默认号**（单店永远走这条）
     */
    public record PaymentReq(String payChannel, String settleAccountType, String settleAccount,
                             List<String> licenses, String contactName, String contactPhone,
                             String storeNo, String entityNo) {
    }

    // ---------------------------------------------------------------- 门店管理（M6）

    /**
     * 我的门店（含停用的）。停用的也要看得见 —— 看不见的话商家会以为店被删了。
     *
     * <p><b>这是「我能进哪几家店」的自查，不是门店管理</b>，所以不要 {@code biz:store}：
     * 端上的门店切换器就靠它。要了管理权限的后果是店员一家店都切不了 ——
     * 而「A 店店长 + B 店店员」这种人恰恰是多门店授权的主要用途。
     *
     * <p>范围由 {@link BizContext#storeNos()} 划定，与其余 {@code /biz/**} 同一口径：
     * 老板拿到主体全部门店，店员只拿到被授权的那几家。
     * <b>放开权限的同时必须裁剪</b>，否则店员会看到他进不去的店。
     */
    @GetMapping("/biz/store/list")
    public List<StoreVO> storeList() {
        BizContext ctx = BizContext.current();
        return storeAdminService.list(BizContext.requireMerchantNo()).stream()
                .filter(s -> ctx.owner() || ctx.storeNos().contains(s.storeNo()))
                .toList();
    }

    /**
     * 新建门店。**超出额度直接拒** —— 建出来却打不开的店比拒绝更难解释。
     * 额度现在来自配置（默认 1，与单店时代一致），M4 Plan 落地后由订阅档位决定。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/create")
    public StoreVO createStore(@RequestBody StoreCreateReq req) {
        /*
         * 「这家店挂在哪张证照下」（02 屏）。不传 = 当前证照，与单证照时代一模一样。
         *
         * 注意额度是**按证照**算的（mch_entity_plan 挂在 entity_no 上），所以挂到
         * 另一张证照下时，撞的是那张的额度 —— 这正是应该的：额度是那张证照买的。
         */
        FoundationTarget.requireMatching(req.entityNo(), req.storeNo());
        String merchantNo = ownedEntity(req.entityNo());
        return storeAdminService.create(merchantNo, new StoreAdminService.CreateCommand(
                req.name(), req.address(), req.businessTypeCode(), req.operationNo(),
                req.categoryNos() == null ? List.of() : req.categoryNos()));
    }

    /**
     * 这家店的经营类目（货架）。
     *
     * <p>与 {@code mch_entity.category_codes} 是两件事：那是<b>平台批的证</b>
     * （能不能卖这类），这是<b>商家的货架</b>（店里怎么摆）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @GetMapping("/biz/store/categories")
    public List<StoreCategoryService.StoreCategoryVO> storeCategories(
            @RequestParam(required = false) String storeNo) {
        /*
         * **认 "default"**，与同一个控制器里的送货方式那两条一致（见 storeFulfillment）。
         *
         * <p>端上深链进来时门店列表还没加载完，那一刻它只知道「我要当前门店的」——
         * 建品页就是这么撞上的：它按约定发了 default，而这条端点当时不认，
         * 于是「本店常卖」整段不显示，看起来与改版前一模一样，没有任何迹象说明少了一段。
         * 一个端点认、另一个不认，是最容易在深链场景下露出来的那种不一致。
         */
        String merchantNo = BizContext.requireMerchantNo();
        String resolved = "default".equals(storeNo) ? defaultStoreNo(merchantNo) : BizContext.requestedStore(storeNo);
        return resolved == null ? List.of() : storeCategoryService.list(merchantNo, resolved);
    }

    /** 这家主体的默认门店号；一家店都没有时返回 null（新入驻的那一刻） */
    private String defaultStoreNo(String merchantNo) {
        var stores = storeAdminService.list(merchantNo);
        return stores.stream().filter(x -> Boolean.TRUE.equals(x.isDefault())).findFirst()
                .or(() -> stores.stream().findFirst())
                .map(StoreVO::storeNo)
                .orElse(null);
    }

    /**
     * 整份替换这家店的类目 —— 勾选式界面的天然形状。
     *
     * <p><b>删掉一个底下还有商品的类目会被拒</b>：不拦的话那些商品会挂在一个
     * 这家店已经不存在的货架上，店铺页里就此消失，而商家在商品列表里还看得到它们。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/categories")
    public List<StoreCategoryService.StoreCategoryVO> saveStoreCategories(@RequestBody @Valid StoreCategoriesReq req) {
        var items = req.items() == null ? List.<StoreCategoryService.Item>of()
                : req.items().stream()
                        .map(i -> new StoreCategoryService.Item(
                                i.categoryNo(), i.displayName(), i.sort()))
                        .toList();
        return storeCategoryService.replace(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()), items);
    }

    /**
     * 旧路径，pocket 切换后删除（n_base 路径对照表）。
     * @deprecated 用 {@code GET /biz/store/categories?storeNo=}
     */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE + "')")
    @GetMapping("/biz/store/{storeNo}/categories")
    public List<StoreCategoryService.StoreCategoryVO> legacyStoreCategories(@PathVariable String storeNo) {
        return storeCategories(storeNo);
    }

    /**
     * 旧路径，pocket 切换后删除（n_base 路径对照表）。
     * @deprecated 用 {@code POST /biz/store/categories}（storeNo 在请求体）
     */
    @Deprecated
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/{storeNo}/categories")
    public List<StoreCategoryService.StoreCategoryVO> legacySaveStoreCategories(
            @PathVariable String storeNo, @RequestBody @Valid StoreCategoriesReq req) {
        return saveStoreCategories(new StoreCategoriesReq(storeNo, req.items()));
    }

    /** 改门店名与地址。门面其余部分（公告/营业时间/主推）走 {@code POST /biz/store}。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/rename")
    public StoreVO renameStore(@RequestBody StoreCreateReq req) {
        return storeAdminService.rename(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()),
                req.name(), req.address());
    }

    /**
     * 设这家店的门店代码（V357）—— 对外链接 {@code hxmall.top/s/<代码>} 里露出来的那一段。
     *
     * <p>传空串就是清掉它，链接回落系统发的店铺码。
     * 格式与保留词由 {@code StoreSlugs} 判，端上那份提示要与它同口径。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/slug")
    public StoreVO setStoreSlug(@RequestBody SlugReq req) {
        return storeAdminService.setSlug(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()), req.slug());
    }

    /** 停用 / 启用。**默认店不能停用** —— 停掉之后「这个主体的店在哪」就没有答案了。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/status")
    public StoreVO setStoreStatus(@RequestBody StatusReq req) {
        return storeAdminService.setStatus(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()), req.enable());
    }

    /** 转移默认店。显式动作 —— 「新店可勾选默认」会出现两家默认或零家默认的中间态。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/default")
    public StoreVO setDefaultStore(@RequestBody StoreRefReq req) {
        return storeAdminService.setDefault(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()));
    }

    /**
     * 换这家店的收款商户号。
     *
     * <p>只能挑本主体已开通的号；传空 = 回到主体默认号（合法操作，不是清空错误）。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STORE_ADMIN + "')")
    @PostMapping("/biz/store/payment")
    public StoreVO setStorePayment(@RequestBody StorePaymentReq req) {
        return storeAdminService.setPayment(BizContext.requireMerchantNo(), BizContext.requestedStore(req.storeNo()),
                req.payMerchantNo());
    }

    /**
     * @param categoryNos 这家店摆哪些货架；<b>为空 = 复制默认店的</b>（多门店商家开分店
     *                    卖的多半是同一批货），没有默认店则先空着，建品时自动加入
     */
    /**
     * @param entityNo 这家店挂在哪张证照下（02 屏「选/建证照」）。
     *                 <b>可空 = 当前证照</b> —— 只有一张证照的账号端上整个不渲染这一步
     */
    public record StoreCreateReq(String name, String address, List<String> categoryNos,
                                 String entityNo, String businessTypeCode, String operationNo, String storeNo) {
    }

    /** @param storeNo 哪家店；不传 = 本次请求的门店（X-Store-No，09-API设计 §0.6） */
    public record StoreCategoriesReq(String storeNo, List<@jakarta.validation.constraints.NotNull @Valid StoreCategoryItemReq> items) {
    }

    public record StoreCategoryItemReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64) String categoryNo,
                                       String displayName, Integer sort) {
    }

    /** 门店代码。**null 与空串都表示清掉** —— 取错名字想撤回是真会发生的动作 */
    public record SlugReq(String storeNo, String slug) {
    }

    /**
     * 门店启停（09-API设计 §3.3）：新形状 {@code {lifecycle: ACTIVE | DISABLED}}，只动生命周期。
     * 过渡期还收旧形状 {@code {active: bool}} 与 {@code lifecycle=READONLY}（= DISABLED）；响应只回新值。
     */
    public record StatusReq(String storeNo, Boolean active, String lifecycle, String status) {
        public StatusReq(Boolean active) {
            this(null, active, null, null);
        }

        /**
         * 要不要启用。优先读 {@code lifecycle}（旧端发的 {@code status} 同义）；值不认识 → 400。
         * 都没带时沿用旧口径：{@code active} 不是 true 就是停用。
         */
        public boolean enable() {
            String v = lifecycle != null && !lifecycle.isBlank() ? lifecycle : status;
            if (v != null && !v.isBlank()) {
                return switch (v) {
                    case "ACTIVE" -> true;
                    case "DISABLED", "READONLY" -> false;
                    default -> throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
                };
            }
            return Boolean.TRUE.equals(active);
        }
    }

    public record StorePaymentReq(String storeNo, String payMerchantNo) {
    }

    /** 只带门店号的写操作（设默认店）；不传 = 本次请求的门店（X-Store-No，09-API设计 §0.6） */
    public record StoreRefReq(String storeNo) {
    }

    /** 对齐 shared {@code StoreProfile}。 */
    /** @param latE6 门店坐标（gcj02，E6）；不传 = 不改 */
    public record StoreReq(String announcement, Long announcementUntil,
                           String openHours, String address, String addressDetail,
                           List<String> featured, String serviceScope,
                           List<String> serviceCommunityNos, String serviceCityCode,
                           String fulfillmentReach,
                           List<MerchantStoreService.AreaCommand> serviceAreas,
                           Integer latE6, Integer lngE6,
                           String bannerUrl) {
    }

    /** 申请单状态 → B 端口径。PENDING 在端上叫 APPLYING（「已提交，等着」）。 */
    static String applyStatus(MerchantApplyVO apply) {
        if (apply == null) {
            return "NONE";
        }
        return switch (apply.status()) {
            case "PENDING" -> "APPLYING";
            case "REVIEWING" -> "REVIEWING";
            case "REJECTED" -> "REJECTED";
            // APPROVED 但查不到商家主体：审核事务只提交了一半，属于故障而不是某个状态。
            // 报 APPLYING 会让商家一直等一个不会来的结果，所以照实说「被驳回了」更不对 ——
            // 这里返回 NONE 让前端引导重新提交，同时运营侧的审计日志里查得到那次通过
            default -> "NONE";
        };
    }

    /** 商家主体状态 → B 端口径。BANNED 与 SUSPENDED 在端上不区分：都是「不能干活」。 */
    /**
     * 经营状态 → B 端口径。
     *
     * <p><b>FROZEN 被折叠进 SUSPENDED</b>，这是有意的：B 端要回答的只有
     * 「我现在能不能干活」，冻结与封禁对这个问题的答案一样。
     * 所以 shared 的 {@code MerchantStatus} 里**不该有 FROZEN** ——
     * 它永远不会被下发，写进端上契约只会变成一个筛不出东西的死分支。
     *
     * <p>兜底方向是 SUSPENDED 而不是 ACTIVE：将来库里多出一个没人认识的状态时，
     * 宁可误挡也不能误放 —— 放错了是让一家本该停业的店继续卖货。
     */
    static String bizStatus(String status) {
        if ("ACTIVE".equals(status)) {
            return "ACTIVE";
        }
        /*
         * **待补证照要单独有一个词，不能折叠进 SUSPENDED。**
         *
         * 其余非 ACTIVE 状态（SUSPENDED / FROZEN / 未知）折叠是对的 ——
         * 冻结与封禁对「我现在能不能干活」的答案一样：不能。
         * 但快速开店建出来的占位主体答案是「能干活，只是还不能开张营业」：
         * 他要进经营台录商品、配范围、加员工。折叠成 SUSPENDED 的话
         * b-app 会把他当成被封禁的店，整个工作台按停业渲染 —— 而他什么也没做错。
         */
        if (ai.neargo.shop.merchant.entity.MchEntity.PENDING_LICENSE.equals(status)) {
            return "PENDING_LICENSE";
        }
        return "SUSPENDED";
    }

    /** 登录人自己的手机号：UserVO 与员工账号两条路都给完整号（本人不脱敏）。 */
    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /**
     * 与 C 端 {@code MpCatalogController.ApplyReq} 同构 —— 同一件事的两个入口，
     * 入参分岔迟早让两边的校验走偏。
     */
    public record ApplyReq(String name, String subject, String contactName, String contactPhone,
                           String category, String desc, String serviceScope,
                           List<String> communityNos, List<String> licenses,
                           Boolean asPickupPoint,
                           /** 行业。**决定可选的主体类型** —— 线上业态不能选小微 */
                           String industry,
                           /**
                            * 结构化资质（V79）。与上面的 {@code licenses}（纯图片 URL）并存：
                            * 只有这一份带类型/证号/有效期，**审核通过时才转得进
                            * {@code mch_qualification}** —— 而上架的两个闸门读的就是那张表。
                            * 可空：存量端上还在只传 licenses。
                            */
                           List<OpsService.QualificationItem> qualificationItems,
                           String entityNo, String storeNo) {
    }

    /** 对齐 shared {@code MerchantProfile}。 */
    /**
     * @param industry    行业。B 端要展示它，也要在「改主体」时据此判断哪些主体可选
     * @param description 店铺简介。C 端门店页展示的就是它
     * @param fundsMode   资金路径 AGGREGATED/DIRECT。<b>B 端靠它决定价格字段怎么叫</b> ——
     *                    归集路径下平台是销售主体、最终售价由平台定，商家填的是
     *                    「期望收购价」；直连路径下他自己就是销售主体，那就是售价。
     *                    还没进件的申请人为空 —— 那时资金路径尚未确定
     */
    public record MerchantProfileVO(String merchantNo, String name, String logo, String status,
                                    String subject, String tier, String phone,
                                    boolean isPickupPoint, String pickupNo, String rejectReason,
                                    String industry, String description, String fundsMode,
                                    /**
                                     * <b>《商家服务协议》还没人勾</b>（三期）。
                                     *
                                     * <p>只在<b>代填的单子</b>上为真：运营代商家进件时不能替他勾协议，
                                     * 那张单落库时 {@code agreed_at} 是空的。
                                     *
                                     * <p><b>为什么不是「agreed_at 为空就为真」</b>：存量单子这一列
                                     * 同样全是空的（协议勾选此前从没落过库，{@code agreed} 传到
                                     * {@code LoginCommand} 就断了）。那样判的话，
                                     * 全体存量商家明天一早都会看到一条「你还没同意协议」——
                                     * 而他们当初确实勾过，只是没人记下来。
                                     *
                                     * <p>当前<b>只提示不拦截</b>（三期决策②）：今天没有提现可挂，
                                     * 而拦上架或拦收款会打断一家已经审核通过的店的生意 ——
                                     * 协议没勾是平台流程造成的（运营代填），代价不该由商户承担。
                                     */
                                    boolean agreementPending,
                                    /**
                                     * 多少人收藏了这家店（§8.2 批 2）。
                                     *
                                     * <p><b>商家看不到这个数就不会去经营收藏者</b> —— 收藏功能上线
                                     * 至今线上 0 行，入口在、接口通，没人点是因为收藏了什么都不发生，
                                     * 而商家这边连「有多少人收藏了我」都不知道。
                                     *
                                     * <p>现算（`countByMerchant` 内部绕数据域）：没有哪张表在维护这个数。
                                     * 还没进件的那一支恒 0 —— 那时店都还没有。
                                     */
                                    int favoriteCount,
                                    /** 当前登录账号的显示名（用户名，§账号管理）。空=没设过，端上显示「未设置」 */
                                    String displayName, String currentStoreNo,
                                    /**
                                     * 当前登录个人账号的已验证登录标识（TDD-注册地区与三步建店 AC12）：
                                     * 有手机号给手机号（与 phone 同格式），没有给归一化邮箱；员工会话或取不到为 null
                                     */
                                    String account,
                                    /** 已认证会话类型，登录和冷启动一致；不是按手机号推测角色。 */
                                    String subjectKind,
                                    LoginIdentityService.Identity currentIdentity, String userNo) {

        public MerchantProfileVO(String merchantNo, String name, String logo, String status,
                                 String subject, String tier, String phone,
                                 boolean isPickupPoint, String pickupNo, String rejectReason,
                                 String industry, String description, String fundsMode,
                                 boolean agreementPending, int favoriteCount, String displayName,
                                 String currentStoreNo, String account, String subjectKind,
                                 LoginIdentityService.Identity currentIdentity) {
            this(merchantNo,name,logo,status,subject,tier,phone,isPickupPoint,pickupNo,rejectReason,
                    industry,description,fundsMode,agreementPending,favoriteCount,displayName,currentStoreNo,
                    account,subjectKind,currentIdentity,null);
        }

        public MerchantProfileVO(String merchantNo, String name, String logo, String status,
                                 String subject, String tier, String phone,
                                 boolean isPickupPoint, String pickupNo, String rejectReason,
                                 String industry, String description, String fundsMode,
                                 boolean agreementPending, int favoriteCount,
                                 String displayName, String currentStoreNo, String account, String subjectKind) {
            this(merchantNo, name, logo, status, subject, tier, phone, isPickupPoint, pickupNo, rejectReason,
                    industry, description, fundsMode, agreementPending, favoriteCount, displayName, currentStoreNo,
                    account, subjectKind, null);
        }

        public MerchantProfileVO(String merchantNo, String name, String logo, String status,
                                 String subject, String tier, String phone,
                                 boolean isPickupPoint, String pickupNo, String rejectReason,
                                 String industry, String description, String fundsMode,
                                 boolean agreementPending, int favoriteCount,
                                 String displayName, String currentStoreNo, String account) {
            this(merchantNo, name, logo, status, subject, tier, phone, isPickupPoint, pickupNo, rejectReason,
                    industry, description, fundsMode, agreementPending, favoriteCount, displayName, currentStoreNo,
                    account, null);
        }

        /** 不带登录标识的旧构造 */
        public MerchantProfileVO(String merchantNo, String name, String logo, String status,
                                 String subject, String tier, String phone,
                                 boolean isPickupPoint, String pickupNo, String rejectReason,
                                 String industry, String description, String fundsMode,
                                 boolean agreementPending, int favoriteCount,
                                 String displayName, String currentStoreNo) {
            this(merchantNo, name, logo, status, subject, tier, phone, isPickupPoint, pickupNo, rejectReason,
                    industry, description, fundsMode, agreementPending, favoriteCount, displayName, currentStoreNo,
                    null);
        }
    }
}
