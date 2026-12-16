package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import ai.neargo.shop.common.ApiResult;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.merchant.service.LoginIdentityService;
import ai.neargo.shop.merchant.service.LoginIdentityService.IdentityUnavailable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@Profile("api")
@RestController
public class BizIdentityController {
    private final LoginIdentityService identities;
    private final BizMerchantController merchants;
    public BizIdentityController(LoginIdentityService identities, BizMerchantController merchants) {
        this.identities = identities; this.merchants = merchants;
    }

    public record VerifyReq(@NotBlank @Pattern(regexp="PHONE_OTP|EMAIL_OTP|PASSWORD|EMPLOYEE_PASSWORD|STORE_EMPLOYEE_PASSWORD") String grantType,
                            @NotBlank @Size(max=191) String principal,
                            @NotBlank @Size(max=1024) String credential,
                            Boolean agreed, @Size(max=16) String marketCode,
                            @Pattern(regexp="[A-Za-z0-9_-]{1,64}") String companyCode,
                            @Size(min=6, max=32) String newPassword,
                            /* 门店代码（19 号方案 §4.1），只配 STORE_EMPLOYEE_PASSWORD */
                            @Pattern(regexp="[0-9]{8}") String storeCode) {
        public VerifyReq(String grantType, String principal, String credential, Boolean agreed, String marketCode,
                         String companyCode, String newPassword) {
            this(grantType, principal, credential, agreed, marketCode, companyCode, newPassword, null);
        }
    }
    /** @param newPassword 拿临时密码登录（票据 {@code mustChangePassword}）时必带，6–32 位（19 号方案 §15.4；2026-12-15 用户定商户端密码 6–32 位） */
    public record EnterReq(@NotBlank @Size(max=128) String ticket,
                           @NotBlank @Size(max=80) String identityNo,
                           @Size(min=6, max=32) String newPassword) {
        public EnterReq(String ticket, String identityNo) {
            this(ticket, identityNo, null);
        }
    }

    @PostMapping("/biz/auth/identities")
    public LoginIdentityService.IdentityChoice list(@RequestBody @Valid VerifyReq req, Locale locale, HttpServletRequest http) {
        // No slider for password login (same rule as /biz/auth/login).
        if (req.newPassword() != null) {
            if (!"EMAIL_OTP".equals(req.grantType()) && !"PHONE_OTP".equals(req.grantType()))
                throw ai.neargo.shop.common.BizException.of(ErrorCode.BAD_REQUEST);
            return identities.resetEmployeePassword(req.grantType(), req.principal(), req.credential(),
                    req.newPassword(), req.agreed(), req.marketCode());
        }
        if ("STORE_EMPLOYEE_PASSWORD".equals(req.grantType())) {
            if (req.storeCode() == null || !req.principal().matches("[0-9]{4,8}"))
                throw ai.neargo.shop.common.BizException.of(ErrorCode.BAD_REQUEST);
            return identities.verifyStoreEmployee(req.storeCode(), req.principal(), req.credential(),
                    trimmed(http.getHeader("X-Device-Id"), 64), trimmed(http.getHeader("X-Device-Token"), 128),
                    req.agreed(), req.marketCode(), locale);
        }
        if ("EMPLOYEE_PASSWORD".equals(req.grantType())) {
            if (req.companyCode() == null || !req.principal().matches("[0-9]{4,8}"))
                throw ai.neargo.shop.common.BizException.of(ErrorCode.BAD_REQUEST);
            return identities.verifyEmployeeCode(req.companyCode(), req.principal(), req.credential(),
                    req.agreed(), req.marketCode(), locale);
        }
        return identities.verifyAndList(req.grantType(), req.principal(), req.credential(), req.agreed(), req.marketCode(), locale);
    }

    @GetMapping("/biz/auth/identities/mine")
    public LoginIdentityService.IdentityChoice mine(Locale locale) {
        return identities.mine(SecurityUtils.requireUser(), SecurityUtils.currentToken().orElseThrow(), locale);
    }

    public record VerifyPasswordReq(@NotBlank @Size(max=1024) String credential) {}
    public record VerifyPasswordResp(boolean ok) {}

    /**
     * 锁屏解锁：核对当前会话本人的登录密码（06 号契约）。不收 principal —— 只能验自己；
     * 不签发令牌、不动现有会话、不记登录日志。密码错 10456，连错计数与 10429 与密码登录共用。
     */
    @PostMapping("/biz/auth/verify-password")
    public VerifyPasswordResp verifyPassword(@RequestBody @Valid VerifyPasswordReq req) {
        identities.verifyPassword(SecurityUtils.requireUser(), req.credential());
        return new VerifyPasswordResp(true);
    }

    @PostMapping("/biz/auth/identities/enter")
    public BizAuthController.MerchantLoginResp enter(@RequestBody @Valid EnterReq req, Locale locale) {
        // 门店代码登录的票据带着门店：进入后直接落在那家店（19 号方案 §4.3）
        return identities.enter(req.ticket(), req.identityNo(), locale, req.newPassword(),
                (LoginIdentityService.EnterResponse<BizAuthController.MerchantLoginResp>) (user, token, storeNo) ->
                        new BizAuthController.MerchantLoginResp(token, storeNo == null
                                ? merchants.profileOf(user, null, null) : merchants.profileAt(user, storeNo)));
    }

    private static String trimmed(String header, int max) {
        if (header == null || header.isBlank()) return null;
        String v = header.trim();
        return v.length() > max ? null : v;
    }

    /** Invalid selection keeps its ticket; its persisted allowed identities have already narrowed. */
    @ExceptionHandler(IdentityUnavailable.class)
    public ApiResult<Map<String, Object>> unavailable(IdentityUnavailable error) {
        return new ApiResult<>(ErrorCode.NOT_FOUND.code(), Messages.get(ErrorCode.NOT_FOUND.msgKey()),
                Map.of("identities", error.identities()));
    }
}
