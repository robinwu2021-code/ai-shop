package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.merchant.dto.StaffVO;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.impl.TempPasswords;
import ai.neargo.shop.common.otp.OtpEntries;
import ai.neargo.shop.common.otp.OtpScenes;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;

/**
 * 门店型员工（19 号方案 §15）：员工没有手机号和 Email，只用「门店代码 + 员工编号 + 密码」在本店的 Pocket 上登录。
 *
 * <p>登录人与密码在商家登录表（{@code mch_login*}），成员行与门店角色在 {@code mch_account}，都在平台库、一个
 * {@code PLATFORM} 事务；不碰会员表（TDD-商家端独立登录与员工帐号 W3）。
 *
 * <p>临时密码的原文只出现在返回值里，这里不打日志、不进审计。
 */
@Service
public class StoreOnlyStaffService {

    private final MerchantLoginService logins;
    private final MerchantStaffService staff;
    private final TempPasswords temps;
    private final OtpSendService otp;

    public StoreOnlyStaffService(MerchantLoginService logins, MerchantStaffService staff, TempPasswords temps,
                                 OtpSendService otp) {
        this.logins = logins;
        this.staff = staff;
        this.temps = temps;
        this.otp = otp;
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
        StaffVO vo = staff.addStoreOnly(merchantNo, displayName, employeeCode, storeNo, role, issued.password(),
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
        DataScopeContext.executeWithoutScope(() -> {
            logins.setPassword(person, issued.password(), issuedBy, true, issued.expiresAt());
            return null;
        });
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
            return DataScopeContext.executeWithoutScope(() -> logins.isCurrentPassword(person, password));
        } catch (BizException changed) {
            return false;
        }
    }

    /** A13 第一步：先挡冲突，再把验证码发到要补的手机或邮箱（登录场景的码，与验证码登录同一套） */
    public void startContact(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                             String issuedBy, String locale) {
        staff.contactTarget(merchantNo, mchAccountNo, loginPhone, loginEmail);
        boolean phone = loginPhone != null;
        String recipient = phone ? MerchantLoginService.normalize(MchLoginCredential.PHONE, loginPhone)
                : MerchantLoginService.normalize(MchLoginCredential.EMAIL, loginEmail);
        otp.send(new OtpSendService.SendCommand(OtpScenes.LOGIN, phone ? OtpSendService.Channel.SMS : OtpSendService.Channel.EMAIL,
                        phone ? loginPhone.trim() : recipient, null, locale, java.util.Map.of(), null),
                new OtpSendService.OtpContext(OtpEntries.LEGACY_AUTH, null, "staff-contact:" + issuedBy));
    }

    /** A13 第二步：员工告知验证码，验过之后登记凭证（已验证）、转为联络型；密码不变 */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO confirmContact(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                                  String otpCode) {
        staff.contactTarget(merchantNo, mchAccountNo, loginPhone, loginEmail);
        boolean phone = loginPhone != null;
        var channel = phone ? OtpSendService.Channel.SMS : OtpSendService.Channel.EMAIL;
        String recipient = phone ? loginPhone.trim() : MerchantLoginService.normalize(MchLoginCredential.EMAIL, loginEmail);
        if (otpCode == null || !otp.verifyAndConsume(new OtpSendService.VerifyCommand(OtpScenes.LOGIN, channel, recipient, null, otpCode),
                new OtpSendService.OtpContext(OtpEntries.LEGACY_AUTH, null, null))) {
            throw BizException.of(ErrorCode.OTP_INVALID);
        }
        return staff.convertToContact(merchantNo, mchAccountNo, loginPhone, loginEmail);
    }

    /** A5 第一步（员工本人）：先挡冲突，再把验证码发到要设的新手机或邮箱；首次设定不需要旧号码的码 */
    public void startOwnContact(String mchAccountNo, String loginPhone, String loginEmail, String locale) {
        staff.ownContactTarget(mchAccountNo, loginPhone, loginEmail);
        boolean phone = loginPhone != null;
        String recipient = phone ? loginPhone.trim() : MerchantLoginService.normalize(MchLoginCredential.EMAIL, loginEmail);
        otp.send(new OtpSendService.SendCommand(OtpScenes.LOGIN, phone ? OtpSendService.Channel.SMS : OtpSendService.Channel.EMAIL,
                        recipient, null, locale, java.util.Map.of(), null),
                new OtpSendService.OtpContext(OtpEntries.LEGACY_AUTH, null, "staff-me-contact:" + mchAccountNo));
    }

    /** A5 第二步：核对新号码收到的验证码，写入（已验证），吊销本人其他会话 */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO confirmOwnContact(String mchAccountNo, String loginPhone, String loginEmail, String otpCode,
                                     String keepToken) {
        staff.ownContactTarget(mchAccountNo, loginPhone, loginEmail);
        boolean phone = loginPhone != null;
        var channel = phone ? OtpSendService.Channel.SMS : OtpSendService.Channel.EMAIL;
        String recipient = phone ? loginPhone.trim() : MerchantLoginService.normalize(MchLoginCredential.EMAIL, loginEmail);
        if (otpCode == null || !otp.verifyAndConsume(new OtpSendService.VerifyCommand(OtpScenes.LOGIN, channel, recipient, null, otpCode),
                new OtpSendService.OtpContext(OtpEntries.LEGACY_AUTH, null, null))) {
            throw BizException.of(ErrorCode.OTP_INVALID);
        }
        return staff.setOwnContact(mchAccountNo, loginPhone, loginEmail, keepToken);
    }
}
