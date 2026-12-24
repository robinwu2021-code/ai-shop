package ai.neargo.shop.merchant.service;

import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 商家登录人与凭证（TDD-商家端独立登录与员工帐号 W2）：商家端（老板、员工）的登录资料只在 {@code mch_login*}，
 * 不读写会员表 {@code usr_*}。手机一律存 E.164，Email 一律小写；密码 6–32 位，存 bcrypt。
 *
 * <p>本服务只管资料与核对，不签发会话、不限流、不记审计 —— 那些由调用方（登录流程、员工管理）负责。调用方负责事务。
 */
public interface MerchantLoginService {

    int PASSWORD_MIN = 6;
    /** 系统发放的临时密码（带过期时间、首次登录必须改）的位数下限；员工自己设的仍按 {@link #PASSWORD_MIN} */
    int TEMP_PASSWORD_MIN = 4;
    int PASSWORD_MAX = 32;

    /**
     * 新建全局登录人（老板开新店、老板移转），带一条已验证的手机或 Email；号码已被别的全局登录人占用时 70105。
     * {@code market} 是帐号地区（开首店时的经营市场），可空。
     */
    MchLogin createGlobal(String displayName, String credType, String credValue, String origin, String market);

    /** 新建只属于该主体的员工登录人；手机、Email、密码另行设置。 */
    MchLogin createForEntity(String entityNo, String displayName);

    Optional<MchLogin> byNo(String loginNo);

    /** 按号码找登录人：{@code scopeKey} 为 {@link MchLoginCredential#GLOBAL} 或主体号；值会先规范化。 */
    Optional<MchLogin> findByCredential(String scopeKey, String credType, String value);

    /** 验证码登录：这个号码对应的全部可用登录人（全局 + 各主体），只取已验证的号码。 */
    List<MchLogin> findVerified(String credType, String value);

    /** 忘记密码：这个号码对应的全部可用登录人，含老板代填、尚未验证的（收到验证码即证明持有）。 */
    List<MchLogin> findInAnyScope(String credType, String value);

    /** 该登录人的某类凭证（手机、Email 为规范化后的值；密码行只用于判断有无）。 */
    Optional<MchLoginCredential> credentialOf(String loginNo, String credType);

    /**
     * 核对密码：登录人停用 RISK_BLOCKED；没设过 10457 PASSWORD_NOT_SET；不对 10456 PASSWORD_INVALID。
     * 只比对、不计数；哈希需要升级时就地重写。
     */
    void verifyPassword(String loginNo, String rawPassword);

    /** 这个密码是否就是当前密码（改密时拒绝与临时 / 预设密码相同）；没设过密码为 false。 */
    boolean isCurrentPassword(String loginNo, String rawPassword);

    /**
     * 设密码：长度 6–32 否则 BAD_REQUEST。{@code mustChange} 为真表示预设或临时密码，下次登录必须先改；
     * {@code tempExpiresAt} 只对临时密码有值。
     */
    void setPassword(String loginNo, String rawPassword, String setBy, boolean mustChange, LocalDateTime tempExpiresAt);

    /**
     * 设或换手机 / Email（{@code value} 为空则删掉这一类）。同范围内已被别的登录人占用时 70105 CONTACT_IN_USE；
     * {@code verified} 为真记验证时间，否则清空（老板代填未验证）。
     */
    void setContact(String loginNo, String credType, String value, boolean verified);

    /** 员工列表、帐号页要显示的登录资料；没有登录人的号不在结果里。 */
    record View(String loginNo, String status, String phone, boolean phoneVerified, String email,
                boolean emailVerified, boolean hasPassword, boolean mustChangePassword) {
        /** 没有手机也没有 Email：只能门店代码登录（门店型） */
        public boolean storeOnly() { return phone == null && email == null; }
    }

    /** 批量取 {@link View}（键为登录人号），一次两条查询。 */
    java.util.Map<String, View> views(java.util.Collection<String> loginNos);

    default View view(String loginNo) {
        return loginNo == null ? null : views(List.of(loginNo)).get(loginNo);
    }

    /** 帐号地区（老板开首店时的经营市场）；没有登录人或未设时为空 */
    default String marketOf(String loginNo) {
        return byNo(loginNo).map(MchLogin::getMarket).filter(m -> !m.isBlank()).orElse(null);
    }

    /** 登录标识（给人看）：手机优先（本地写法），没有就 Email；都没有为空 */
    default String identifierOf(String loginNo) {
        View v = view(loginNo);
        return v == null ? null : v.phone() != null ? ai.neargo.shop.common.PhoneRegions.local(v.phone()) : v.email();
    }

    /** 登录成功后记时间。 */
    void touchLogin(String loginNo);

    void setStatus(String loginNo, String status);

    /** 规范化：手机 → E.164（认不出 BAD_REQUEST），Email → 去空白小写。 */
    static String normalize(String credType, String value) {
        if (value == null) return null;
        if (MchLoginCredential.EMAIL.equals(credType)) return value.trim().toLowerCase(java.util.Locale.ROOT);
        if (MchLoginCredential.PHONE.equals(credType)) {
            return ai.neargo.shop.common.PhoneRegions.e164(value)
                    .orElseThrow(() -> ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST));
        }
        throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.BAD_REQUEST);
    }
}
