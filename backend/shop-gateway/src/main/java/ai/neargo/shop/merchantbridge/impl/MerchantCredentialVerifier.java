package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.shop.auth.RequestMetaContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.common.ratelimit.RateRule;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.time.Duration;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 商家端的凭证核对（TDD-商家端独立登录与员工帐号 W3）：手机 / Email + 密码只找全局登录人（老板）；验证码只核码、
 * 不找人（找人由调用方按已验证号码列身份）。不读写会员表。
 *
 * <p>限流沿用原来的键与额度：按号码 {@code pwd:login:<号码>}（撞库形状），按人 {@code pwd:login:user:<登录人>}
 * 与门店代码登录共用（19 号方案 §5.1，只计失败、成功清零）。测试身份白名单的统一密码 / 验证码照旧生效。
 */
@Component
public class MerchantCredentialVerifier {
    public static final String GRANT_PASSWORD = "PASSWORD";
    public static final String GRANT_PHONE_OTP = "PHONE_OTP";
    public static final String GRANT_EMAIL_OTP = "EMAIL_OTP";
    /** 按人连错计数（与门店代码登录、店长授权共用） */
    public static final String PERSON_KEY = "pwd:login:user:";
    public static final RateRule PERSON_RULE = new RateRule("pwd-login-user", Duration.ofMinutes(15), 10);
    static final RateRule PRINCIPAL_RULE = new RateRule("pwd-login", Duration.ofMinutes(15), 10);

    /** 核对结果：{@code type} 为 PHONE / EMAIL，{@code value} 已规范化；{@code loginNo} 是该号码的全局登录人，可空 */
    public record Verified(String type, String value, String loginNo) {}

    private final MerchantLoginService logins;
    private final OtpSendService otp;
    private final RateLimiter limiter;
    private ai.neargo.shop.user.service.TestIdentityService testIdentities;

    public MerchantCredentialVerifier(MerchantLoginService logins, OtpSendService otp, RateLimiter limiter) {
        this.logins = logins;
        this.otp = otp;
        this.limiter = limiter;
    }

    @Autowired(required = false)
    void setTestIdentities(ai.neargo.shop.user.service.TestIdentityService testIdentities) {
        this.testIdentities = testIdentities;
    }

    public Verified verify(String grant, String principal, String credential) {
        if (principal == null || principal.isBlank() || credential == null || credential.isBlank())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return switch (grant == null ? "" : grant) {
            case GRANT_PASSWORD -> password(principal.trim(), credential);
            case GRANT_PHONE_OTP -> {
                String raw = principal.trim();
                verifyOtp(Channel.SMS, raw, credential);
                String phone = MerchantLoginService.normalize(MchLoginCredential.PHONE, raw);
                yield new Verified(MchLoginCredential.PHONE, phone, globalLogin(MchLoginCredential.PHONE, phone));
            }
            case GRANT_EMAIL_OTP -> {
                String email = principal.trim().toLowerCase(Locale.ROOT);
                verifyOtp(Channel.EMAIL, email, credential);
                yield new Verified(MchLoginCredential.EMAIL, email, globalLogin(MchLoginCredential.EMAIL, email));
            }
            default -> throw BizException.of(ErrorCode.BAD_REQUEST);
        };
    }

    private String globalLogin(String type, String value) {
        return logins.findByCredential(MchLoginCredential.GLOBAL, type, value).filter(MchLogin::usable)
                .map(MchLogin::getLoginNo).orElse(null);
    }

    private void verifyOtp(Channel channel, String recipient, String code) {
        var meta = RequestMetaContext.current();
        var context = new OtpSendService.OtpContext(OtpEntries.LEGACY_AUTH, meta == null ? null : meta.ip(), null);
        if (!otp.verifyAndConsume(new OtpSendService.VerifyCommand(OtpScenes.LOGIN, channel, recipient, null, code), context))
            throw BizException.of(ErrorCode.OTP_INVALID);
    }

    private Verified password(String principal, String raw) {
        return password(principal, raw, null);
    }

    /**
     * 店长授权用（手机 / Email ＋ 密码）：先在这个主体的员工登录人里找（号码只在本主体唯一），找不到再找全局登录人（老板）。
     * 限流、计数与登录同一套。
     */
    public Verified passwordInEntity(String entityNo, String principal, String raw) {
        if (principal == null || principal.isBlank() || raw == null || raw.isBlank())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        return password(principal.trim(), raw, entityNo);
    }

    private Verified password(String principal, String raw, String entityNo) {
        boolean email = principal.contains("@");
        String type = email ? MchLoginCredential.EMAIL : MchLoginCredential.PHONE;
        String value = email ? principal.toLowerCase(Locale.ROOT) : normalizedPhoneOrNull(principal);
        String rateKey = "pwd:login:" + (email ? "EMAIL:" + value : principal);
        if (!limiter.tryAcquire(rateKey, PRINCIPAL_RULE).allowed()) throw BizException.of(ErrorCode.TOO_MANY_REQUESTS);
        // 查无此人与密码错同一个答复：分开说等于送一个账号探测接口
        MchLogin login = value == null ? null : (entityNo == null ? java.util.Optional.<MchLogin>empty()
                : logins.findByCredential(entityNo, type, value))
                .or(() -> logins.findByCredential(MchLoginCredential.GLOBAL, type, value)).orElse(null);
        if (login == null) throw BizException.of(ErrorCode.PASSWORD_INVALID);
        if (!login.usable()) throw BizException.of(ErrorCode.RISK_BLOCKED);
        boolean unified = testIdentities != null && testIdentities.acceptsPassword(type, principal, raw);
        if (!unified) verifyPasswordOf(login.getLoginNo(), raw);
        limiter.reset(rateKey);
        return new Verified(type, value, login.getLoginNo());
    }

    /**
     * 手机 / Email 密码登录的按人额度：只看不记，错了才记、对了清零（与原会员登录同一规则）。
     * 店长授权按员工编号核对时也用它；门店代码登录由 {@link StoreLoginGuard} 计数，直接调 {@link MerchantLoginService#verifyPassword}。
     */
    public void verifyPasswordOf(String loginNo, String raw) {
        String key = PERSON_KEY + loginNo;
        if (!limiter.peek(key, PERSON_RULE).allowed()) throw BizException.of(ErrorCode.TOO_MANY_REQUESTS);
        try {
            logins.verifyPassword(loginNo, raw);
        } catch (BizException wrong) {
            if (wrong.errorCode() == ErrorCode.PASSWORD_INVALID) limiter.tryAcquire(key, PERSON_RULE);
            throw wrong;
        }
        limiter.reset(key);
    }

    private static String normalizedPhoneOrNull(String phone) {
        try {
            return MerchantLoginService.normalize(MchLoginCredential.PHONE, phone);
        } catch (BizException unknown) {
            return null;
        }
    }
}
