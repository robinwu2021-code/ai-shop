package ai.neargo.shop.merchant.service.impl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 员工预设密码（{@code shop.staff.default-password}，环境变量 {@code SHOP_STAFF_DEFAULT_PASSWORD}）。
 *
 * <p>老板建员工、重设员工密码时不传密码就用它，并要求员工首次登录改密（TDD-商家端独立登录与员工帐号 AC6、AC7）。
 * 默认值在 {@code application.yml}；覆盖成空值时不传密码的请求一律拒绝。原文不打日志、不回显。
 */
@Component
public class StaffDefaultPassword {

    private final String value;

    public StaffDefaultPassword(@Value("${shop.staff.default-password:}") String value) {
        this.value = value == null || value.isBlank() ? null : value;
    }

    public Optional<String> get() {
        return Optional.ofNullable(value);
    }

    /** 与预设密码相同（员工自改密码时不许改回预设值） */
    public boolean matches(String raw) {
        return value != null && raw != null
                && MessageDigest.isEqual(value.getBytes(StandardCharsets.UTF_8), raw.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public String toString() {
        return "StaffDefaultPassword[" + (value == null ? "unset" : "set") + "]";
    }
}
