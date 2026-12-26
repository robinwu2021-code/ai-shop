package ai.neargo.shop.common;

import java.util.List;

/**
 * 手机号的**格式判据**，一处定义。
 *
 * <p><b>为什么不是「11 位数字」</b>：只查位数会放行 {@code 00000000000} 与
 * {@code 12345678901} —— 它们进得了库、进得了订单快照，而问题要到履约那一端才暴露：
 * 骑手打不通、自提点核销不了，且那时已经查不出是谁在哪一步填错的。
 * 第二位限定 3–9 是大陆号段的现行事实（1 后面接 0/1/2 的号段不发给个人）。
 *
 * <p>与端上 {@code @shared/utils/validate} 的 {@code isPhone} 是**同一条正则**。
 * 两处都要有：端上拦是为了当场给提示，后端拦是因为端上那道拦不住直接打接口的调用方。
 *
 * <p><b>按用途选，不要合并</b>：
 * <ul>
 *   <li>新写一个号进来（收货人电话、会员建档）：{@link #valid}；</li>
 *   <li>登录、换号：{@link #loginAcceptable}，员工登录号 {@link #validStaffLogin}。
 *       <b>只能放宽不能收紧</b> —— 存量里已有格式不对的账号，收紧等于让这些人当场登不进来；</li>
 *   <li>能不能发大陆短信：{@link #isCnMobile}；按区号选短信渠道用 {@link PhoneRegions}。</li>
 * </ul>
 */
public final class Phones {

    /** 台湾短信通道格式。只用于发送/市场识别，不改写已有账号或 OTP 存储键。 */
    public static String taiwanMobile(String phone) {
        if (phone == null) return null;
        String digits = phone.replaceAll("[ .-]", "");
        if (digits.startsWith("+886")) digits = digits.substring(1);
        if (digits.startsWith("886")) {
            digits = digits.substring(3);
            if (!digits.startsWith("0")) digits = "0" + digits;
        }
        return digits.matches(TW_LOCAL_MOBILE) ? digits : null;
    }

    /** 同一个台湾手机号在库里可能出现的写法（登录存 {@code +886…}，柜台录入存 {@code 09…}）；不是台湾手机号时为空。 */
    public static List<String> taiwanAliases(String phone) {
        String local = taiwanMobile(phone);
        if (local == null) {
            return List.of();
        }
        String national = local.substring(1);
        return List.of("+886" + national, local, "886" + national, "+8860" + national);
    }

    /** 中国大陆手机号。用于 {@code @Pattern(regexp = Phones.CN_MOBILE)}。 */
    public static final String CN_MOBILE = "^1[3-9]\\d{9}$";

    /** 拒绝时的提示。**要点名字段** —— 只说「参数错误」的话，用户改哪儿全靠猜。 */
    public static final String MESSAGE = "手机号格式不对，应为 11 位大陆手机号";

    /**
     * 海外号码的**宽判据**：3–20 位数字（可带一个前导 +）。
     *
     * <p><b>为什么不逐国校验</b>：各国的号码规则加起来是一张永远过期的表，
     * 而它错了的后果是「一个真号被拒收」—— 比放行一个假号更糟：
     * 后者在履约时还能人工补救，前者让人根本存不了地址。
     * 一期只拦「明显不是号码」的东西（空、太短、带字母）。
     */
    public static final String INTL_MOBILE = "^\\+?\\d{3,20}$";

    /**
     * 按国家挑判据。
     *
     * <p>中国大陆仍走严格那条（理由见类注释：只查位数会放行 00000000000，
     * 而问题要到骑手打不通那一刻才暴露）。
     *
     * @param countryCode ISO 两位码；空或 {@code CN} 都按大陆算 —— 旧端不发这个字段
     */
    public static boolean valid(String phone, String countryCode) {
        return mainland(countryCode) ? isCnMobile(phone) : isIntl(phone);
    }

    /** 台湾手机号的本地写法。 */
    public static final String TW_LOCAL_MOBILE = "09[0-9]{8}";

    /** 带区号的完整写法（E.164，最多 15 位）。 */
    public static final String E164 = "\\+[1-9]\\d{6,14}";

    /** 大陆号段内的手机号，即大陆短信通道发得出去的号。 */
    public static boolean isCnMobile(String phone) {
        return phone != null && phone.matches(CN_MOBILE);
    }

    /** 海外号码的宽判据，见 {@link #INTL_MOBILE}。 */
    public static boolean isIntl(String phone) {
        return phone != null && phone.matches(INTL_MOBILE);
    }

    /** 登录凭证能不能是这个号：6–20 位数字，可带前导 +，不看号段。 */
    public static boolean loginAcceptable(String phone) {
        return phone != null && phone.matches("\\+?\\d{6,20}");
    }

    /** 11 位数字，不看号段：存量登录号里有号段外的。 */
    public static boolean isElevenDigits(String phone) {
        return phone != null && phone.matches("\\d{11}");
    }

    /** 1 开头的 11 位数字，含未发放的号段：测试号特意用不会是真人的号段。 */
    public static boolean isCnShaped(String phone) {
        return phone != null && phone.matches("1\\d{10}");
    }

    /** 员工登录号：大陆主体任意 11 位（存量号要加得回来），其他市场同 {@link #isIntl}。 */
    public static boolean validStaffLogin(String phone, String countryCode) {
        return mainland(countryCode) ? isElevenDigits(phone) : isIntl(phone);
    }

    /** 大陆手机号去掉 {@code +86}；其他原样返回。 */
    public static String withoutCnPrefix(String phone) {
        return phone != null && phone.startsWith("+86") && isCnMobile(phone.substring(3)) ? phone.substring(3) : phone;
    }

    private static boolean mainland(String countryCode) {
        return countryCode == null || countryCode.isBlank() || "CN".equals(countryCode);
    }

    private Phones() {
    }
}
