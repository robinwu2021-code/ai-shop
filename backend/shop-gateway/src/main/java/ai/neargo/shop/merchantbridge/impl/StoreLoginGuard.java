package ai.neargo.shop.merchantbridge.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.common.ratelimit.RateRule;
import ai.neargo.shop.message.MessageService;
import ai.neargo.shop.message.entity.MsgMessage;
import ai.neargo.shop.user.service.AuthService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 门店代码登录的护栏（19 号方案 §5.1、§5.4、§5.5）：四个限流键、门店告警与老板登录通知、登录日志。
 *
 * <p><b>只计失败</b>：请求进来先 {@link RateLimiter#peek} 看是否已满，失败才 {@code tryAcquire} 记一次；
 * 成功只清「人」的那个键（与手机号密码登录同一口径），门店、IP、设备三个键不因一次成功清零 —— 那三个防的是撞库，
 * 一次撞对不该把之前的失败抹掉。
 */
@Component
public class StoreLoginGuard {

    private static final Logger log = LoggerFactory.getLogger(StoreLoginGuard.class);

    static final RateRule STORE_RULE = new RateRule("pwd-store", Duration.ofMinutes(15), 50);
    static final RateRule IP_RULE = new RateRule("pwd-ip", Duration.ofMinutes(15), 30);
    static final RateRule DEVICE_RULE = new RateRule("pwd-dev", Duration.ofMinutes(15), 20);
    static final String METHOD = "STORE_EMPLOYEE";

    private final RateLimiter limiter;
    private final JdbcTemplate jdbc;
    private final ObjectProvider<MessageService> messages;

    public StoreLoginGuard(RateLimiter limiter,
                           @Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc,
                           ObjectProvider<MessageService> messages) {
        this.limiter = limiter;
        this.jdbc = jdbc;
        this.messages = messages;
    }

    /** 一次门店代码登录尝试：随流程推进逐项填上，失败与成功都按它记 */
    static final class Attempt {
        final String storeCode;
        final String employeeCode;
        final String deviceId;
        final String ip;
        String storeNo;
        String entityNo;
        String accountNo;
        /** 人的限流键：认出了人按人（与手机号登录共用），没认出按「主体 + 编号」 */
        String personKey;

        Attempt(String storeCode, String employeeCode, String deviceId, String ip) {
            this.storeCode = storeCode;
            this.employeeCode = employeeCode;
            this.deviceId = deviceId;
            this.ip = ip;
        }

        void person(String userNo) {
            personKey = AuthService.USER_PASSWORD_KEY + userNo;
        }

        void unknownPerson() {
            personKey = "pwd:login:emp:" + entityNo + ":" + employeeCode;
        }
    }

    /** 已认出的几个键里任一已满 → 10429 */
    void requireOpen(Attempt a) {
        if (denied(a.ip == null ? null : "pwd:ip:" + a.ip, IP_RULE)
                || denied(a.deviceId == null ? null : "pwd:dev:" + a.deviceId, DEVICE_RULE)
                || denied(a.storeNo == null ? null : "pwd:store:" + a.storeNo, STORE_RULE)
                || denied(a.personKey, AuthService.USER_PASSWORD_RULE)) {
            throw BizException.of(ErrorCode.TOO_MANY_REQUESTS);
        }
    }

    private boolean denied(String key, RateRule rule) {
        return key != null && !limiter.peek(key, rule).allowed();
    }

    /**
     * 记一次失败：IP 与设备两个键总是计。{@code countTarget} 为真时再计门店与人 —— 方案 §4.2 第 2、4、5、6 步
     * （门店代码、编号、归属、密码）才是在撞这家店、这个人；设备没绑这家店、门店代码不存在不算。
     * 门店键刚满时给老板发站内通知（同一个 15 分钟窗口只发一次）。
     */
    void failed(Attempt a, String reason, boolean countTarget) {
        if (a.ip != null) limiter.tryAcquire("pwd:ip:" + a.ip, IP_RULE);
        if (a.deviceId != null) limiter.tryAcquire("pwd:dev:" + a.deviceId, DEVICE_RULE);
        if (countTarget && a.personKey != null) limiter.tryAcquire(a.personKey, AuthService.USER_PASSWORD_RULE);
        if (countTarget && a.storeNo != null) {
            String key = "pwd:store:" + a.storeNo;
            limiter.tryAcquire(key, STORE_RULE);
            if (!limiter.peek(key, STORE_RULE).allowed()) notifyStoreLocked(a);
        }
        audit(a, false, reason);
    }

    void rateLimited(Attempt a) {
        audit(a, false, "RATE_LIMITED");
    }

    void succeeded(Attempt a, String userNo, boolean owner) {
        if (a.personKey != null) limiter.reset(a.personKey);
        audit(a, true, null);
        if (owner) notifyOwnerLogin(a, userNo);
    }

    private void audit(Attempt a, boolean success, String reason) {
        try {
            jdbc.update("INSERT INTO mch_login_log(at, event, user_no, success, reason, client_ip, user_agent,"
                            + " login_method, store_no, mch_account_no, device_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                    Timestamp.from(Instant.now()), success ? "LOGIN" : "LOGIN_FAILED",
                    // 失败那一侧记登录名（门店代码:员工编号），与其它登录方式「失败记谁在试」同一口径
                    success ? a.accountNo : cut(a.storeCode + ":" + a.employeeCode, 32), success ? 1 : 0, reason,
                    cut(a.ip, 64), cut(userAgent(), 255), METHOD, a.storeNo, a.accountNo, cut(a.deviceId, 64));
        } catch (RuntimeException e) {
            // 审计可以丢，登录结果不能因为它变（LoginAuditor 同一原则）
            log.warn("[store-login] 登录日志没写进去：{}", e.toString());
        }
    }

    private void notifyStoreLocked(Attempt a) {
        long window = Instant.now().getEpochSecond() / STORE_RULE.window().toSeconds();
        push(ownerOf(a.entityNo), "門店代碼登入失敗次數過多",
                "門店代碼 " + a.storeCode + " 15 分鐘內登入失敗已達 " + STORE_RULE.limit() + " 次，門店代碼登入暫停 15 分鐘。",
                "STORE_LOGIN_LOCKED:" + a.storeNo + ":" + window, a);
    }

    private void notifyOwnerLogin(Attempt a, String ownerUserNo) {
        push(ownerUserNo, "老闆帳號以門店代碼登入",
                "門店代碼 " + a.storeCode + " 以員工編號 " + a.employeeCode + " 登入成功，裝置 " + a.deviceId
                        + "。如非本人操作，請立即修改密碼。",
                "STORE_LOGIN_OWNER:" + a.storeNo + ":" + Instant.now().toEpochMilli(), a);
    }

    private void push(String userNo, String title, String body, String dedupKey, Attempt a) {
        MessageService service = messages.getIfAvailable();
        if (service == null || userNo == null) return;
        try {
            service.pushTo(MsgMessage.RECEIVER_STAFF, userNo, MessageService.SYSTEM, title, body, null, dedupKey,
                    new MessageService.BizRef("STORE_LOGIN", a.storeNo, a.storeNo, a.entityNo));
        } catch (RuntimeException e) {
            log.warn("[store-login] 给老板的站内通知没发出去：{}", e.toString());
        }
    }

    private String ownerOf(String entityNo) {
        if (entityNo == null) return null;
        var rows = jdbc.queryForList("SELECT user_no FROM mch_account WHERE entity_no=? AND is_owner=1"
                + " AND status='ACTIVE' AND deleted=0 ORDER BY id LIMIT 1", String.class, entityNo);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static String userAgent() {
        var meta = ai.neargo.shop.auth.RequestMetaContext.current();
        return meta == null ? null : meta.userAgent();
    }

    static String clientIp() {
        var meta = ai.neargo.shop.auth.RequestMetaContext.current();
        return meta == null ? null : meta.ip();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
