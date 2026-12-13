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
import ai.neargo.shop.merchant.service.PasswordResetService;
import ai.neargo.shop.user.IdentityType;
import ai.neargo.shop.user.entity.UsrIdentity;
import ai.neargo.shop.user.mapper.UserMappers.IdentityMapper;
import ai.neargo.shop.user.service.AuthService;
import ai.neargo.shop.user.service.EmailOtpService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link PasswordResetService} 的实现。码用 {@code PASSWORD_RESET} 场景，与登录码分开存：登录页的码设不了密码，反之亦然。
 */
@Service
public class PasswordResetServiceImpl implements PasswordResetService {

    private final OtpSendService otp;
    private final AuthService auth;
    private final MchAccountMapper accounts;
    private final IdentityMapper credentials;
    private final TokenStores tokenStores;
    private final OtpSendGuard guard;

    public PasswordResetServiceImpl(OtpSendService otp, AuthService auth, MchAccountMapper accounts,
                                    IdentityMapper credentials, TokenStores tokenStores, OtpSendGuard guard) {
        this.guard = guard;
        this.otp = otp;
        this.auth = auth;
        this.accounts = accounts;
        this.credentials = credentials;
        this.tokenStores = tokenStores;
    }

    @Override
    public Delivery sendCode(String principal, String channel, String clientIp, String captchaToken) {
        var p = Principal.of(principal);
        if (!p.channel().name().equals(channel)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);       // 邮箱要走 EMAIL、手机号要走 SMS
        }
        if (!DataScopeContext.executeWithoutScope(() -> identity(p) != null || !invited(p).isEmpty())) {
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
            UsrIdentity identity = identity(p);
            List<MchAccount> invited = invited(p);
            String userNo;
            if (identity != null) {
                userNo = identity.getUserNo();
            } else if (!invited.isEmpty()) {
                // 第一次登录的员工：先建用户帐号（要同意条款），再设密码
                // 码已核过才说「要勾条款」：放在核码前等于告诉没码的人「这是个被邀请的帐号」。代价是这张码已用掉，要重发
                if (!Boolean.TRUE.equals(agreed)) {
                    throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.BAD_REQUEST,
                            java.util.Map.of("reason", "TERMS_REQUIRED"));
                }
                userNo = auth.enterVerified(new AuthService.VerifiedPrincipal(p.type(), p.value(), null), agreed, null)
                        .getUserNo();
            } else {
                throw BizException.of(ErrorCode.OTP_INVALID);   // 与码错同一个回答，不泄露帐号是否存在
            }
            auth.setPassword(userNo, newPassword);
            invited.stream().filter(row -> row.getLoginUserNo() == null).forEach(row -> {
                row.setLoginUserNo(userNo);
                accounts.updateById(row);
            });
            revokeSessions(userNo, invited);
            return null;
        });
    }

    private UsrIdentity identity(Principal p) {
        return credentials.selectOne(Wrappers.<UsrIdentity>lambdaQuery()
                .eq(UsrIdentity::getIdentityType, p.type()).eq(UsrIdentity::getIdentityValue, p.value()).last("LIMIT 1"));
    }

    /** 与给真实帐号发码时回的有效期一致：PASSWORD_RESET 场景短信、邮件默认都是 5 分钟（OtpScenePolicies） */
    private static long ttlSeconds(Channel channel) {
        return 300;
    }

    /** 被邀请、还在职的员工帐号：邮箱按 login_email，手机号按 login_phone（有邮箱的员工以邮箱为准）。只认没绑人或绑的就是本人的 */
    private List<MchAccount> invited(Principal p) {
        var query = Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getIsOwner, false)
                .eq(MchAccount::getStatus, MchAccount.ACTIVE);
        if (IdentityType.EMAIL.equals(p.type())) {
            query.eq(MchAccount::getLoginEmail, p.value());
        } else {
            query.isNull(MchAccount::getLoginEmail).eq(MchAccount::getLoginPhone, p.value());
        }
        return accounts.selectList(query);
    }

    /** 旧会话一律失效：本人的买家与商家会话，以及以员工帐号号为键的员工会话 */
    private void revokeSessions(String userNo, List<MchAccount> invited) {
        tokenStores.of(Realm.CONSUMER).revokeUser(userNo);
        tokenStores.of(Realm.MERCHANT).revokeUser(userNo);
        Set<String> staff = new LinkedHashSet<>();
        invited.forEach(row -> staff.add(row.getMchAccountNo()));
        accounts.selectList(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getLoginUserNo, userNo))
                .forEach(row -> staff.add(row.getMchAccountNo()));
        staff.forEach(no -> tokenStores.of(Realm.MERCHANT).revokeUser(no));
    }

    private record Principal(String type, String value, Channel channel) {
        static Principal of(String raw) {
            if (raw == null || raw.isBlank()) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            return raw.contains("@")
                    ? new Principal(IdentityType.EMAIL, EmailOtpService.normalize(raw), Channel.EMAIL)
                    : new Principal(IdentityType.PHONE, raw.trim(), Channel.SMS);
        }
    }
}
