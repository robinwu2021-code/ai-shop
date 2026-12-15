package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpKeys;
import ai.neargo.shop.common.ratelimit.OtpSendGuard;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import ai.neargo.shop.common.otp.service.OtpSendService.OtpContext;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.merchant.service.PasswordResetService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link PasswordResetService} 的实现。码用 {@code PASSWORD_RESET} 场景，与登录码分开存：登录页的码设不了密码，反之亦然。
 *
 * <p>TDD-商家端独立登录与员工帐号 W3：找人只看商家登录表 —— 这个号码的全局登录人（老板）与各主体的员工登录人
 * （含老板代填、尚未验证的号码；收到码即证明持有，顺带记为已验证）。员工按主体独立（F2），各自设成同一个新密码。
 */
@Service
public class PasswordResetServiceImpl implements PasswordResetService {

    private final OtpSendService otp;
    private final MerchantLoginService logins;
    private final MchAccountMapper accounts;
    private final TokenStores tokenStores;
    private final OtpSendGuard guard;

    public PasswordResetServiceImpl(OtpSendService otp, MerchantLoginService logins, MchAccountMapper accounts,
                                    TokenStores tokenStores, OtpSendGuard guard) {
        this.guard = guard;
        this.otp = otp;
        this.logins = logins;
        this.accounts = accounts;
        this.tokenStores = tokenStores;
    }

    @Override
    public Delivery sendCode(String principal, String channel, String clientIp, String captchaToken) {
        var p = Principal.of(principal);
        if (!p.channel().name().equals(channel)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);       // 邮箱要走 EMAIL、手机号要走 SMS
        }
        if (DataScopeContext.executeWithoutScope(() -> targets(p)).isEmpty()) {
            // 不让人借这条探测号码有没有帐号：照常计限流、照常回成功，只是不发码
            guard.check(OtpKeys.recipientKey(p.channel(), p.value()), null, clientIp);
            return new Delivery(ttlSeconds(p.channel()), guard.resendAfterSeconds());
        }
        var sent = otp.send(new OtpSendService.SendCommand(OtpScenes.PASSWORD_RESET, p.channel(), p.value(), null, null,
                Map.of(), captchaToken), new OtpContext(OtpEntries.BIZ_PASSWORD_RESET, clientIp, null));
        return new Delivery(sent.expiresInSeconds(), sent.resendAfterSeconds());
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void reset(String principal, String code, String newPassword, Boolean agreed, String clientIp) {
        var p = Principal.of(principal);
        if (!otp.verifyAndConsume(new OtpSendService.VerifyCommand(OtpScenes.PASSWORD_RESET, p.channel(), p.value(), null, code),
                new OtpContext(OtpEntries.BIZ_PASSWORD_RESET, clientIp, null))) {
            throw BizException.of(ErrorCode.OTP_INVALID);
        }
        DataScopeContext.executeWithoutScope(() -> {
            List<MchLogin> targets = targets(p);
            if (targets.isEmpty()) throw BizException.of(ErrorCode.OTP_INVALID);   // 与码错同一个回答，不泄露帐号是否存在
            // 第一次设密码（被邀请、还没有自己设过密码的员工 —— 没有密码，或只有老板给的预设 / 临时密码）要同意条款；
            // 老板注册时已同意过。码已核过才说：放在核码前等于告诉没码的人「这是个被邀请的帐号」。代价是这张码已用掉，要重发
            boolean first = targets.stream().noneMatch(l -> l.global()
                    || !l.mustChangePassword()
                    && logins.credentialOf(l.getLoginNo(), MchLoginCredential.PASSWORD).isPresent());
            if (first && !Boolean.TRUE.equals(agreed)) {
                throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.BAD_REQUEST,
                        java.util.Map.of("reason", "TERMS_REQUIRED"));
            }
            for (MchLogin login : targets) {
                logins.setPassword(login.getLoginNo(), newPassword, login.getLoginNo(), false, null);
                logins.setContact(login.getLoginNo(), p.type(), p.value(), true);
                revokeSessions(login);
            }
            return null;
        });
    }

    /** 这个号码的商家登录人：全局的，以及仍有在职成员行的员工登录人 */
    private List<MchLogin> targets(Principal p) {
        String value;
        try {
            value = MerchantLoginService.normalize(p.type(), p.value());
        } catch (BizException unknownFormat) {
            return List.of();
        }
        return logins.findInAnyScope(p.type(), value).stream()
                .filter(l -> l.global() || !members(l).isEmpty()).toList();
    }

    private List<MchAccount> members(MchLogin login) {
        return accounts.selectList(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getLoginNo, login.getLoginNo())
                .eq(MchAccount::getStatus, MchAccount.ACTIVE));
    }

    /** 与给真实帐号发码时回的有效期一致：PASSWORD_RESET 场景短信、邮件默认都是 5 分钟（OtpScenePolicies） */
    private static long ttlSeconds(Channel channel) {
        return 300;
    }

    /** 旧会话一律失效：老板会话以登录人号为主体，员工会话以成员号为主体 */
    private void revokeSessions(MchLogin login) {
        var merchant = tokenStores.of(Realm.MERCHANT);
        if (login.global()) merchant.revokeUser(login.getLoginNo());
        Set<String> staff = new LinkedHashSet<>();
        members(login).forEach(row -> staff.add(row.getMchAccountNo()));
        staff.forEach(merchant::revokeUser);
    }

    private record Principal(String type, String value, Channel channel) {
        static Principal of(String raw) {
            if (raw == null || raw.isBlank()) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            return raw.contains("@")
                    ? new Principal(MchLoginCredential.EMAIL, raw.trim().toLowerCase(java.util.Locale.ROOT), Channel.EMAIL)
                    : new Principal(MchLoginCredential.PHONE, raw.trim(), Channel.SMS);
        }
    }
}
