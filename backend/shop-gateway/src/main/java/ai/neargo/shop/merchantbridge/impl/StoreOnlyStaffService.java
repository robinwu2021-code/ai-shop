package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.dto.StaffVO;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.impl.TempPasswords;
import ai.neargo.shop.user.service.AuthService;
import ai.neargo.shop.user.service.EmailOtpService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;

/**
 * 门店型员工（19 号方案 §15）：员工没有手机号和 Email，只用「门店代码 + 员工编号 + 密码」在本店的 Pocket 上登录。
 *
 * <p>跨 C 端帐号（{@code usr_account} / {@code usr_identity}，shop-core）与 B 端帐号（{@code mch_account}，shop-merchant）
 * 两个模块，所以编排放在 gateway；两张表都在平台库，一个 {@code PLATFORM} 事务。
 *
 * <p>临时密码的原文只出现在返回值里，这里不打日志、不进审计。
 */
@Service
public class StoreOnlyStaffService {

    private final AuthService auth;
    private final MerchantStaffService staff;
    private final TempPasswords temps;
    private final ObjectProvider<EmailOtpService> emailOtp;

    public StoreOnlyStaffService(AuthService auth, MerchantStaffService staff, TempPasswords temps,
                                 ObjectProvider<EmailOtpService> emailOtp) {
        this.auth = auth;
        this.staff = staff;
        this.temps = temps;
        this.emailOtp = emailOtp;
    }

    /** 建好的员工 + 只此一次的临时密码 */
    public record Created(StaffVO staff, String tempPassword, LocalDateTime tempPasswordExpiresAt) {
        @Override
        public String toString() {
            return "Created[" + staff.mchAccountNo() + "]";
        }
    }

    public record TempPassword(String tempPassword, LocalDateTime expiresAt) {
        @Override
        public String toString() {
            return "TempPassword[expiresAt=" + expiresAt + "]";
        }
    }

    /** A7 {@code accountKind = STORE_ONLY}：STAFF 帐号 → 门店型 mch_account → 门店角色 → 临时密码，同一事务 */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public Created create(String merchantNo, String displayName, String employeeCode, String storeNo, String role,
                          String issuedBy) {
        var issued = temps.issue(null);
        String userNo = DataScopeContext.executeWithoutScope(() -> auth.createStaffAccount(displayName, issued.password()));
        StaffVO vo = staff.addStoreOnly(merchantNo, displayName, employeeCode, storeNo, role, userNo,
                issued.expiresAt(), issuedBy);
        return new Created(vo, issued.password(), issued.expiresAt());
    }

    /**
     * A12 重发临时密码。{@code byOwner=false} 是店长：只能给本店、角色都不是店长的门店型员工。
     * 同一个发放人、同一个键 10 分钟内重放返回同一个临时密码（还没被改掉或换掉时）。
     */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public TempPassword reissue(String merchantNo, String idempotencyKey, String mchAccountNo, boolean byOwner,
                                String actorStoreNo, String issuedBy) {
        String person = staff.tempPasswordTarget(merchantNo, mchAccountNo, byOwner, actorStoreNo);
        String scoped = merchantNo + ":" + issuedBy + ":" + idempotencyKey;
        var replay = temps.replay(scoped, mchAccountNo);
        if (replay.isPresent() && stillCurrent(person, replay.get().password())) {
            return new TempPassword(replay.get().password(), replay.get().expiresAt());
        }
        var issued = temps.issue(mchAccountNo);
        DataScopeContext.executeWithoutScope(() -> auth.setPassword(person, issued.password()));
        staff.markTempPassword(merchantNo, mchAccountNo, issued.expiresAt(), issuedBy);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    temps.remember(scoped, issued);
                }
            });
        } else {
            temps.remember(scoped, issued);
        }
        return new TempPassword(issued.password(), issued.expiresAt());
    }

    private boolean stillCurrent(String person, String password) {
        try {
            DataScopeContext.executeWithoutScope(() -> auth.verifyPasswordOf(person, password));
            return true;
        } catch (BizException changed) {
            return false;
        }
    }

    /** A13 第一步：先挡冲突，再把验证码发到要补的手机或邮箱 */
    public void startContact(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                             String issuedBy, String locale) {
        staff.contactTarget(merchantNo, mchAccountNo, loginPhone, loginEmail);
        if (DataScopeContext.executeWithoutScope(() -> auth.contactTaken(loginPhone, loginEmail))) {
            throw BizException.of(ErrorCode.CONTACT_IN_USE);
        }
        if (loginPhone != null) {
            auth.sendOtp(loginPhone, "staff-contact:" + issuedBy);
        } else {
            EmailOtpService mail = emailOtp.getIfAvailable();
            if (mail == null) throw BizException.of(ErrorCode.BAD_REQUEST);
            mail.send(loginEmail, locale);
        }
    }

    /** A13 第二步：员工告知验证码，验过之后登记凭证、转为联络型；密码不变 */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO confirmContact(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                                  String otp) {
        String person = staff.contactTarget(merchantNo, mchAccountNo, loginPhone, loginEmail);
        boolean phone = loginPhone != null;
        auth.verify(new AuthService.LoginCommand(phone ? AuthService.GRANT_PHONE_OTP : AuthService.GRANT_EMAIL_OTP,
                phone ? loginPhone : loginEmail, otp, null, null, true));
        DataScopeContext.executeWithoutScope(() -> auth.bindStaffContact(person, loginPhone, loginEmail));
        return staff.convertToContact(merchantNo, mchAccountNo, loginPhone, loginEmail);
    }
}
