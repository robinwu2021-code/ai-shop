package ai.neargo.shop.merchantbridge.impl;

import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizIdentityResolver;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.common.ratelimit.RateLimiter;
import ai.neargo.shop.common.ratelimit.RateRule;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.PosStaffPinService;
import ai.neargo.shop.user.service.EmailOtpService;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.merchant.ManagerGrantPort.Approval;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 店长授权单（06 号契约 §6.1、§6.6、§6.9，TDD-POS统一登录与角色权限 S-4）。
 *
 * <p>店员在收银机上要做自己没权限的事，店长当场输密码或 PIN；本服务验店长、看店长在这家店有没有那个权限，
 * 签一张 5 分钟有效、只能用一次的授权单。退款等端点凭 grantNo 经 {@link ManagerGrantPort} 核销（实现在 {@code merchantbridge.port}）。
 *
 * <p><b>失败计数与 PIN 表的锁定分开</b>（§6.6 第 4 点）：按「主体 + 方式 + 店长凭证」计，
 * 不论密码还是 PIN，连错 5 次锁 15 分钟（70104）；成功一次清零。PIN 只比对哈希，不动 {@code mch_pos_staff_pin} 的计数。
 */
@Service
public class ManagerGrantService {

    static final Duration TTL = Duration.ofMinutes(5);
    static final RateRule TRIES = new RateRule("manager-grant", Duration.ofMinutes(15), 5);

    public enum Method { PASSWORD, PIN }

    /** {@code orderNo}、{@code amountMinor}：打折时绑定的单号与批准的减额，要么都有、要么都空 */
    public record Issue(String tenantNo, String merchantNo, String storeNo, LoginUser caller, String perm,
                        String requesterNo, Method method, String principal, String credential, String orderNo,
                        Long amountMinor) {}

    public record Issued(String grantNo, String approverNo, String approverName, String perm, Instant expiresAt) {}

    public record Offline(String tenantNo, String merchantNo, String storeNo, LoginUser caller, String grantLocalId,
                          String perm, String requesterNo, String approverNo, Instant at, String orderNo) {}

    /** @param approverHadPerm 店长此刻是否仍有该权限；false 只记稽核，不回错（离线那一刻的事已经发生） */
    public record Recorded(String grantNo, boolean approverHadPerm) {}

    private final JdbcTemplate db;
    private final MerchantCredentialVerifier verifier;
    private final MerchantStaffService staff;
    private final BizIdentityResolver identities;
    private final PosStaffPinService pins;
    private final RateLimiter limiter;
    private final Clock clock;

    public ManagerGrantService(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate db,
                               MerchantCredentialVerifier verifier, MerchantStaffService staff, BizIdentityResolver identities,
                               PosStaffPinService pins, RateLimiter limiter, ObjectProvider<Clock> clock) {
        this.db = db;
        this.verifier = verifier;
        this.staff = staff;
        this.identities = identities;
        this.pins = pins;
        this.limiter = limiter;
        this.clock = clock.getIfAvailable(Clock::systemUTC);
    }

    public Issued issue(Issue r) {
        requireGrantable(r.perm());
        requireSelf(r.merchantNo(), r.caller(), r.requesterNo());
        if (r.method() == Method.PIN && !pins.enabled(new PosStaffPinService.Scope(r.tenantNo(), r.merchantNo(), null, null, null))) {
            throw denied("PIN_DISABLED");
        }
        String principal = r.method() == Method.PASSWORD ? normalize(r.principal()) : r.principal().trim();
        String tries = "mgrant:" + r.tenantNo() + ":" + r.merchantNo() + ":" + r.method() + ":" + principal;
        var decision = limiter.tryAcquire(tries, TRIES);
        if (!decision.allowed()) {
            throw new BizDetailedException(ErrorCode.MANAGER_GRANT_LOCKED,
                    Map.of("reason", "LOCKED", "retryAfterSeconds", Math.max(1, decision.retryAfter().toSeconds())));
        }
        String approver = r.method() == Method.PASSWORD
                ? passwordApprover(r.merchantNo(), principal, r.credential())
                : pinApprover(r, principal);
        limiter.reset(tries);
        requireOther(approver, r.requesterNo());
        if (!can(approver, r.merchantNo(), r.storeNo(), r.perm())) throw denied("NO_PERM");
        long now = clock.millis();
        long expires = now + TTL.toMillis();
        String grantNo = newGrantNo();
        db.update("""
                INSERT INTO mch_manager_grant(tenant_no,grant_no,entity_no,store_no,perm,requester_no,approver_no,method,
                                              order_no,amount_minor,approved_at_ms,expires_at_ms)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?)
                """, r.tenantNo(), grantNo, r.merchantNo(), r.storeNo(), r.perm(), r.requesterNo(), approver,
                r.method().name(), r.orderNo(), r.amountMinor(), now, expires);
        return new Issued(grantNo, approver, staff.displayNameOf(approver), r.perm(), Instant.ofEpochMilli(expires));
    }

    /**
     * 离线授权补报：按「主体 + 申请人 + 设备授权号」防重，重复补报回同一张单。
     *
     * <p>申请人只能是补报这一刻登录的本人。批准人是设备自报的 —— 店长的 PIN 在设备上对名册里的哈希核验，服务端拿不到那次输入；
     * 能核对的是：不是申请人本人、是本店成员、在本店有名册会下发的离线核验资料（没有它的人在设备上过不了离线 PIN）。
     * 店长此刻没有该权限照旧只记不拒（离线到补报之间权限可能被收回）。
     */
    public Recorded recordOffline(Offline r) {
        requireGrantable(r.perm());
        requireSelf(r.merchantNo(), r.caller(), r.requesterNo());
        requireOther(r.approverNo(), r.requesterNo());
        boolean hadPerm = can(r.approverNo(), r.merchantNo(), r.storeNo(), r.perm());
        if (!hadPerm && !memberOfStore(r.approverNo(), r.merchantNo(), r.storeNo())) throw denied("APPROVER_UNKNOWN");
        if (!pins.offlinePins(r.tenantNo(), r.merchantNo(), r.storeNo()).containsKey(r.approverNo())) {
            throw denied("APPROVER_NO_OFFLINE_PIN");
        }
        long at = r.at().toEpochMilli();
        String grantNo = newGrantNo();
        try {
            db.update("""
                    INSERT INTO mch_manager_grant(tenant_no,grant_no,entity_no,store_no,perm,requester_no,approver_no,method,
                                                  grant_local_id,order_no,approver_had_perm,approved_at_ms,expires_at_ms,
                                                  consumed_at_ms,consumed_by)
                    VALUES(?,?,?,?,?,?,?,'OFFLINE',?,?,?,?,?,?,?)
                    """, r.tenantNo(), grantNo, r.merchantNo(), r.storeNo(), r.perm(), r.requesterNo(), r.approverNo(),
                    r.grantLocalId(), r.orderNo(), hadPerm ? 1 : 0, at, at, clock.millis(), r.orderNo());
            return new Recorded(grantNo, hadPerm);
        } catch (DuplicateKeyException replay) {
            return db.queryForObject("""
                    SELECT grant_no, approver_had_perm FROM mch_manager_grant
                    WHERE tenant_no=? AND entity_no=? AND requester_no=? AND grant_local_id=?
                    """, (rs, i) -> new Recorded(rs.getString(1), rs.getInt(2) == 1),
                    r.tenantNo(), r.merchantNo(), r.requesterNo(), r.grantLocalId());
        }
    }

    /** 22 号 D1：MGA 由统一号码工具发号（前缀 + yyMMdd + 6 位）；没有这个 bean 的装配（单测）退回 BizKey 随机号 */
    private SequenceNumbers sequences;

    @Autowired(required = false)
    public void setSequenceNumbers(SequenceNumbers sequences) {
        this.sequences = sequences;
    }

    private String newGrantNo() {
        if (sequences == null) return BizKey.next(BizKey.MANAGER_APPROVAL);
        return sequences.next(BizNumber.MANAGER_GRANT, no -> {
            Integer n = db.queryForObject("SELECT COUNT(*) FROM mch_manager_grant WHERE grant_no=?", Integer.class, no);
            return n != null && n > 0;
        });
    }

    /** 绑了单号与减额的只能走 {@link #consumeFor}：打折批的授权不能拿去退款、赠菜 */
    public Approval consume(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
                            String usedBy) {
        var row = matching(merchantNo, storeNo, grantNo, perm, requesterNo);
        if (row.get("amount_minor") != null) throw invalid("MISMATCH");
        return spend(grantNo, usedBy, row);
    }

    /**
     * 打折用：单号相同、减得不比批的多才核销；对不上不算用掉。
     * 同一业务号重试也先比单号与减额，再认「就是它自己用掉的」。
     */
    public Approval consumeFor(String merchantNo, String storeNo, String grantNo, String perm, String requesterNo,
                               String usedBy, String orderNo, long amountMinor) {
        var row = matching(merchantNo, storeNo, grantNo, perm, requesterNo);
        if (row.get("amount_minor") == null) throw invalid("UNBOUND");
        if (!orderNo.equals(row.get("order_no"))) throw invalid("ORDER_MISMATCH");
        if (amountMinor > ((Number) row.get("amount_minor")).longValue()) throw invalid("AMOUNT_EXCEEDED");
        return spend(grantNo, usedBy, row);
    }

    /** 主体、门店、权限、申请人都对得上的授权单；离线补报的不能核销。这些签发后不再变，先查再用没有空档 */
    private Map<String, Object> matching(String merchantNo, String storeNo, String grantNo, String perm,
                                         String requesterNo) {
        List<Map<String, Object>> rows = db.queryForList("""
                SELECT entity_no, store_no, perm, requester_no, approver_no, method, order_no, amount_minor
                FROM mch_manager_grant WHERE grant_no=?
                """, grantNo);
        if (rows.isEmpty()) throw invalid("NOT_FOUND");
        var row = rows.getFirst();
        if (!merchantNo.equals(row.get("entity_no")) || !storeNo.equals(row.get("store_no"))
                || !perm.equals(row.get("perm")) || !requesterNo.equals(row.get("requester_no"))
                || "OFFLINE".equals(row.get("method"))) {
            throw invalid("MISMATCH");
        }
        return row;
    }

    /** 没用过、没过期才用得掉，由这条 UPDATE 的行锁保证只成一个 */
    private Approval spend(String grantNo, String usedBy, Map<String, Object> grant) {
        long now = clock.millis();
        var approval = new Approval(grantNo, (String) grant.get("approver_no"));
        if (db.update("""
                UPDATE mch_manager_grant SET consumed_at_ms=?, consumed_by=?
                WHERE grant_no=? AND consumed_at_ms IS NULL AND expires_at_ms>?
                """, now, usedBy, grantNo, now) == 1) return approval;
        // 带锁读：调用方在事务里时，普通读看到的还是别人用掉以前的样子
        var spent = db.queryForMap("SELECT consumed_at_ms, consumed_by FROM mch_manager_grant WHERE grant_no=? FOR UPDATE",
                grantNo);
        if (spent.get("consumed_at_ms") == null) throw invalid("EXPIRED");
        // 同一业务号重试（如储值退款同一单重发）：已被它自己核销过的授权单仍放行，不再改核销时间
        if (usedBy != null && usedBy.equals(spent.get("consumed_by"))) return approval;
        throw invalid("USED");
    }

    private EmployeeCodeAccounts employeeCodes;

    /** 员工编号授权（19 号方案 §4.4）；setter 注入，手工构造本类的测试可以没有 */
    @Autowired(required = false)
    void setEmployeeCodes(EmployeeCodeAccounts employeeCodes) {
        this.employeeCodes = employeeCodes;
    }

    private String passwordApprover(String merchantNo, String principal, String password) {
        if (employeeCodes != null && principal.matches("[0-9]{4,8}")) {
            // 4–8 位纯数字是员工编号：在当前主体内找人（含老板 1001），按人核对密码
            var row = employeeCodes.find(merchantNo, principal, false);
            String person = row == null ? null : employeeCodes.personOf(row);
            if (person == null) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            try {
                verifier.verifyPasswordOf(person, password);
            } catch (BizException wrong) {
                if (wrong.errorCode() == ErrorCode.PASSWORD_NOT_SET) throw BizException.of(ErrorCode.PASSWORD_INVALID);
                throw wrong;
            }
            return row.getMchAccountNo();
        }
        MerchantCredentialVerifier.Verified verified;
        try {
            verified = ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() -> verifier.passwordInEntity(merchantNo, principal, password));
        } catch (BizException wrong) {
            if (wrong.errorCode() == ErrorCode.PASSWORD_NOT_SET) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            throw wrong;
        }
        String account = staff.accountOfLogin(merchantNo, verified.loginNo(), principal);
        // 密码对、但不是本主体的人：对申请人来说与「没权限」一样
        if (account == null) throw denied("NO_PERM");
        return account;
    }

    private String pinApprover(Issue r, String approverNo) {
        if (!pins.matchesAccount(r.tenantNo(), r.merchantNo(), r.storeNo(), approverNo, r.credential())) {
            throw BizException.of(ErrorCode.PASSWORD_INVALID);
        }
        return approverNo;
    }

    private boolean can(String accountNo, String merchantNo, String storeNo, String perm) {
        var ctx = identities.resolveStrict(asAccount(accountNo), storeNo);
        return merchantNo.equals(ctx.merchantNo()) && ctx.can(perm);
    }

    private boolean memberOfStore(String accountNo, String merchantNo, String storeNo) {
        var ctx = identities.resolveStrict(asAccount(accountNo), storeNo);
        return merchantNo.equals(ctx.merchantNo());
    }

    private static LoginUser asAccount(String accountNo) {
        return new LoginUser(Realm.MERCHANT, SubjectKind.MCH, accountNo, null, List.of(), List.of(), null, null);
    }

    /** 申请人必须是调用者本人（S-4 细则）；在线签发与离线补报同一条 */
    private void requireSelf(String merchantNo, LoginUser caller, String requesterNo) {
        String self = staff.operatorOf(merchantNo, caller).staffNo();
        if (self == null || !self.equals(requesterNo)) throw denied("REQUESTER_MISMATCH");
    }

    private static void requireOther(String approverNo, String requesterNo) {
        if (approverNo.equals(requesterNo)) {
            throw new BizDetailedException(ErrorCode.PAY_APPROVAL_SAME_PERSON, Map.of("reason", "SAME_PERSON"));
        }
    }

    private static void requireGrantable(String perm) {
        if (!BizPerms.selectableCodes().contains(perm)) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static String normalize(String principal) {
        String p = principal == null ? "" : principal.trim();
        return p.contains("@") ? EmailOtpService.normalize(p) : p;
    }

    private static BizException denied(String reason) {
        return new BizDetailedException(ErrorCode.BIZ_ROLE_FORBIDDEN, Map.of("reason", reason));
    }

    private static BizException invalid(String reason) {
        return new BizDetailedException(ErrorCode.MANAGER_GRANT_INVALID, Map.of("reason", reason));
    }
}
