package ai.neargo.shop.common;

import java.util.Optional;

/**
 * 手机号 → E.164（{@code +区号号码}）。短信能不能发、走哪个渠道只看这个结果的区号前缀（TDD-短信按号码区号路由）。
 * 认得的本地写法：台湾 {@code 09xxxxxxxx}、大陆 11 位 {@code 1[3-9]…}；已带 {@code +} 的按原样去掉空格与连字符。
 */
public final class PhoneRegions {

    private PhoneRegions() {
    }

    public static Optional<String> e164(String phone) {
        if (phone == null || phone.isBlank()) {
            return Optional.empty();
        }
        String tw = Phones.taiwanMobile(phone);
        if (tw != null) {
            return Optional.of("+886" + tw.substring(1));
        }
        String digits = phone.replaceAll("[ .()-]", "");
        if (digits.matches(Phones.CN_MOBILE)) {
            return Optional.of("+86" + digits);
        }
        if (digits.matches("\\+[1-9][0-9]{6,19}")) {
            return Optional.of(digits);
        }
        return Optional.empty();
    }

    /**
     * E.164 → 给人看的本地写法：{@code +886912…} → {@code 0912…}，{@code +86138…} → {@code 138…}；其他原样。
     * 商家登录凭证按 E.164 存，回给页面时用它，页面上的号码与老板当初填的一样。
     */
    public static String local(String e164) {
        if (e164 == null) return null;
        if (e164.startsWith("+886") && e164.length() == 13) return "0" + e164.substring(4);
        if (e164.startsWith("+86") && e164.length() == 14) return e164.substring(3);
        return e164;
    }
}
