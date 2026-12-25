package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.MaskScope;
import ai.neargo.shop.common.Masks;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.common.otp.service.OtpSendService.Channel;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.service.MerchantAccountService;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchantbridge.MerchantDeregisterChecks;
import ai.neargo.shop.user.service.TestIdentityService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 老板的商家帐号设置：换手机、绑 / 换 Email、注销（TDD-商家端独立登录与员工帐号 §6 偏差 4）。
 *
 * <p>全部只动商家登录人（{@code mch_login*}），会员帐号不受影响；变更记进 {@code mch_login_log}
 * （event = PHONE_CHANGE / EMAIL_BIND / EMAIL_CHANGE / DEREGISTER，reason 放脱敏的前后值）。
 * 验证码用登录场景，与原来的会员帐号设置同一套码。
 */
@Service
public class MerchantAccountServiceImpl implements MerchantAccountService {

    private static final Logger log = LoggerFactory.getLogger(MerchantAccountServiceImpl.class);
    static final String PHONE_CHANGE = "PHONE_CHANGE";
    static final String EMAIL_BIND = "EMAIL_BIND";
    static final String EMAIL_CHANGE = "EMAIL_CHANGE";
    static final String DEREGISTER = "DEREGISTER";

    private final MerchantLoginService logins;
    private final MerchantStaffService staff;
    private final MerchantDeregisterChecks checks;
    private final OtpSendService otp;
    private final TokenStores tokens;
    private final MchAccountMapper accounts;
    private final JdbcTemplate platform;
    private final List<String> mockPrefixes;
    private final boolean mailUsable;
    private TestIdentityService testIdentities;

    public MerchantAccountServiceImpl(MerchantLoginService logins, MerchantStaffService staff,
                                      MerchantDeregisterChecks checks, OtpSendService otp, TokenStores tokens,
                                      MchAccountMapper accounts,
                                      @Qualifier(ModuleDataSources.PLATFORM_DATA_SOURCE) DataSource platform,
                                      @Value("${shop.sms.mock-prefixes:}") String mockPrefixes,
                                      @Value("${shop.mail.stub:true}") boolean mailStub,
                                      @Value("${shop.mail.otp-stub-allowed:false}") boolean stubOtpAllowed) {
        this.logins = logins;
        this.staff = staff;
        this.checks = checks;
        this.otp = otp;
        this.tokens = tokens;
        this.accounts = accounts;
        this.platform = new JdbcTemplate(platform);
        this.mockPrefixes = mockPrefixes == null ? List.of() : Arrays.stream(mockPrefixes.split(","))
                .map(String::trim).filter(s -> !s.isEmpty()).toList();
        this.mailUsable = !mailStub || stubOtpAllowed;
    }

    /** 测试身份白名单：模拟号段里的白名单号照样能收码（与会员帐号设置同一口径）。没有时视为空 */
    @Autowired(required = false)
    void setTestIdentities(TestIdentityService testIdentities) {
        this.testIdentities = testIdentities;
    }

    private enum VerifyBy { PHONE, EMAIL }

    @Override
    public Account account(LoginUser user) {
        if (user.subjectKind() == SubjectKind.MCH) {
            // Staff sessions read their own login phone; every write stays with the owner (AC20).
            MchAccount row = DataScopeContext.executeWithoutScope(() -> accounts.selectOne(
                    Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getMchAccountNo, user.userNo()).last("limit 1")));
            var view = row == null ? null : DataScopeContext.executeWithoutScope(() -> logins.view(row.getLoginNo()));
            // A6：员工另回登录 Email 与员工编号；写操作员工走 /biz/staff/me/*
            return new Account(row == null ? null : row.getLoginNo(), user.userNo(),
                    view == null ? null : ai.neargo.shop.common.PhoneRegions.local(view.phone()), null,
                    view != null && view.hasPassword(), false, null, false, false, mockPrefixes,
                    view == null ? null : view.email(), row == null ? null : row.getEmployeeCode());
        }
        return view(owner(user));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public Account changePhone(LoginUser user, String currentToken, String currentCode, String newPhone,
                               String newCode, String clientIp) {
        if (newPhone == null || !newPhone.matches("\\+?\\d{6,20}") || blank(currentCode) || blank(newCode)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var before = owner(user);
        String normalized = MerchantLoginService.normalize(MchLoginCredential.PHONE, newPhone);
        // Rule ⑦: refuse before the user goes through two steps for a code that can never arrive.
        if (verifyBy(before) == null || !smsDeliverable(normalized)) {
            throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        }
        // Checked before any code is consumed: the same phone cannot carry two live codes at once.
        if (normalized.equals(before.phone())) throw BizException.of(ErrorCode.PHONE_ALREADY_BOUND);
        verifyCurrent(before, currentCode);
        verify(Channel.SMS, newPhone.trim(), newCode);
        setContact(before.loginNo(), MchLoginCredential.PHONE, normalized);
        record(before.loginNo(), PHONE_CHANGE, mask(before.phone()) + "→" + mask(normalized), clientIp);
        revokeOthersAfterCommit(before.loginNo(), currentToken);
        return view(owner(user));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public Account bindEmail(LoginUser user, String currentToken, String email, String code, String currentCode,
                             String clientIp) {
        if (blank(email) || blank(code)) throw BizException.of(ErrorCode.BAD_REQUEST);
        String normalized = MerchantLoginService.normalize(MchLoginCredential.EMAIL, email);
        var before = owner(user);
        if (!emailDeliverable(normalized)) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        // Checked before any code is consumed: the same address cannot carry two live codes at once.
        if (normalized.equals(before.email())) throw BizException.of(ErrorCode.EMAIL_ALREADY_BOUND);
        if (before.email() != null) {
            // D3: replacing an email needs a code to the current one.
            if (blank(currentCode)) throw BizException.of(ErrorCode.BAD_REQUEST);
            verify(Channel.EMAIL, before.email(), currentCode);
        }
        verify(Channel.EMAIL, normalized, code);
        setContact(before.loginNo(), MchLoginCredential.EMAIL, normalized);
        record(before.loginNo(), before.email() == null ? EMAIL_BIND : EMAIL_CHANGE,
                (before.email() == null ? "" : Masks.email(before.email(), MaskScope.LOG)) + "→" + Masks.email(normalized, MaskScope.LOG), clientIp);
        revokeOthersAfterCommit(before.loginNo(), currentToken);
        return view(owner(user));
    }

    @Override
    public Precheck precheck(LoginUser user) {
        var me = owner(user);
        var blockers = checks.blockers(me.loginNo());
        VerifyBy by = verifyBy(me);
        String target = by == null ? null : by == VerifyBy.PHONE ? ai.neargo.shop.common.PhoneRegions.local(me.phone()) : me.email();
        String masked = target == null ? null : by == VerifyBy.PHONE ? Masks.phone(target, MaskScope.UNVERIFIED) : Masks.email(target, MaskScope.UNVERIFIED);
        // 员工登录人与老板是不同的人（各主体独立），注销老板不影响任何员工身份
        return new Precheck(blockers.isEmpty() && by != null, by == null ? null : by.name(), target, masked,
                blockers, 0);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void deregister(LoginUser user, String code, String clientIp) {
        var me = owner(user);
        verifyCurrent(me, code);
        // Re-check inside the transaction: an order may have arrived since the page was opened.
        if (!checks.blockers(me.loginNo()).isEmpty()) throw BizException.of(ErrorCode.DEREGISTER_BLOCKED);
        record(me.loginNo(), DEREGISTER, null, clientIp);
        staff.retireOwner(me.loginNo());
        DataScopeContext.executeWithoutScope(() -> {
            // 手机 / Email 释放出来：同一个号以后可以重新开店（建新的登录人）
            logins.setContact(me.loginNo(), MchLoginCredential.PHONE, null, false);
            logins.setContact(me.loginNo(), MchLoginCredential.EMAIL, null, false);
            logins.setStatus(me.loginNo(), MchLogin.DISABLED);
            return null;
        });
        afterCommit(() -> tokens.of(Realm.MERCHANT).revokeUser(me.loginNo()));
    }

    // ------------------------------------------------------------------ internal

    private MerchantLoginService.View owner(LoginUser user) {
        if (user.realm() != Realm.MERCHANT || user.subjectKind() != SubjectKind.USR) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        var view = DataScopeContext.executeWithoutScope(() -> logins.view(user.userNo()));
        if (view == null || !MchLogin.ACTIVE.equals(view.status())) throw BizException.of(ErrorCode.UNAUTHORIZED);
        return view;
    }

    private Account view(MerchantLoginService.View v) {
        VerifyBy by = verifyBy(v);
        return new Account(v.loginNo(), v.loginNo(), ai.neargo.shop.common.PhoneRegions.local(v.phone()), v.email(),
                v.hasPassword(), by != null,
                by == null ? null : by.name(), mailUsable, true, mockPrefixes);
    }

    private void setContact(String loginNo, String type, String value) {
        try {
            DataScopeContext.executeWithoutScope(() -> {
                logins.setContact(loginNo, type, value, true);
                return null;
            });
        } catch (BizException taken) {
            // The contract reports every "this number belongs to someone else" case as 10409.
            if (taken.errorCode() == ErrorCode.CONTACT_IN_USE) throw BizException.of(ErrorCode.CONFLICT);
            throw taken;
        }
    }

    private VerifyBy verifyBy(MerchantLoginService.View v) {
        if (v.phone() != null && smsDeliverable(v.phone())) return VerifyBy.PHONE;
        if (v.email() != null && emailDeliverable(v.email())) return VerifyBy.EMAIL;
        return null;
    }

    private void verifyCurrent(MerchantLoginService.View v, String code) {
        VerifyBy by = verifyBy(v);
        if (by == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        // 短信码按页面上的号码存（本地写法，即 Account.phone 回给页面的那个），凭证存的是 E.164
        verify(by == VerifyBy.PHONE ? Channel.SMS : Channel.EMAIL,
                by == VerifyBy.PHONE ? ai.neargo.shop.common.PhoneRegions.local(v.phone()) : v.email(), code);
    }

    /** Same rule as the OTP channel: mocked prefixes never get a real SMS, whitelisted test numbers still log in. */
    private boolean smsDeliverable(String phone) {
        return mockPrefixes.stream().noneMatch(phone::startsWith)
                || testIdentities != null && testIdentities.isTestIdentity(TestIdentityService.PHONE, phone);
    }

    private boolean emailDeliverable(String email) {
        return mailUsable || testIdentities != null && testIdentities.isTestIdentity(TestIdentityService.EMAIL, email);
    }

    private void verify(Channel channel, String recipient, String code) {
        if (blank(code) || !otp.verifyAndConsume(
                new OtpSendService.VerifyCommand(OtpScenes.LOGIN, channel, recipient, null, code),
                new OtpSendService.OtpContext(OtpEntries.BIZ_LOGIN, null, null))) {
            throw BizException.of(ErrorCode.OTP_INVALID);
        }
    }

    private void record(String loginNo, String event, String change, String clientIp) {
        String reason = change == null ? null : change.length() > 64 ? change.substring(0, 64) : change;
        platform.update("INSERT INTO mch_login_log (at, event, user_no, success, reason, client_ip) VALUES (?,?,?,?,?,?)",
                LocalDateTime.now(), event, loginNo, 1, reason, clientIp);
    }

    private static String mask(String phone) {
        return phone == null ? "" : Masks.phone(phone, MaskScope.LOG);
    }

    private void revokeOthersAfterCommit(String loginNo, String keepToken) {
        afterCommit(() -> tokens.of(Realm.MERCHANT).revokeUserExcept(loginNo, keepToken));
    }

    private static void afterCommit(Runnable revoke) {
        Runnable safe = () -> {
            try {
                revoke.run();
            } catch (RuntimeException failure) {
                // The change is committed; a failed revocation must not report it as failed.
                log.error("[account] revoking sessions failed", failure);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
