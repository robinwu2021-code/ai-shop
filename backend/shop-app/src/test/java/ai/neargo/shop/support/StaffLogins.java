package ai.neargo.shop.support;

import ai.neargo.shop.common.PhoneRegions;
import ai.neargo.shop.merchant.service.MerchantLoginService;

/**
 * 测试里建员工：员工的手机在本主体范围的商家登录人上（mch_login + mch_login_credential），
 * mch_account.login_phone 已不再是登录依据（TDD-商家端独立登录与员工帐号）。
 */
public final class StaffLogins {
    private StaffLogins() {}

    /** 本主体下以该手机登录的登录人号；没有就建一个。把返回值写进 mch_account.login_no。 */
    public static String of(MerchantLoginService logins, String entityNo, String phone) {
        String e164 = PhoneRegions.e164(phone).orElseThrow();
        return logins.findByCredential(entityNo, "PHONE", e164).map(l -> l.getLoginNo()).orElseGet(() -> {
            String no = logins.createForEntity(entityNo, "staff").getLoginNo();
            logins.setContact(no, "PHONE", phone, true);
            return no;
        });
    }
}
