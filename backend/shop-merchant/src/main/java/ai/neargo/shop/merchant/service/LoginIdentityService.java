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

    /**
     * @param preselectedStoreNo 门店代码登录（19 号方案 §4.2）：登录时已经定了门店，进入后直接落在这家店、不显示选店；其余方式为空
     */
    record IdentityChoice(String ticket, long expiresInSeconds, List<Identity> identities,
                          boolean canCreateOwner, String currentIdentityNo, String preselectedStoreNo,
                          boolean mustChangePassword) {
        public IdentityChoice(String ticket, long expiresInSeconds, List<Identity> identities,
                              boolean canCreateOwner, String currentIdentityNo) {
            this(ticket, expiresInSeconds, identities, canCreateOwner, currentIdentityNo, null, false);
        }

        public IdentityChoice(String ticket, long expiresInSeconds, List<Identity> identities,
                              boolean canCreateOwner, String currentIdentityNo, String preselectedStoreNo) {
            this(ticket, expiresInSeconds, identities, canCreateOwner, currentIdentityNo, preselectedStoreNo, false);
        }
    }
    IdentityChoice verifyAndList(String grantType, String principal, String credential, Boolean agreed,
                                 String marketCode, Locale locale);
    IdentityChoice verifyEmployeeCode(String companyCode, String employeeCode, String password,
                                      Boolean agreed, String marketCode, Locale locale);
    /**
     * 门店代码 + 员工编号 + 密码（19 号方案 §4.2）。只能在绑定到这家门店、密钥一致的设备上用。
     * 门店代码、编号、门店归属、没设密码、密码错一律 10456（审计记真实原因）；设备不符 70006 DEVICE_NOT_BOUND；
     * 关店 70006 STORE_CLOSED（密码通过之后才说）；连错 10429。
     */
    default IdentityChoice verifyStoreEmployee(String storeCode, String employeeCode, String password,
                                               String deviceId, String deviceToken, Boolean agreed,
                                               String marketCode, Locale locale) {
        throw new UnsupportedOperationException();
    }

    IdentityChoice resetEmployeePassword(String grantType, String principal, String otp, String newPassword,
                                         Boolean agreed, String marketCode);
    IdentityChoice mine(LoginUser user, String token, Locale locale);
    Identity current(LoginUser user, Locale locale);
    <T> T enter(String ticket, String identityNo, Locale locale, BiFunction<LoginUser, String, T> response);

    /** 进入后的响应；{@code storeNo} 是票据预选的门店（门店代码登录），其余方式为空 */
    interface EnterResponse<T> {
        T apply(LoginUser user, String session, String storeNo);
    }

    default <T> T enter(String ticket, String identityNo, Locale locale, EnterResponse<T> response) {
        return enter(ticket, identityNo, locale, (BiFunction<LoginUser, String, T>) (u, t) -> response.apply(u, t, null));
    }

    /**
     * 带新密码进入（19 号方案 §15.4）：票据是拿临时密码换来的（{@code mustChangePassword}）时必须带
     * {@code newPassword}（8–72 位、不同于临时密码），否则 10476；改密与签发令牌同一事务。其余票据忽略它。
     */
    default <T> T enter(String ticket, String identityNo, Locale locale, String newPassword, EnterResponse<T> response) {
        return enter(ticket, identityNo, locale, response);
    }

    /**
     * 核对当前会话本人的登录密码（锁屏解锁，06 号契约）。只比对、不签发会话、不记登录日志。
     * 本人按会话定位：店主（USR）用账号的手机号、没有手机号时用邮箱；店员（MCH）用员工帐号的登录邮箱或登录手机号，
     * 与员工号密码登录同一套归属校验。连错计数与限流沿用密码登录（同一个按登录名的计数键）。
     *
     * @throws ai.neargo.shop.common.BizException 10456 密码不对；10457 本人没设过密码；10429 连错过多；10402 员工帐号已停用
     */
    void verifyPassword(LoginUser user, String password);
}
