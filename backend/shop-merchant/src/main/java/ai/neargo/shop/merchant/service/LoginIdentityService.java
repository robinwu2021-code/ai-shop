package ai.neargo.shop.merchant.service;

import ai.neargo.shop.auth.LoginUser;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

public interface LoginIdentityService {
    /**
     * @param managementNo 身分所在集团（老板 = 默认主体的集团；店员 = 所属主体的集团），未归集团为空
     * @param isDefault    默认身分：成员行带默认标（is_primary）的第一个；都没有时为列表第一个。列表里恰好一个为 true
     */
    record Identity(String identityNo, String type, String merchantNo, String merchantName,
                    int entityCount, String role, List<String> roleCodes, int storeCount,
                    String managementNo, boolean isDefault) {
        public Identity withDefault(boolean isDefault) {
            return new Identity(identityNo, type, merchantNo, merchantName, entityCount, role, roleCodes, storeCount,
                    managementNo, isDefault);
        }
    }
    final class IdentityUnavailable extends ai.neargo.shop.common.BizException {
        private final List<Identity> identities;
        public IdentityUnavailable(List<Identity> identities) {
            super(ai.neargo.shop.common.ErrorCode.NOT_FOUND);
            this.identities = identities;
        }
        public List<Identity> identities() { return identities; }
    }

    record IdentityChoice(String ticket, long expiresInSeconds, List<Identity> identities,
                          boolean canCreateOwner, String currentIdentityNo) {}
    IdentityChoice verifyAndList(String grantType, String principal, String credential, Boolean agreed,
                                 String marketCode, Locale locale);
    IdentityChoice verifyEmployeeCode(String companyCode, String employeeCode, String password,
                                      Boolean agreed, String marketCode, Locale locale);
    IdentityChoice resetEmployeePassword(String grantType, String principal, String otp, String newPassword,
                                         Boolean agreed, String marketCode);
    IdentityChoice mine(LoginUser user, String token, Locale locale);
    Identity current(LoginUser user, Locale locale);
    <T> T enter(String ticket, String identityNo, Locale locale, BiFunction<LoginUser, String, T> response);

    /**
     * 核对当前会话本人的登录密码（锁屏解锁，06 号契约）。只比对、不签发会话、不记登录日志。
     * 本人按会话定位：店主（USR）用账号的手机号、没有手机号时用邮箱；店员（MCH）用员工帐号的登录邮箱或登录手机号，
     * 与员工号密码登录同一套归属校验。连错计数与限流沿用密码登录（同一个按登录名的计数键）。
     *
     * @throws ai.neargo.shop.common.BizException 10456 密码不对；10457 本人没设过密码；10429 连错过多；10402 员工帐号已停用
     */
    void verifyPassword(LoginUser user, String password);
}
