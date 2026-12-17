package ai.neargo.shop.portal.biz;

import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.ClientMeta;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import ai.neargo.shop.common.otp.service.OtpSendService.OtpContext;
import ai.neargo.shop.common.otp.service.OtpSendService.SendCommand;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.LoginAuditor;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.community.dto.CommunityVO;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.merchantbridge.impl.MerchantCredentialVerifier;
import ai.neargo.shop.user.service.EmailOtpService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.community.service.CommunityService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** B 端登录即注册：登录人只在商家登录表（不建、不读会员帐号）。返回的商家会话记录主体种类，当前门店由每次请求选择。 */
@Profile("api")
@RestController
public class BizAuthController {

    /** 注册地区清单（setter 注入：手工装配的测试不必传，按缺省配置算） */
    private ai.neargo.shop.merchantbridge.MerchantSignupMarkets signupMarkets;

    @Autowired(required = false)
    public void setSignupMarkets(ai.neargo.shop.merchantbridge.MerchantSignupMarkets signupMarkets) {
        this.signupMarkets = signupMarkets;
    }

    private final MerchantCredentialVerifier verifier;
    private final MerchantLoginService logins;
    private final OtpSendService otp;

    private final LoginAuditor auditor;
    private final CommunityService communityService;
    private final BizMerchantController merchantController;
    private final MerchantStaffService merchantStaffService;
    private final TokenStore tokenStore;

    public BizAuthController(MerchantCredentialVerifier verifier, MerchantLoginService logins,
                             LoginAuditor auditor, CommunityService communityService,
                             BizMerchantController merchantController,
                             MerchantStaffService merchantStaffService,
                             TokenStore tokenStore, OtpSendService otp) {
        this.otp = otp;
        this.merchantStaffService = merchantStaffService;
        this.tokenStore = tokenStore;
        this.verifier = verifier;
        this.logins = logins;
        this.auditor = auditor;
        this.communityService = communityService;
        this.merchantController = merchantController;
    }

    /**
     * 商家登录。游客端点。
     *
     * <p>返回体里带 {@code merchant} 而不是让前端登录后再取一次：B 端在拿到 profile
     * 之前<b>没法决定进哪一屏</b>（经营台 / 入驻流程 / 驳回补料），
     * 分两次请求就会先闪一下错误的那一屏。
     */
    @PostMapping("/biz/auth/login")
    public MerchantLoginResp login(@RequestBody @Valid LoginReq req, HttpServletRequest http) {
        // Password login never shows the slider: brute force is held by the per-account try limit
        // (10 failures / 15 min in MerchantCredentialVerifier). The slider guards code sends only.
        LoginUser personal;
        try {
            var verified = verifier.verify(req.grantType(), req.principal(), req.credential());
            if (verified.loginNo() == null && MerchantCredentialVerifier.GRANT_PHONE_OTP.equals(req.grantType())) {
                // 这个号码不是老板、但是某家店的员工：进员工身份，不替他开一个老板帐号
                var staffToken = merchantStaffService.issueStaffSession(req.principal());
                if (staffToken.isPresent()) return staffResponse(staffToken.get());
            }
            personal = DataScopeContext.executeWithoutScope(() -> owner(verified, req));
        } catch (BizException e) {
            /*
             * **记进 MERCHANT 池。** 审计问的是「哪个端在被刷」；A7 之后成功与失败都落在 mch_login_log。
             * 只包住核对与建登录人这一步：后面查商家档案失败不是登录失败。
             */
            auditor.failed(Realm.MERCHANT,
                    LoginAuditor.maskPrincipal(req.principal()),
                    e.errorCode() == null ? "UNKNOWN" : e.errorCode().name());
            throw e;
        }
        var profile = merchantController.profileOf(personal, null, null);
        if (profile.merchantNo().isBlank() && MerchantCredentialVerifier.GRANT_PHONE_OTP.equals(req.grantType())) {
            // 老板帐号还没有店、同号又是别家员工：与改动前一样先进员工身份
            var staffToken = merchantStaffService.issueStaffSession(req.principal());
            if (staffToken.isPresent()) return staffResponse(staffToken.get());
        }
        auditor.succeeded(Realm.MERCHANT, personal.userNo());
        return new MerchantLoginResp(tokenStore.issue(TokenStore.SessionData.of(personal)), profile);
    }

    /** 核对过的号码对应的全局登录人；验证码登录且还没有时按「登录即注册」新建（要同意条款） */
    private LoginUser owner(MerchantCredentialVerifier.Verified verified, LoginReq req) {
        MchLogin login;
        if (verified.loginNo() != null) {
            login = logins.byNo(verified.loginNo()).orElseThrow(() -> BizException.of(ErrorCode.PASSWORD_INVALID));
            if (!MerchantCredentialVerifier.GRANT_PASSWORD.equals(req.grantType())) {
                logins.setContact(login.getLoginNo(), verified.type(), verified.value(), true);
            }
        } else {
            if (!Boolean.TRUE.equals(req.agreed())) throw BizException.of(ErrorCode.BAD_REQUEST);
            login = logins.createGlobal(null, verified.type(), verified.value(), MchLogin.ORIGIN_SIGNUP,
                    ai.neargo.shop.merchantbridge.MerchantSignupMarkets.resolve(signupMarkets, req.marketCode()));
        }
        logins.touchLogin(login.getLoginNo());
        return LoginUser.merchantByUser(login.getLoginNo(), login.getDisplayName() == null ? "" : login.getDisplayName());
    }

    @PostMapping("/biz/auth/logout")
    public void logout() {
        var token = SecurityUtils.currentToken().filter(t -> t.startsWith(Realm.MERCHANT.tokenPrefix()))
                .orElseThrow(() -> BizException.of(ErrorCode.TOKEN_EXPIRED));
        tokenStore.revoke(token);
    }

    static LoginUser personalUser() {
        var user = SecurityUtils.requireUser();
        if (user.realm() != Realm.MERCHANT || user.subjectKind() != SubjectKind.USR)
            throw BizException.of(ErrorCode.FORBIDDEN);
        return user;
    }

    /**
     * 发验证码（B 端入口）。
     *
     * <p><b>它和 C 端的 {@code /mp/user/otp/send} 是同一个实现</b> ——
     * 短信通道只有一条，限流与计费口径也只有一份。开这条只是因为
     * <b>B 端不该去打 C 端的路径</b>：前缀纪律（ADR-007）之外，
     * 更实际的原因是这两个端的鉴权链、限流策略将来会分开。
     *
     * <p>此前 B 端根本没有这条链：登录页的「发送验证码」只是把 1234 填进输入框，
     * mock 下看不出问题，而真实环境里没有人收得到验证码。
     */
    @PostMapping("/biz/auth/otp/send")
    public void sendOtp(@RequestBody @Valid OtpReq req, HttpServletRequest http) {
        otp.send(new SendCommand(OtpScenes.LOGIN, Channel.SMS, req.phone(), null, null, Map.of(), http.getHeader("X-Captcha-Token")),
                new OtpContext(OtpEntries.BIZ_LOGIN, ClientMeta.clientIp(http), null));
    }

    /** @param phone 收码手机号 */
    public record OtpReq(@NotBlank @Size(max = 32) String phone) {
    }

    /**
     * 发邮箱验证码（TDD-B端邮箱验证码注册登录）。台湾一期没有国际短信，这是商户真实可用的注册入口。
     *
     * <p>与手机号发码共用限流（{@code OtpSendGuard}）与验证码存储，键按邮箱哈希隔离。
     * 没有可用邮件通道时回 10505，<b>不回成功</b> —— 「说发了、没人收到」比报错更难查。
     */
    @PostMapping("/biz/auth/email-otp/send")
    public EmailOtpService.Delivery sendEmailOtp(@RequestBody @Valid EmailOtpReq req, HttpServletRequest http) {
        var result = otp.send(new SendCommand(OtpScenes.LOGIN, Channel.EMAIL, req.email(), null, req.locale(), Map.of(), http.getHeader("X-Captcha-Token")),
                new OtpContext(OtpEntries.BIZ_LOGIN, ClientMeta.clientIp(http), null));
        return new EmailOtpService.Delivery(result.expiresInSeconds(), result.resendAfterSeconds());
    }

    /**
     * @param email  收码邮箱，≤191（{@code usr_identity.identity_value} 列宽）
     * @param locale App 当前界面语言 {@code zh-Hant} / {@code zh-Hans}，决定正文字形；可空
     */
    public record EmailOtpReq(@NotBlank @Email @Size(max = 191) String email,
                              @Size(max = 16) String locale) {
    }

    /**
     * 设置 / 修改登录密码。**要求已登录** —— 当前会话即授权，不收旧密码
     * （要旧密码会把「忘了密码」变成死路）。
     *
     * <p>为什么 B 端要有密码：商家每天开好几次 App，每次都等一条短信是实打实的摩擦；
     * 而店里那台共用手机换人时，验证码还得找到号主本人。
     */
    @PostMapping("/biz/auth/password")
    public void setPassword(@RequestBody @jakarta.validation.Valid PasswordReq req) {
        String loginNo = personalUser().userNo();
        DataScopeContext.executeWithoutScope(() -> {
            logins.setPassword(loginNo, req.password(), loginNo, false, null);
            return null;
        });
    }

    /** 我设过密码没有 —— 端上据此决定「我的」页里显示「设置密码」还是「修改密码」 */
    @GetMapping("/biz/auth/password")
    public HasPasswordResp hasPassword() {
        String loginNo = personalUser().userNo();
        return new HasPasswordResp(DataScopeContext.executeWithoutScope(() ->
                logins.credentialOf(loginNo, MchLoginCredential.PASSWORD).isPresent()));
    }

    /** @param password 新密码明文，6–32 位（2026-12-15 用户定商户端口径；HTTPS 传输，服务端 bcrypt 存储，**不回显、不入日志**） */
    public record PasswordReq(
            @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.Size(min = 6, max = 32) String password) {
    }

    /** @param hasPassword 是否已设过密码 */
    public record HasPasswordResp(boolean hasPassword) {
    }

    /**
     * 员工登录（**兼容端点**）。手机号 + 验证码，不需要 C 端账号。
     *
     * <p>登录页已经不再分「老板 / 店员」——{@code /biz/auth/login} 一条就够，
     * 身份由后端按手机号判（见那里的注释）。这条留着只为两件事：
     * 已发出去的旧版本 App，以及 `MerchantStaffService.loginByPhone` 的
     * 「不是员工就 403」这条语义在测试里还有人依赖。
     *
     * <p><b>新代码不要调它。</b>它与统一登录的差别是：这条**只认员工**，
     * 老板拿自己的手机号打它会得到 403，而那不是任何用户能理解的答复。
     */
    @Deprecated
    @PostMapping("/biz/auth/staff-login")
    public MerchantLoginResp staffLogin(@RequestBody StaffLoginReq req) {
        String token;
        try {
            token = merchantStaffService.loginByPhone(req.phone(), req.code());
        } catch (BizException e) {
            auditor.failed(Realm.MERCHANT,
                    LoginAuditor.maskPrincipal(req.phone()),
                    e.errorCode() == null ? "UNKNOWN" : e.errorCode().name());
            throw e;
        }
        return staffResponse(token);
    }

    private MerchantLoginResp staffResponse(String token) {
        try {
            var user = tokenStore.get(token).map(TokenStore.SessionData::user)
                    .filter(u -> u.realm() == Realm.MERCHANT && u.subjectKind() == SubjectKind.MCH)
                    .orElseThrow(() -> BizException.of(ErrorCode.TOKEN_EXPIRED));
            var profile = merchantController.profileOf(user, null, null);
            auditor.succeeded(Realm.MERCHANT, user.userNo());
            return new MerchantLoginResp(token, profile);
        } catch (RuntimeException failure) {
            tokenStore.revoke(token);
            throw failure;
        }
    }

    public record StaffLoginReq(String phone, String code) {
    }

    /**
     * 社区列表。入驻选覆盖范围、店铺配经营范围都要用它（ADR-009）。
     *
     * <p>不带定位参数：商家选的是「我送得到哪些小区」，那是他自己知道的经营半径，
     * 与他此刻站在哪儿无关。C 端的 {@code nearby} 才需要定位。
     */
    @GetMapping("/biz/communities")
    public List<CommunityVO> communities() {
        return communityService.all();
    }

    /**
     * @param marketCode 注册地区（可选，TDD-注册地区与三步建店）。只在这次登录<b>新建账号</b>时生效，
     *                   已有账号忽略；不在可注册地区内落部署默认
     */
    public record LoginReq(@NotBlank String grantType, @NotBlank @Size(max = 191) String principal, String credential, Boolean agreed,
                           String marketCode) {
    }

    /** 对齐 shared {@code MerchantLoginResp}。 */
    public record MerchantLoginResp(String token,
                                    BizMerchantController.MerchantProfileVO merchant) {
    }
}
