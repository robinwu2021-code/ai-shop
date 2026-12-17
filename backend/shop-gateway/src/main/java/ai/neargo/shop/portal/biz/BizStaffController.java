package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.gateway.core.function.FunctionRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.merchant.dto.RoleVO;
import ai.neargo.shop.merchant.dto.StaffLogVO;
import ai.neargo.shop.merchant.dto.StaffVO;
import ai.neargo.shop.merchant.service.MerchantRoleService;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.platform.perm.PermConfigService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 商家端 · <b>谁能在这家店干什么</b>：员工、逐店授权、自定义角色。
 *
 * <p>从 {@code BizMerchantController} 抽出来的第二块（架构评审 §5.2）。
 * 一次带走四个资源（{@code staff}/{@code roles}/{@code role}/{@code role-perms}），
 * 是那个类里最大的一块。
 *
 * <p><b>这一整块共用同一档权限：{@code biz:store:admin}（只有老板）</b>，
 * 而且这不是巧合 —— 「谁给谁加了什么权限」本身就是权限信息，
 * 能看它的人不该比能改它的人多。放在一个类里，
 * 这条口径就成了看得见的类不变量，而不是散在九个节里各写一遍的注解。
 *
 * <p>纯搬家：方法体、注解、路径、权限码<b>逐字未动</b>。
 *
 * <p><b>遗留的命名不一致，故意没在这次改</b>：列表与新建走 {@code /biz/roles}，
 * 改名与删除却走 {@code /biz/role/{roleCode}}。内聚判据原本把这两种写法数成两个资源
 * （所以本类一度显示 4 个），已改成单复数归一 —— 但归一是<b>让判据别误报</b>，
 * 不是说这处不一致不存在。要统一得改 URL，那是<b>行为变化</b>：
 * 装在用户手机上的旧版 b-app 还在打老路径，跟这次搬家混在一起出问题会不知道回滚哪个。
 */
@Profile("api")
@RestController
@Validated
public class BizStaffController {

    private final MerchantStaffService staffService;
    private final MerchantRoleService roleService;
    private final PermConfigService permConfig;
    @Autowired private RoleTemplatePolicy templatePolicy;
    @Autowired private ai.neargo.shop.merchant.service.RoleCatalog catalog;

    /** 门店型员工（19 号方案 §15）；字段注入是为了不动构造器 */
    @Autowired(required = false)
    private ai.neargo.shop.merchantbridge.impl.StoreOnlyStaffService storeOnly;

    /** 功能点登记表；字段注入是为了不动构造器。取不到时（切片测试）不过滤。 */
    @Autowired
    private ObjectProvider<FunctionRegistry> registry =
            new StaticListableBeanFactory().getBeanProvider(FunctionRegistry.class);

    public BizStaffController(MerchantStaffService staffService, MerchantRoleService roleService,
                              PermConfigService permConfig) {
        this.staffService = staffService;
        this.roleService = roleService;
        this.permConfig = permConfig;
    }

    /**
     * 停用 / 启用的入参。
     *
     * <p><b>与 {@code BizMerchantController.StatusReq} 形状相同，但没有共用一个类型</b>：
     * 那个是「这家<b>门店</b>停不停业」，这个是「这个<b>人</b>还在不在职」。
     * 现在长得一样是巧合 —— 共用的话，将来门店停业要加一个「停业公告」字段，
     * 就会顺手加到员工停用的请求体上。
     */
    public record StatusReq(@jakarta.validation.constraints.NotNull Boolean active) {
    }

    /** 新路径（09-API设计 §0.6）的员工号在请求体里 */
    public record StaffStatusReq(@jakarta.validation.constraints.NotBlank String mchAccountNo, @jakarta.validation.constraints.NotNull Boolean active) {
    }

    // ---------------------------------------------------------------- 员工与授权（B-11.10）

    /** 员工列表（含停用的）。手机号脱敏 —— 完整号回显等于一次交出全体员工的通讯录。 */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/staff")
    public List<StaffVO> staffList() {
        return staffService.list(BizContext.requireMerchantNo());
    }

    /**
     * 加员工（A1）。不建会员帐号：建本主体登录人；{@code password} 有则用之，没有则用预设密码、首登改密。
     * 只给手机且已存在（含已停用）时重新启用，而不是报「已存在」：离职再回来是常事。
     * 旧 App 传 {@code accountKind=STORE_ONLY} 照旧回临时密码。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff")
    @Transactional(
            transactionManager = ai.neargo.shop.common.config.ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO addStaff(@RequestBody @jakarta.validation.Valid StaffReq req) {
        var adoption = req.adoption();
        if (adoption != null) {
            if (!BizContext.current().owner() || !BizContext.requireStoreNo().equals(req.storeNo())
                    || req.role() != null) throw BizException.of(ErrorCode.FORBIDDEN);
            String role = catalog.adopt(templatePolicy.current(), BizContext.requireMerchantNo(),
                    ai.neargo.shop.auth.SecurityUtils.currentUserNo(), adoption.templateCode(), adoption.rev(), adoption.name(), adoption.requestNo());
            req = new StaffReq(req.loginPhone(), req.displayName(), req.loginEmail(), req.employeeCode(),
                    req.storeNo(), role, req.accountKind(), req.password());
        }
        if (ai.neargo.shop.merchant.entity.MchAccount.KIND_STORE_ONLY.equals(req.accountKind())) {
            // 门店型（19 号方案 §15.5 A7）：不能带手机或 Email；门店与角色必填；临时密码只在这次响应里出现
            if (req.loginPhone() != null || req.loginEmail() != null || req.storeNo() == null || req.role() == null
                    || storeOnly == null) {
                throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
            }
            String merchantNo = BizContext.requireMerchantNo();
            var created = storeOnly.create(merchantNo, req.displayName(), req.employeeCode(), req.storeNo(),
                    req.role(), actorAccountNo(merchantNo));
            return created.staff().withTempPassword(created.tempPassword(), created.tempPasswordExpiresAt());
        }
        if (req.accountKind() != null && !ai.neargo.shop.merchant.entity.MchAccount.KIND_CONTACT.equals(req.accountKind())) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        }
        // A1（表结构方案 §11.2）：一条路；不传密码用预设密码并要求首登改密，没配预设密码拒绝
        String merchantNo = BizContext.requireMerchantNo();
        return staffService.create(merchantNo, phoneOf(req.loginPhone()), emailOf(req.loginEmail()), req.displayName(),
                req.employeeCode(), req.storeNo(), req.role(), req.password(), actorAccountNo(merchantNo));
    }

    /**
     * A2 重设员工密码：仅主体属主。
     * 不传 {@code password} 用预设密码并要求首登改密。吊销该员工全部会话。响应不含密码。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/password")
    public StaffVO resetPassword(@RequestHeader("Idempotency-Key")
                                 @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String key,
                                 @RequestBody @jakarta.validation.Valid PasswordResetReq req) {
        BizContext ctx = BizContext.current();
        if (!ctx.owner()) throw BizException.of(ErrorCode.FORBIDDEN);
        String merchantNo = BizContext.requireMerchantNo();
        return staffService.resetPassword(merchantNo, req.mchAccountNo(), req.password(), ctx.owner(),
                ctx.currentStoreNo(), actorAccountNo(merchantNo));
    }

    public record PasswordResetReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64)
                                   String mchAccountNo,
                                   @jakarta.validation.constraints.Size(min = 6, max = 32) String password) {
        /** 密码框留空等同不传：用预设密码 */
        public PasswordResetReq {
            if (password != null && password.isBlank()) password = null;
        }

        @Override public String toString() { return "PasswordResetReq[" + mchAccountNo + "]"; }
    }

    /** A4 员工本人改密码（员工会话）。不收旧密码 —— App 先调 {@code /biz/auth/verify-password}。吊销本人其他会话 */
    @PostMapping("/biz/staff/me/password")
    public void changeOwnPassword(@RequestBody @jakarta.validation.Valid OwnPasswordReq req) {
        var user = staffSelf();
        staffService.changeOwnPassword(user.userNo(), req.password(),
                ai.neargo.shop.auth.SecurityUtils.currentToken().orElse(null));
    }

    public record OwnPasswordReq(@jakarta.validation.constraints.NotBlank
                                 @jakarta.validation.constraints.Size(min = 6, max = 32) String password) {
        @Override public String toString() { return "OwnPasswordReq[***]"; }
    }

    /**
     * A5 员工本人改手机或 Email（两步）：不带 {@code otp} 先挡冲突再发码到<b>新</b>号码，回 {@code sent=true}；
     * 带 {@code otp} 核对后写入（已验证）、吊销本人其他会话，回员工资料。手机号或 Email 恰好一个。
     */
    @PostMapping("/biz/staff/me/contact")
    public ContactResp changeOwnContact(@RequestBody @jakarta.validation.Valid OwnContactReq req, java.util.Locale locale) {
        var user = staffSelf();
        if (storeOnly == null) throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        String phone = phoneOf(req.loginPhone());
        String email = req.loginEmail() == null ? null : emailOf(req.loginEmail());
        if (req.otp() == null) {
            storeOnly.startOwnContact(user.userNo(), phone, email, locale == null ? null : locale.toLanguageTag());
            return new ContactResp(true, null);
        }
        return new ContactResp(false, storeOnly.confirmOwnContact(user.userNo(), phone, email, req.otp(),
                ai.neargo.shop.auth.SecurityUtils.currentToken().orElse(null)));
    }

    public record OwnContactReq(@jakarta.validation.constraints.Size(max = 32) String loginPhone,
                                @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(min = 1, max = 191)
                                String loginEmail,
                                @jakarta.validation.constraints.Pattern(regexp = "[0-9]{4,8}") String otp) {}

    /** 只给员工会话（MCH）；老板改自己的帐号走 {@code /biz/auth/*} */
    private static ai.neargo.shop.auth.LoginUser staffSelf() {
        var user = ai.neargo.shop.auth.SecurityUtils.requireUser();
        if (user.subjectKind() != ai.neargo.auth.store.SubjectKind.MCH) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.FORBIDDEN);
        }
        return user;
    }

    /**
     * 重发临时密码（19 号方案 §15.5 A12）：老板，或带 {@code biz:staff:pwd-reset} 的店长（老板的预置权限是 *，同一个注解）。
     * 店长只能给本店、角色都不是店长的门店型员工；只能给门店型员工。同键 10 分钟内重放返回同一个临时密码。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/temp-password")
    public ai.neargo.shop.merchantbridge.impl.StoreOnlyStaffService.TempPassword reissueTempPassword(
            @RequestHeader("Idempotency-Key")
            @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String key,
            @RequestBody @jakarta.validation.Valid StaffRefReq req) {
        if (storeOnly == null) throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        BizContext ctx = BizContext.current();
        String merchantNo = BizContext.requireMerchantNo();
        return storeOnly.reissue(merchantNo, key, req.mchAccountNo(), ctx.owner(), ctx.currentStoreNo(),
                actorAccountNo(merchantNo));
    }

    public record PasswordTargetReq(
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Pattern(regexp = "[0-9]{4,8}") String employeeCode) {}

    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/password-target")
    public MerchantStaffService.PasswordTarget passwordTarget(
            @RequestBody @jakarta.validation.Valid PasswordTargetReq req) {
        String entity = BizContext.requireMerchantNo();
        return staffService.passwordTarget(entity, BizContext.current().currentStoreNo(),
                actorAccountNo(entity), req.employeeCode());
    }

    public record StaffRefReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64)
                              String mchAccountNo) {}

    /**
     * 门店型补手机号或 Email、转联络型（19 号方案 §15.5 A13）。不带 {@code otp}：先挡冲突再发验证码，返回 {@code sent=true}；
     * 带 {@code otp}：核对后转为联络型，返回员工资料。手机号或 Email 恰好一个；已被别的帐号占用 70105。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/contact")
    public ContactResp addContact(@RequestBody @jakarta.validation.Valid ContactReq req, java.util.Locale locale) {
        if (storeOnly == null) throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
        String merchantNo = BizContext.requireMerchantNo();
        String phone = phoneOf(req.loginPhone());
        String email = req.loginEmail() == null ? null : emailOf(req.loginEmail());
        if (req.otp() == null) {
            storeOnly.startContact(merchantNo, req.mchAccountNo(), phone, email, actorAccountNo(merchantNo),
                    locale == null ? null : locale.toLanguageTag());
            return new ContactResp(true, null);
        }
        return new ContactResp(false, storeOnly.confirmContact(merchantNo, req.mchAccountNo(), phone, email, req.otp()));
    }

    public record ContactReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64)
                             String mchAccountNo,
                             @jakarta.validation.constraints.Size(max = 32) String loginPhone,
                             @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(min = 1, max = 191)
                             String loginEmail,
                             @jakarta.validation.constraints.Pattern(regexp = "[0-9]{4,8}") String otp) {}

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record ContactResp(boolean sent, StaffVO staff) {}

    /** 当前操作人在本主体的 mch_account_no（临时密码发放人）；找不到时退回会话主体号 */
    private String actorAccountNo(String merchantNo) {
        var user = ai.neargo.shop.auth.SecurityUtils.requireUser();
        var op = staffService.operatorOf(merchantNo, user);
        String no = op == null || op.staffNo() == null ? user.userNo() : op.staffNo();
        return no != null && no.length() > 32 ? no.substring(0, 32) : no;
    }

    /** 加员工页的默认员工编号（19 号方案 A9）：只是建议、不占号，真正分配在加员工时完成。新接口按 22 号 D4 一律 POST，无请求体。 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/next-employee-code")
    public NextEmployeeCode nextEmployeeCode() {
        return new NextEmployeeCode(staffService.suggestEmployeeCode(BizContext.requireMerchantNo()));
    }

    public record NextEmployeeCode(String employeeCode) {}

    /** 停用 / 启用。**老板不能被停用** —— 那是个能把自己锁在门外的按钮。 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/status")
    public StaffVO setStaffStatus(@RequestBody @jakarta.validation.Valid StaffStatusReq req) {
        return staffService.setStatus(BizContext.requireMerchantNo(), req.mchAccountNo(),
                Boolean.TRUE.equals(req.active()));
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code POST /biz/staff/status}
     */
    @Deprecated
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/{mchAccountNo}/status")
    public StaffVO legacySetStaffStatus(@PathVariable String mchAccountNo,
                                  @RequestBody @jakarta.validation.Valid StatusReq req) {
        return staffService.setStatus(BizContext.requireMerchantNo(), mchAccountNo, req.active());
    }

    /**
     * 改员工的登录方式（09 §6）：手机号、邮箱、员工编号，传哪项改哪项。
     * 路径里不放编号（09 §0.6），员工号在请求体 {@code mchAccountNo}。
     *
     * <p>{@code Idempotency-Key} 必带（员工模块按头幂等，09 §0.3）；改的是绝对值，同键重放得到同一结果。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/login")
    public StaffLoginVO updateStaffLogin(@RequestHeader("Idempotency-Key")
                                    @jakarta.validation.constraints.Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String key,
                                    @RequestBody @jakarta.validation.Valid LoginReq req) {
        // A3：登录身份仅主体属主可改
        BizContext ctx = BizContext.current();
        if (!ctx.owner()) throw BizException.of(ErrorCode.FORBIDDEN);
        // 空字符串与不传同义：不改这一项
        String code = blankToNull(req.employeeCode());
        StaffVO staff = staffService.updateLogin(BizContext.requireMerchantNo(), req.mchAccountNo(),
                phoneOf(blankToNull(req.loginPhone())), emailOf(blankToNull(req.loginEmail())), code,
                ctx.owner(), ctx.currentStoreNo());
        // 改了员工编号：门店代码登录要用新编号（19 号方案 A8）
        return new StaffLoginVO(staff, code == null ? null : EMPLOYEE_CODE_CHANGED);
    }

    static final String EMPLOYEE_CODE_CHANGED = "員工需改用新編號登入";

    /** 员工资料原样平铺，再加一句提示；没改编号时 {@code notice} 为空 */
    public record StaffLoginVO(@com.fasterxml.jackson.annotation.JsonUnwrapped StaffVO staff, String notice) {}

    /** 中国大陆号带 +86 时去掉区号，与加员工同一口径 */
    private static String phoneOf(String phone) {
        return phone != null && phone.matches("[+]86" + ai.neargo.shop.common.Phones.CN_MOBILE.substring(1))
                ? phone.substring(3) : phone;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v;
    }

    private static String emailOf(String email) {
        return email == null ? null : ai.neargo.shop.user.service.EmailOtpService.normalize(email);
    }

    public record LoginReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64)
                           String mchAccountNo,
                           @jakarta.validation.constraints.Size(max = 32) String loginPhone,
                           @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(min = 1, max = 191)
                           String loginEmail,
                           @jakarta.validation.constraints.Pattern(regexp = "[0-9]{4,8}") String employeeCode) {
    }

    /**
     * 授予或撤销这个员工在某家门店的**一个**角色。
     *
     * <p><b>逐店授权</b> —— A 店店长可以同时是 B 店店员，这是小连锁的常态。
     * <b>一人一店还可以有多个角色</b>（V18）：站收银台的顺手把货送了，
     * 就是「店员 + 配送员」。
     *
     * <p>{@code granted=false} 撤销这一个角色；撤到一个不剩 = 从这家店移除他。
     * 不传 granted 视为授予 —— 老接口只有「给」这一个语义，保持兼容。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/store")
    public StaffVO grantStore(@RequestBody @jakarta.validation.Valid StaffGrantReq req) {
        return staffService.grantStore(BizContext.requireMerchantNo(), req.mchAccountNo(),
                req.storeNo(), req.role(), req.granted() == null || req.granted());
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code POST /biz/staff/store}
     */
    @Deprecated
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/staff/{mchAccountNo}/store")
    public StaffVO legacyGrantStore(@PathVariable String mchAccountNo,
                             @RequestBody @jakarta.validation.Valid GrantReq req) {
        return staffService.grantStore(BizContext.requireMerchantNo(), mchAccountNo,
                req.storeNo(), req.role(), req.granted() == null || req.granted());
    }

    /**
     * 员工与授权的变更记录（B-11.10.3）。
     *
     * <p>与员工管理三个端点<b>同一档权限</b>（`biz:store:admin`，只有老板）——
     * 「谁给谁加了什么权限」本身就是权限信息，能看它的人不该比能改它的人多。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/staff/logs")
    public List<StaffLogVO> staffLogs(
            @RequestParam(required = false) String mchAccountNo) {
        return staffService.logs(BizContext.requireMerchantNo(), mchAccountNo);
    }

    // ---------------------------------------------------------------- 角色（V71 自定义角色）

    /**
     * 本主体可用的角色：6 个平台预置（只读）+ 自定义，各带权限码、中文说明与「几个人在用」。
     *
     * <p>与员工管理同一档权限 —— 能改角色 = 能改所有持有者的能力。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/roles")
    public List<RoleVO> roles() {
        String entity = BizContext.requireMerchantNo();
        var roles = roleService.list(entity);
        if (roles.stream().noneMatch(r -> r.builtin() && r.roleCode().startsWith("SYS_"))) return roles;
        var open = catalog.assignableRoles(templatePolicy.current(), entity);
        return roles.stream().map(r -> r.builtin() && r.roleCode().startsWith("SYS_")
                        && !open.contains(r.roleCode()) ? r.retained() : r)
                .filter(r -> r.assignable() || r.usedBy() > 0).toList();
    }

    /**
     * 自定义角色<b>可以勾的权限点</b>，带中文说明。
     *
     * <p>来源是功能点目录：{@code sys_function_point} 里 B 端（{@code sys_function.end_code='BIZ'}）、
     * 后端已实现的点（09 §6、TDD-B端角色授权单一真源）。目录里没登记、或标了未实现的码不给勾 ——
     * 勾了也没有入口可用。再与可授出的码取交集：{@code biz:store:admin} 等管人的码目录里登记了也不出现
     * （与 {@link #createRole} 的拒绝是同一份定义，不是两处各写一遍）。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @GetMapping("/biz/role-perms")
    public List<PermOption> rolePerms() {
        // 模块没装的权限码不给勾：勾了也没有入口可用（TDD-网关层与统一权限 §2.6）
        FunctionRegistry functions = registry.getIfAvailable();
        // App 里还没有入口的码也不给勾（TDD-B端角色页收起未接入App的权限码）；建、改角色的校验仍按 assignableCodes
        java.util.Set<String> selectable = BizPerms.selectableCodes();
        java.util.Map<String, PermOption> options = new java.util.TreeMap<>();
        permConfig.functions(BIZ_END).stream()
                .flatMap(f -> f.points().stream())
                .filter(p -> DONE.contains(p.backendStatus()) && p.permCode() != null)
                .filter(p -> selectable.contains(p.permCode()))
                .filter(p -> functions == null || functions.registered(Realm.MERCHANT, p.permCode()))
                .forEach(p -> options.putIfAbsent(p.permCode(), new PermOption(p.permCode(), p.name())));
        return List.copyOf(options.values());
    }

    private static final String BIZ_END = "BIZ";
    /** 后端已实现：现网取值是 IMPLEMENTED，目标设计注释写 DONE（缺口 G37 待统一取值），两者都认 */
    private static final java.util.Set<String> DONE = java.util.Set.of("DONE", "IMPLEMENTED");

    /** @param label 中文短说明。端上有自己的中/英/阿三份文案，这份是兜底 */
    public record PermOption(String code, String label) {
    }

    /**
     * 建自定义角色。
     *
     * <p><b>{@code biz:store:admin} 会被拒</b>（{@code MerchantRoleServiceImpl.requirePerms}）——
     * 界面上它根本不出现，这里再挡一次：端点是公开的，绕过界面直接发一个带它的请求
     * 是最容易想到的事。
     */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/roles")
    public RoleVO createRole(@RequestBody @jakarta.validation.Valid RoleReq req) {
        return roleService.create(BizContext.requireMerchantNo(), req.name(), req.perms());
    }

    /** 改名 / 改权限码。**预置角色拒** —— 要改先「复制为自定义角色」 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/role")
    public RoleVO updateRole(@RequestBody @jakarta.validation.Valid RoleUpdateReq req) {
        return roleService.update(BizContext.requireMerchantNo(), req.roleCode(),
                req.name(), req.perms());
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code POST /biz/role}
     */
    @Deprecated
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/role/{roleCode}")
    public RoleVO legacyUpdateRole(@PathVariable String roleCode,
                             @RequestBody @jakarta.validation.Valid RoleReq req) {
        return roleService.update(BizContext.requireMerchantNo(), roleCode,
                req.name(), req.perms());
    }

    /** 删除。**还有人持有时拒** —— 删掉等于那些人的权限凭空消失，而他们看不到任何解释 */
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/role/delete")
    public void deleteRole(@RequestBody @jakarta.validation.Valid RoleRefReq req) {
        roleService.delete(BizContext.requireMerchantNo(), req.roleCode());
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code POST /biz/role/delete}
     */
    @Deprecated
    @PreAuthorize("@apiActionGuard.check()")
    @PostMapping("/biz/role/{roleCode}/delete")
    public void legacyDeleteRole(@PathVariable String roleCode) {
        roleService.delete(BizContext.requireMerchantNo(), roleCode);
    }

    /** @param perms 权限码。不含 {@code biz:store:admin} —— 见 {@link #createRole} */
    public record RoleReq(@jakarta.validation.constraints.NotBlank String name, List<String> perms) {
    }

    /** 改角色：角色码在请求体里（09-API设计 §0.6） */
    public record RoleUpdateReq(@jakarta.validation.constraints.NotBlank String roleCode, @jakarta.validation.constraints.NotBlank String name, List<String> perms) {
    }

    /** 删角色：只带角色码 */
    public record RoleRefReq(@jakarta.validation.constraints.NotBlank String roleCode) {
    }

    /** @param displayName 备注名。为空时端上回落脱敏号 —— 不强制，但强烈建议填 */
    public record StaffReq(@jakarta.validation.constraints.Size(max = 32) String loginPhone, String displayName,
                           @jakarta.validation.constraints.Email @jakarta.validation.constraints.Size(min = 1, max = 191)
                           String loginEmail,
                           @jakarta.validation.constraints.Pattern(regexp = "[0-9]{4,8}") String employeeCode,
                           @jakarta.validation.constraints.Size(max = 64) String storeNo,
                           @jakarta.validation.constraints.Size(max = 32) String role,
                           @jakarta.validation.constraints.Pattern(regexp = "CONTACT|STORE_ONLY") String accountKind,
                           @jakarta.validation.constraints.Size(min = 6, max = 32) String password,
                           @jakarta.validation.Valid BizRoleTemplateController.Adoption adoption) {
        public StaffReq(String phone, String name, String email, String employee,
                        String store, String role, String kind, String password) {
            this(phone, name, email, employee, store, role, kind, password, null);
        }

        /** 密码框留空等同不传：用预设密码 */
        public StaffReq {
            if (password != null && password.isBlank()) password = null;
        }

        public StaffReq(String loginPhone, String displayName) {
            this(loginPhone, displayName, null, null, null, null, null, null);
        }

        public StaffReq(String loginPhone, String displayName, String loginEmail, String employeeCode,
                        String storeNo, String role, String accountKind) {
            this(loginPhone, displayName, loginEmail, employeeCode, storeNo, role, accountKind, null);
        }

        @Override public String toString() { return "StaffReq[" + displayName + "]"; }

        public StaffReq(String loginPhone, String displayName, String loginEmail, String employeeCode,
                        String storeNo, String role) {
            this(loginPhone, displayName, loginEmail, employeeCode, storeNo, role, null, null);
        }
    }

    public record GrantReq(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64) String storeNo,
                           @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 32) String role,
                           Boolean granted) {
    }

    /** 逐店授权：员工号在请求体里（09-API设计 §0.6） */
    public record StaffGrantReq(@jakarta.validation.constraints.NotBlank String mchAccountNo,
                                @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 64) String storeNo,
                                @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 32) String role, Boolean granted) {
    }
}
