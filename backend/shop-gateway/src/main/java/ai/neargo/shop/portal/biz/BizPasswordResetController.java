package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.ClientMeta;
import ai.neargo.shop.merchant.service.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 首次登录与忘记密码（06 号契约 §6.1，TDD-POS统一登录与角色权限 S-2）：手机号或邮箱收码 → 设密码 → 回登录页。
 *
 * <p>两条都在登录前调用，放行清单见 {@code BizContextFilter}、{@code BizGatewayEnd}、{@code CommerceRoutePolicy}。
 * 设密码不签发会话：设完走正常的 {@code POST /biz/auth/identities}（grantType=PASSWORD）。
 */
@Profile("api")
@RestController
public class BizPasswordResetController {

    private final PasswordResetService resets;

    public BizPasswordResetController(PasswordResetService resets) {
        this.resets = resets;
    }

    /**
     * @param principal 手机号或邮箱
     * @param channel   {@code SMS}（手机号）或 {@code EMAIL}（邮箱），要与 principal 的形态一致
     */
    public record OtpReq(@NotBlank @Size(max = 191) String principal,
                         @NotBlank @Pattern(regexp = "SMS|EMAIL") String channel) {
    }

    /**
     * @param agreed 第一次登录、还没有用户帐号的员工要同意条款才能建帐号；已有帐号时忽略
     */
    public record ResetReq(@NotBlank @Size(max = 191) String principal,
                           @NotBlank @Size(max = 16) String otp,
                           @NotBlank @Size(min = 6, max = 32) String newPassword,
                           Boolean agreed) {
    }

    /** 发码。每号每分钟 1 次、每天 10 次（发码守卫），超出回 10450 / 10451。号码没有帐号也回成功、只是不发码（防探测）。 */
    @PostMapping("/biz/auth/password/reset/otp")
    public PasswordResetService.Delivery sendCode(@RequestBody @Valid OtpReq req, HttpServletRequest http) {
        return resets.sendCode(req.principal(), req.channel(), ClientMeta.clientIp(http), http.getHeader("X-Captcha-Token"));
    }

    /** 验码设密码，旧会话全部失效。码错、号码没有帐号都回 10455（防探测）。 */
    @PostMapping("/biz/auth/password/reset")
    public void reset(@RequestBody @Valid ResetReq req, HttpServletRequest http) {
        resets.reset(req.principal(), req.otp(), req.newPassword(), req.agreed(), ClientMeta.clientIp(http));
    }
}
