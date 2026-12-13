package ai.neargo.shop.portal.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.merchant.service.DeviceBindingService;
import ai.neargo.shop.spi.platform.AuditLogPort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 营运后台：门店代码登录记录与设备绑定（19 号方案 O2、O3）。不新增权限码（§6.5）：查记录用商家只读，停用绑定是处置动作，用商家封禁。
 */
@RestController
@Profile("ops")
@Validated
public class OpsStoreLoginController {

    private final JdbcTemplate jdbc;
    private final DeviceBindingService devices;
    private final AuditLogPort audit;

    public OpsStoreLoginController(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc,
                                   DeviceBindingService devices, AuditLogPort audit) {
        this.jdbc = jdbc;
        this.devices = devices;
        this.audit = audit;
    }

    /**
     * @param mchAccountNo 员工帐号号，已脱敏（只留末 4 位）
     * @param reason       失败原因（STORE_NOT_FOUND / EMPLOYEE_NOT_FOUND / NOT_IN_STORE / PASSWORD_NOT_SET /
     *                     PASSWORD_WRONG / DEVICE_NOT_BOUND / RATE_LIMITED / STORE_CLOSED）；成功为空
     */
    public record LoginLogVO(long at, boolean success, String reason, String loginMethod, String storeNo,
                             String mchAccountNo, String deviceId, String clientIp) {}

    /** O2：登录记录，新的在前。按门店、登录方式、成败筛 */
    @GetMapping("/ops/login-logs")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public PageData<LoginLogVO> loginLogs(@RequestParam(required = false) @Size(max = 64) String storeNo,
                                          @RequestParam(required = false) @Pattern(regexp = "[A-Z_]{1,32}") String method,
                                          @RequestParam(required = false) Boolean success,
                                          @RequestParam(defaultValue = "1") long page,
                                          @RequestParam(defaultValue = "20") long size) {
        long p = Math.max(page, 1);
        long n = Math.min(Math.max(size, 1), 100);
        var where = new StringBuilder(" WHERE login_method IS NOT NULL");
        var args = new ArrayList<Object>();
        if (storeNo != null && !storeNo.isBlank()) {
            where.append(" AND store_no=?");
            args.add(storeNo);
        }
        if (method != null && !method.isBlank()) {
            where.append(" AND login_method=?");
            args.add(method);
        }
        if (success != null) {
            where.append(" AND success=?");
            args.add(success ? 1 : 0);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM mch_login_log" + where, Long.class, args.toArray());
        var pageArgs = new ArrayList<>(args);
        pageArgs.add(n);
        pageArgs.add((p - 1) * n);
        List<LoginLogVO> rows = jdbc.query("SELECT at, success, reason, login_method, store_no, mch_account_no,"
                        + " device_id, client_ip FROM mch_login_log" + where + " ORDER BY at DESC, id DESC LIMIT ? OFFSET ?",
                (rs, i) -> {
                    Timestamp at = rs.getTimestamp("at");
                    return new LoginLogVO(at == null ? 0 : at.getTime(), rs.getBoolean("success"), rs.getString("reason"),
                            rs.getString("login_method"), rs.getString("store_no"), mask(rs.getString("mch_account_no")),
                            rs.getString("device_id"), rs.getString("client_ip"));
                }, pageArgs.toArray());
        return PageData.of(rows, total == null ? 0 : total, p, n);
    }

    public record RevokeReq(@NotBlank @Size(max = 64) String deviceId, @NotBlank @Size(max = 200) String reason) {}

    /** O3：停用设备绑定 —— 改为解绑、清空门店与设备密钥，这台设备立刻不能再用门店代码登录；原因必填并留痕 */
    @PostMapping("/ops/device-bindings/revoke")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_BAN + "')")
    public void revoke(@RequestBody @Valid RevokeReq req) {
        var user = SecurityUtils.requireUser();
        if (!devices.revoke(user.tenantNo(), req.deviceId(), "OPS:" + user.userNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        audit.record("DEVICE_BINDING_REVOKE", req.deviceId(), req.reason(), true);
    }

    private static String mask(String accountNo) {
        if (accountNo == null || accountNo.length() <= 4) return accountNo;
        return "***" + accountNo.substring(accountNo.length() - 4);
    }
}
