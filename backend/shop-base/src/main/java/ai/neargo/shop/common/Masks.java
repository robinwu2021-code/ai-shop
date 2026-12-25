package ai.neargo.shop.common;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 脱敏口径的**唯一实现**。
 *
 * <p>此前它散成三份各写各的：{@code UserVO} 的手机号、{@code AddressVO} 的收件人号码、
 * 进件服务的结算账号。**三份实现意味着三种口径** —— 而口径不一致时，
 * 看到的人第一反应是「其中一处泄了」，然后要逐个去读代码才能确认没泄。
 *
 * <p>规则：
 * <ul>
 *   <li><b>手机号留头三尾四</b>（138****8000）：本人要能认出是不是自己的号</li>
 *   <li><b>账号类只留尾四</b>（****8000）：银行卡与二级商户号都没有「认出自己」这个需求，
 *       多留一位就是多一位泄露面</li>
 *   <li><b>姓名只留首字</b>（王**）</li>
 * </ul>
 *
 * <p>遮不遮按用途看配置（{@link MaskScope}），判断只在这里做，调用处不写 if。
 * 不带用途的 {@code phone / email / name} 等同 {@link MaskScope#DISPLAY}（默认不遮）；
 * <b>写日志、审计、入库必须指明用途</b>。不带用途的 {@link #tail(String)} 一直遮。
 *
 * <p>空值返回 {@code null} 而不是空串：前端拿到 null 才知道「没有这个值」，
 * 拿到空串会渲染成一个空的字段，看着像数据丢了。
 */
public final class Masks {

    private static volatile Set<MaskScope> masked = defaults();

    private Masks() {
    }

    /** 装入要遮的用途：启动时由 {@link MaskEnvironment} 调用一次，测试用它切换。 */
    public static void install(Set<MaskScope> scopes) {
        masked = Set.copyOf(scopes);
    }

    /** 没有配置时要遮的用途。 */
    public static Set<MaskScope> defaults() {
        return Arrays.stream(MaskScope.values()).filter(MaskScope::maskedByDefault)
                .collect(Collectors.toUnmodifiableSet());
    }

    public static String phone(String raw) {
        return phone(raw, MaskScope.DISPLAY);
    }

    /** 手机号：留头三尾四。位数不够时退化成 {@link #tail(String)}，不抛错。 */
    public static String phone(String raw, MaskScope scope) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        if (!masked.contains(scope)) {
            return s;
        }
        return s.length() < 8 ? tail(s) : s.substring(0, 3) + "****" + s.substring(s.length() - 4);
    }

    public static String email(String raw) {
        return email(raw, MaskScope.DISPLAY);
    }

    /**
     * 邮箱：本地部分留头一尾一，域名不动（{@code r***n@neargo.ai}）。
     *
     * <p><b>域名不遮</b>：遮了就分不清「发到公司邮箱」还是「发到个人邮箱」，
     * 而排查发送记录时这恰恰是第一个要看的。本地部分留两头，本人能认出是不是自己。
     */
    public static String email(String raw, MaskScope scope) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        if (!masked.contains(scope)) {
            return s;
        }
        int at = s.indexOf('@');
        if (at <= 0) {
            return tail(s);      // 不是邮箱形状时退化，不抛错
        }
        String local = s.substring(0, at);
        String domain = s.substring(at);
        if (local.length() <= 2) {
            return "*".repeat(local.length()) + domain;
        }
        return local.charAt(0) + "***" + local.charAt(local.length() - 1) + domain;
    }

    public static String name(String raw) {
        return name(raw, MaskScope.DISPLAY);
    }

    /** 姓名：留首个字符，按码点取，不会把表情或生僻字拆成半个。原文不去空白。 */
    public static String name(String raw, MaskScope scope) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (!masked.contains(scope)) {
            return raw;
        }
        return raw.substring(0, raw.offsetByCodePoints(0, 1)) + "**";
    }

    /**
     * 账号类：只留尾四位。
     *
     * <p>银行卡号、二级商户号共用它 —— 两处用不同口径，
     * 会让看到的人以为其中一处泄了更多。
     */
    public static String tail(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        return s.length() <= 4 ? "****" : "****" + s.substring(s.length() - 4);
    }

    /** 账号类，且允许按配置关掉的那几处（日志、入库）。 */
    public static String tail(String raw, MaskScope scope) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return masked.contains(scope) ? tail(raw) : raw.trim();
    }
}
