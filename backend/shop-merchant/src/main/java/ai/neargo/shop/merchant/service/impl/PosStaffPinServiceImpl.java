package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import ai.neargo.shop.auth.PasswordHasher;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.service.PosStaffPinService;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PosStaffPinServiceImpl implements PosStaffPinService {
    private static final int MAX_FAILURES = 3;
    private static final long LOCK_MS = 300_000L;
    private static final String KEY = " WHERE tenant_no=? AND entity_no=? AND store_no=? AND subject_kind=? AND actor_no=?";
    private final JdbcTemplate db;
    private final PasswordHasher hasher;
    private final SecretKeySpec pepper;

    public PosStaffPinServiceImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate db, PasswordHasher hasher,
                              @Value("${shop.pos-pin.pepper:}") String configuredPepper) {
        this.db = db;
        this.hasher = hasher;
        if (configuredPepper.isBlank()) {
            this.pepper = null;
        } else {
            byte[] key = Base64.getDecoder().decode(configuredPepper.trim());
            if (key.length < 32) throw new IllegalArgumentException("shop.pos-pin.pepper needs at least 32 bytes");
            this.pepper = new SecretKeySpec(key, "HmacSHA256");
        }
    }

    private record Credential(String hash, int failures, long lockedUntil) {}

    @Override
    public Status status(Scope scope) {
        boolean enabled = enabled(scope);
        return new Status(pepper != null, enabled && pepper != null && configured(scope), enabled);
    }

    @Override
    public StorePins storePins(String tenant, String entity, String store) {
        boolean required = pepper != null && enabled(new Scope(tenant, entity, store, null, null));
        // 老板用手机号登录时 PIN 行记在 USR+userNo 下，员工账号登录时记在 MCH+mchAccountNo 下
        var accounts = db.queryForList("""
                SELECT DISTINCT a.mch_account_no FROM mch_account a JOIN mch_pos_staff_pin p
                  ON p.tenant_no=? AND p.entity_no=a.entity_no AND p.store_no=?
                 AND ((p.subject_kind='MCH' AND p.actor_no=a.mch_account_no)
                   OR (p.subject_kind='USR' AND p.actor_no=a.login_no))
                WHERE a.entity_no=? AND a.deleted=0
                """, String.class, tenant, store, entity);
        return new StorePins(required, java.util.Set.copyOf(accounts));
    }

    @Override
    public java.util.Map<String, OfflinePin> offlinePins(String tenant, String entity, String store) {
        // 与 storePins 同一套「老板记 USR+userNo、员工记 MCH+mchAccountNo」的对应
        var result = new java.util.HashMap<String, OfflinePin>();
        db.query("""
                SELECT a.mch_account_no, p.offline_hash, p.offline_salt, p.offline_iterations
                FROM mch_account a JOIN mch_pos_staff_pin p
                  ON p.tenant_no=? AND p.entity_no=a.entity_no AND p.store_no=?
                 AND ((p.subject_kind='MCH' AND p.actor_no=a.mch_account_no)
                   OR (p.subject_kind='USR' AND p.actor_no=a.login_no))
                WHERE a.entity_no=? AND a.deleted=0 AND p.offline_hash IS NOT NULL
                """, rs -> {
            result.putIfAbsent(rs.getString(1), new OfflinePin(rs.getString(2), rs.getString(3), rs.getInt(4)));
        }, tenant, store, entity);
        return java.util.Map.copyOf(result);
    }

    /**
     * 离线核验用的 PBKDF2-SHA256（06 号契约 §6.6 第 3 点）：每次设定新盐，≥31 万次。输入就是 PIN 的 UTF-8 字节，
     * 端上照同样参数算出 32 字节比对。<b>不带 pepper</b>——设备手里没有它；穷举风险见 TDD-POS统一登录与角色权限 S-5。
     */
    static OfflinePin offline(String pin) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        try {
            var spec = new javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt, OFFLINE_ITERATIONS, 256);
            byte[] hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return new OfflinePin(Base64.getEncoder().encodeToString(hash), Base64.getEncoder().encodeToString(salt),
                    OFFLINE_ITERATIONS);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("POS PIN offline hashing failed", e);
        }
    }

    static final int OFFLINE_ITERATIONS = 310_000;
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private boolean configured(Scope scope) {
        Integer count = db.queryForObject("SELECT COUNT(*) FROM mch_pos_staff_pin" + KEY, Integer.class, scopeArgs(scope));
        return count != null && count > 0;
    }

    @Override
    public boolean enabled(Scope scope) {
        // 主体级开关在主体行上（新库并掉了 mch_pos_staff_pin_policy）；NULL 视为未启用
        return db.queryForList("""
                SELECT pos_pin_enabled FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0
                """, Boolean.class, scope.tenant(), scope.entity()).stream().anyMatch(Boolean.TRUE::equals);
    }

    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    @Override
    public void setEnabled(Scope scope, boolean enabled) {
        if (enabled && pepper == null) throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
        int changed = db.update("""
                UPDATE mch_entity SET pos_pin_enabled=?, version=version+1
                WHERE tenant_no=? AND entity_no=? AND deleted=0
                """, enabled, scope.tenant(), scope.entity());
        if (changed != 1) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
    }

    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    @Override
    public Result save(Scope scope, String newPin, String currentPin) {
        // 开关关闭时照常保存（06 号契约 §6.9）：只是 verify 不放行、名册不下发
        if (pepper == null) return Result.of(Outcome.UNAVAILABLE);
        if (PosStaffPinService.weak(newPin)) return Result.of(Outcome.WEAK);
        var offline = offline(newPin);
        if (currentPin == null) {
            if (configured(scope)) return Result.of(Outcome.CURRENT_REQUIRED);
            try {
                db.update("""
                        INSERT INTO mch_pos_staff_pin(tenant_no,entity_no,store_no,subject_kind,actor_no,pin_hash,failed_count,
                                                      offline_hash,offline_salt,offline_iterations)
                        VALUES(?,?,?,?,?,?,0,?,?,?)
                        """, scope.tenant(), scope.entity(), scope.store(), scope.subjectKind(), scope.actor(),
                        hasher.encode(keyed(scope, newPin)), offline.hash(), offline.salt(), offline.iterations());
                return Result.of(Outcome.SAVED);
            } catch (DuplicateKeyException concurrentSetup) {
                return Result.of(Outcome.CURRENT_REQUIRED);
            }
        }
        Result attempt = check(scope, currentPin);
        if (attempt.outcome() != Outcome.MATCH) return attempt;
        db.update("UPDATE mch_pos_staff_pin SET pin_hash=?, offline_hash=?, offline_salt=?, offline_iterations=?" + KEY,
                hasher.encode(keyed(scope, newPin)), offline.hash(), offline.salt(), offline.iterations(),
                scope.tenant(), scope.entity(), scope.store(), scope.subjectKind(), scope.actor());
        return Result.of(Outcome.SAVED);
    }

    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    @Override
    public Result verify(Scope scope, String pin) {
        if (!enabled(scope)) return Result.of(Outcome.DISABLED);
        return pepper == null ? Result.of(Outcome.UNAVAILABLE) : check(scope, pin);
    }

    /** Called only after a scoped recovery grant has been consumed in the caller's transaction. */
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    @Override
    public Result reset(Scope scope, String newPin) {
        if (!enabled(scope)) return Result.of(Outcome.DISABLED);
        if (pepper == null) return Result.of(Outcome.UNAVAILABLE);
        if (PosStaffPinService.weak(newPin)) return Result.of(Outcome.WEAK);
        var offline = offline(newPin);
        int updated = db.update("""
                UPDATE mch_pos_staff_pin SET pin_hash=?, failed_count=0, locked_until_ms=NULL,
                       offline_hash=?, offline_salt=?, offline_iterations=?""" + KEY,
                hasher.encode(keyed(scope, newPin)), offline.hash(), offline.salt(), offline.iterations(),
                scope.tenant(), scope.entity(), scope.store(), scope.subjectKind(), scope.actor());
        return Result.of(updated == 1 ? Outcome.SAVED : Outcome.NOT_SET);
    }

    @Override
    public boolean matchesAccount(String tenant, String entity, String store, String mchAccountNo, String pin) {
        if (pepper == null) return false;
        var rows = db.queryForList("""
                SELECT p.subject_kind, p.actor_no, p.pin_hash FROM mch_pos_staff_pin p JOIN mch_account a
                  ON a.mch_account_no=? AND a.entity_no=p.entity_no AND a.deleted=0
                WHERE p.tenant_no=? AND p.entity_no=? AND p.store_no=?
                  AND ((p.subject_kind='MCH' AND p.actor_no=a.mch_account_no)
                    OR (p.subject_kind='USR' AND p.actor_no=a.login_no))
                """, mchAccountNo, tenant, entity, store);
        return rows.stream().anyMatch(r -> hasher.matches(
                keyed(new Scope(tenant, entity, store, (String) r.get("subject_kind"), (String) r.get("actor_no")), pin),
                (String) r.get("pin_hash")));
    }

    private Result check(Scope scope, String pin) {
        var rows = db.query("SELECT pin_hash,failed_count,locked_until_ms FROM mch_pos_staff_pin" + KEY + " FOR UPDATE",
                (rs, i) -> new Credential(rs.getString(1), rs.getInt(2), rs.getLong(3)), scopeArgs(scope));
        if (rows.isEmpty()) return Result.of(Outcome.NOT_SET);
        Credential row = rows.getFirst();
        long now = System.currentTimeMillis();
        if (row.lockedUntil() > now) return new Result(Outcome.LOCKED, null, row.lockedUntil());
        if (hasher.matches(keyed(scope, pin), row.hash())) {
            if (row.failures() != 0) writeAttempts(scope, 0, null);
            return Result.of(Outcome.MATCH);
        }
        int failures = (row.lockedUntil() == 0 ? row.failures() : 0) + 1;
        Long lockedUntil = failures >= MAX_FAILURES ? now + LOCK_MS : null;
        writeAttempts(scope, failures, lockedUntil);
        return lockedUntil != null ? new Result(Outcome.LOCKED, null, lockedUntil)
                : new Result(Outcome.WRONG, MAX_FAILURES - failures, null);
    }

    private void writeAttempts(Scope scope, int failures, Long lockedUntil) {
        db.update("UPDATE mch_pos_staff_pin SET failed_count=?, locked_until_ms=?" + KEY, failures, lockedUntil,
                scope.tenant(), scope.entity(), scope.store(), scope.subjectKind(), scope.actor());
    }

    private String keyed(Scope scope, String pin) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(pepper);
            String value = String.join(":", scope.tenant(), scope.entity(), scope.store(), scope.subjectKind(), scope.actor(), pin);
            return Base64.getEncoder().encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("POS PIN hashing failed", e);
        }
    }

    private static Object[] scopeArgs(Scope scope) {
        return new Object[]{scope.tenant(), scope.entity(), scope.store(), scope.subjectKind(), scope.actor()};
    }
}
