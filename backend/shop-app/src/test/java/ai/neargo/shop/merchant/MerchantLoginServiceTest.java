package ai.neargo.shop.merchant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** TDD-商家端独立登录与员工帐号 W2：商家登录人与凭证只在 mch_login*，按范围查重。 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("W2 商家登录服务")
class MerchantLoginServiceTest {
    @Autowired private MerchantLoginService logins;

    private static String email() { return "w2." + UUID.randomUUID().toString().substring(0, 8) + "@Example.test"; }

    private static ErrorCode code(Runnable r) {
        try { r.run(); } catch (BizException e) { return e.errorCode(); }
        return null;
    }

    @Test
    @DisplayName("全局登录人：Email 规范化、全局唯一；密码 6–32、可验、与当前密码比对")
    void globalLoginOwnsUniqueEmailAndPassword() {
        String mail = email();
        MchLogin owner = logins.createGlobal("老板", MchLoginCredential.EMAIL, mail, MchLogin.ORIGIN_SIGNUP, "TW");
        assertThat(owner.getLoginNo()).startsWith("MLG");
        assertThat(logins.findByCredential(MchLoginCredential.GLOBAL, MchLoginCredential.EMAIL, mail.toUpperCase()))
                .map(MchLogin::getLoginNo).hasValue(owner.getLoginNo());
        assertThat(code(() -> logins.createGlobal("别人", MchLoginCredential.EMAIL, mail, MchLogin.ORIGIN_SIGNUP, "TW")))
                .as("同一 Email 不能有第二个全局登录人").isEqualTo(ErrorCode.CONTACT_IN_USE);

        assertThat(code(() -> logins.verifyPassword(owner.getLoginNo(), "Whatever-1"))).isEqualTo(ErrorCode.PASSWORD_NOT_SET);
        assertThat(code(() -> logins.setPassword(owner.getLoginNo(), "12345", null, false, null))).isEqualTo(ErrorCode.BAD_REQUEST);
        assertThat(code(() -> logins.setPassword(owner.getLoginNo(), "x".repeat(33), null, false, null))).isEqualTo(ErrorCode.BAD_REQUEST);
        logins.setPassword(owner.getLoginNo(), "Owner-pass-1", null, false, null);
        logins.verifyPassword(owner.getLoginNo(), "Owner-pass-1");
        assertThat(code(() -> logins.verifyPassword(owner.getLoginNo(), "Owner-pass-2"))).isEqualTo(ErrorCode.PASSWORD_INVALID);
        assertThat(logins.isCurrentPassword(owner.getLoginNo(), "Owner-pass-1")).isTrue();

        logins.setStatus(owner.getLoginNo(), MchLogin.DISABLED);
        assertThat(code(() -> logins.verifyPassword(owner.getLoginNo(), "Owner-pass-1"))).isEqualTo(ErrorCode.RISK_BLOCKED);
    }

    @Test
    @DisplayName("员工登录人按主体独立：同一手机可在两个主体各一个；同主体重复 70105；验证码只列已验证的")
    void staffLoginsAreScopedPerEntity() {
        String e1 = "E" + UUID.randomUUID().toString().substring(0, 8);
        String e2 = "E" + UUID.randomUUID().toString().substring(0, 8);
        String phone = "0912" + String.valueOf(System.nanoTime()).substring(7, 13);
        MchLogin a = logins.createForEntity(e1, "小张");
        MchLogin b = logins.createForEntity(e2, "小张");
        MchLogin c = logins.createForEntity(e1, "小李");
        logins.setContact(a.getLoginNo(), MchLoginCredential.PHONE, phone, true);
        logins.setContact(b.getLoginNo(), MchLoginCredential.PHONE, phone, false);
        assertThat(code(() -> logins.setContact(c.getLoginNo(), MchLoginCredential.PHONE, phone, true)))
                .as("同主体同手机").isEqualTo(ErrorCode.CONTACT_IN_USE);

        assertThat(logins.credentialOf(a.getLoginNo(), MchLoginCredential.PHONE)).get()
                .extracting(MchLoginCredential::getCredValue).isEqualTo("+886" + phone.substring(1));
        assertThat(logins.findByCredential(e1, MchLoginCredential.PHONE, phone)).map(MchLogin::getLoginNo).hasValue(a.getLoginNo());
        assertThat(logins.findByCredential(MchLoginCredential.GLOBAL, MchLoginCredential.PHONE, phone))
                .as("员工号码不在全局范围").isEmpty();
        assertThat(logins.findVerified(MchLoginCredential.PHONE, phone)).extracting(MchLogin::getLoginNo)
                .as("老板代填未验证的不列").containsExactly(a.getLoginNo());

        logins.setContact(b.getLoginNo(), MchLoginCredential.PHONE, phone, true);
        assertThat(logins.findVerified(MchLoginCredential.PHONE, phone)).extracting(MchLogin::getLoginNo)
                .containsExactly(a.getLoginNo(), b.getLoginNo());
        logins.setContact(a.getLoginNo(), MchLoginCredential.PHONE, null, false);
        assertThat(logins.credentialOf(a.getLoginNo(), MchLoginCredential.PHONE)).as("空值即删除").isEmpty();
        logins.setContact(c.getLoginNo(), MchLoginCredential.PHONE, phone, true);
    }

    @Test
    @DisplayName("预设 / 临时密码：mustChange 记在登录人上，改密后清掉")
    void mustChangeFlagFollowsPassword() {
        MchLogin s = logins.createForEntity("E" + UUID.randomUUID().toString().substring(0, 8), "小王");
        logins.setPassword(s.getLoginNo(), "Default-1", "MACC1", true, null);
        assertThat(logins.byNo(s.getLoginNo())).get().extracting(MchLogin::mustChangePassword, MchLogin::getPwdSetBy)
                .containsExactly(true, "MACC1");
        logins.setPassword(s.getLoginNo(), "Mine-pass-1", s.getLoginNo(), false, null);
        assertThat(logins.byNo(s.getLoginNo())).get().extracting(MchLogin::mustChangePassword).isEqualTo(false);
    }

    @Test
    @DisplayName("认不出的手机号 400")
    void badPhoneRejected() {
        assertThatThrownBy(() -> MerchantLoginService.normalize(MchLoginCredential.PHONE, "12ab"))
                .isInstanceOf(BizException.class);
    }
}
