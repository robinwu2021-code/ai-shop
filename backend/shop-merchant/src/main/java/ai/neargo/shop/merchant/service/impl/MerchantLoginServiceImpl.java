package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.auth.PasswordHasher;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchLoginCredentialMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchLoginMapper;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** 见 {@link MerchantLoginService}。唯一键兜底并发：撞号由库拒绝，这里翻成 70105。 */
@Service
public class MerchantLoginServiceImpl implements MerchantLoginService {
    static final String TENANT = "MAIN";
    /** 商家登录人号前缀 */
    public static final String PREFIX = "MLG";

    private final MchLoginMapper logins;
    private final MchLoginCredentialMapper credentials;
    private final PasswordHasher hasher;

    public MerchantLoginServiceImpl(MchLoginMapper logins, MchLoginCredentialMapper credentials, PasswordHasher hasher) {
        this.logins = logins;
        this.credentials = credentials;
        this.hasher = hasher;
    }

    @Override
    public MchLogin createGlobal(String displayName, String credType, String credValue, String origin, String market) {
        MchLogin login = newLogin(null, displayName, origin, market == null || market.isBlank() ? null
                : market.trim().toUpperCase(java.util.Locale.ROOT));
        setContact(login.getLoginNo(), credType, credValue, true);
        return login;
    }

    @Override
    public MchLogin createForEntity(String entityNo, String displayName) {
        if (entityNo == null || entityNo.isBlank()) throw BizException.of(ErrorCode.BAD_REQUEST);
        return newLogin(entityNo, displayName, MchLogin.ORIGIN_STAFF, null);
    }

    private MchLogin newLogin(String entityNo, String displayName, String origin, String market) {
        MchLogin login = new MchLogin();
        login.setTenantNo(TENANT);
        login.setLoginNo(BizKey.next(PREFIX));
        login.setScopeEntityNo(entityNo);
        login.setDisplayName(displayName);
        login.setStatus(MchLogin.ACTIVE);
        login.setPwdChangeRequired(0);
        login.setOrigin(origin);
        login.setMarket(market);
        logins.insert(login);
        return login;
    }

    @Override
    public Optional<MchLogin> byNo(String loginNo) {
        if (loginNo == null) return Optional.empty();
        return Optional.ofNullable(logins.selectOne(Wrappers.<MchLogin>lambdaQuery()
                .eq(MchLogin::getLoginNo, loginNo).last("LIMIT 1")));
    }

    private MchLogin require(String loginNo) {
        return byNo(loginNo).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    @Override
    public Optional<MchLogin> findByCredential(String scopeKey, String credType, String value) {
        if (value == null || value.isBlank()) return Optional.empty();
        String normalized = MerchantLoginService.normalize(credType, value);
        var row = credentials.selectOne(Wrappers.<MchLoginCredential>lambdaQuery()
                .eq(MchLoginCredential::getTenantNo, TENANT).eq(MchLoginCredential::getScopeKey, scopeKey)
                .eq(MchLoginCredential::getCredType, credType).eq(MchLoginCredential::getCredValue, normalized)
                .last("LIMIT 1"));
        return row == null ? Optional.empty() : byNo(row.getLoginNo());
    }

    @Override
    public List<MchLogin> findVerified(String credType, String value) {
        return byValue(credType, value, true);
    }

    @Override
    public List<MchLogin> findInAnyScope(String credType, String value) {
        return byValue(credType, value, false);
    }

    private List<MchLogin> byValue(String credType, String value, boolean verifiedOnly) {
        if (value == null || value.isBlank()) return List.of();
        String normalized = MerchantLoginService.normalize(credType, value);
        var query = Wrappers.<MchLoginCredential>lambdaQuery()
                .eq(MchLoginCredential::getTenantNo, TENANT).eq(MchLoginCredential::getCredType, credType)
                .eq(MchLoginCredential::getCredValue, normalized);
        if (verifiedOnly) query.isNotNull(MchLoginCredential::getVerifiedAt);
        var loginNos = credentials.selectList(query).stream().map(MchLoginCredential::getLoginNo).toList();
        if (loginNos.isEmpty()) return List.of();
        return logins.selectList(Wrappers.<MchLogin>lambdaQuery().in(MchLogin::getLoginNo, loginNos)
                .eq(MchLogin::getStatus, MchLogin.ACTIVE).orderByAsc(MchLogin::getId));
    }

    @Override
    public Optional<MchLoginCredential> credentialOf(String loginNo, String credType) {
        if (loginNo == null) return Optional.empty();
        return Optional.ofNullable(credentials.selectOne(Wrappers.<MchLoginCredential>lambdaQuery()
                .eq(MchLoginCredential::getLoginNo, loginNo).eq(MchLoginCredential::getCredType, credType)
                .last("LIMIT 1")));
    }

    @Override
    public void verifyPassword(String loginNo, String rawPassword) {
        if (loginNo == null || rawPassword == null || rawPassword.isBlank())
            throw BizException.of(ErrorCode.PASSWORD_INVALID);
        if (!require(loginNo).usable()) throw BizException.of(ErrorCode.RISK_BLOCKED);
        var pwd = credentialOf(loginNo, MchLoginCredential.PASSWORD)
                .orElseThrow(() -> BizException.of(ErrorCode.PASSWORD_NOT_SET));
        if (!hasher.matches(rawPassword, pwd.getCredValue())) throw BizException.of(ErrorCode.PASSWORD_INVALID);
        if (hasher.needsUpgrade(pwd.getCredValue())) {
            pwd.setCredValue(hasher.encode(rawPassword));
            credentials.updateById(pwd);
        }
    }

    @Override
    public boolean isCurrentPassword(String loginNo, String rawPassword) {
        if (rawPassword == null) return false;
        return credentialOf(loginNo, MchLoginCredential.PASSWORD)
                .map(p -> hasher.matches(rawPassword, p.getCredValue())).orElse(false);
    }

    @Override
    public void setPassword(String loginNo, String rawPassword, String setBy, boolean mustChange,
                            LocalDateTime tempExpiresAt) {
        if (rawPassword == null || rawPassword.isBlank() || rawPassword.length() < PASSWORD_MIN
                || rawPassword.length() > PASSWORD_MAX) throw BizException.of(ErrorCode.BAD_REQUEST);
        MchLogin login = require(loginNo);
        String hash = hasher.encode(rawPassword);
        var existing = credentialOf(loginNo, MchLoginCredential.PASSWORD);
        if (existing.isPresent()) {
            existing.get().setCredValue(hash);
            existing.get().setVerifiedAt(LocalDateTime.now());
            credentials.updateById(existing.get());
        } else {
            credentials.insert(credential(login, MchLoginCredential.PASSWORD, hash, true));
        }
        logins.update(null, Wrappers.<MchLogin>lambdaUpdate().eq(MchLogin::getId, login.getId())
                .set(MchLogin::getPwdChangeRequired, mustChange ? 1 : 0)
                .set(MchLogin::getTempPwdExpiresAt, mustChange ? tempExpiresAt : null)
                .set(MchLogin::getPwdSetBy, setBy)
                .set(MchLogin::getPwdChangedAt, LocalDateTime.now()));
    }

    @Override
    public void setContact(String loginNo, String credType, String value, boolean verified) {
        if (!MchLoginCredential.PHONE.equals(credType) && !MchLoginCredential.EMAIL.equals(credType))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        MchLogin login = require(loginNo);
        var existing = credentialOf(loginNo, credType);
        if (value == null || value.isBlank()) {
            existing.ifPresent(c -> credentials.deleteById(c.getId()));
            return;
        }
        String normalized = MerchantLoginService.normalize(credType, value);
        String scope = scopeOf(login);
        var holder = credentials.selectOne(Wrappers.<MchLoginCredential>lambdaQuery()
                .eq(MchLoginCredential::getTenantNo, TENANT).eq(MchLoginCredential::getScopeKey, scope)
                .eq(MchLoginCredential::getCredType, credType).eq(MchLoginCredential::getCredValue, normalized)
                .last("LIMIT 1"));
        if (holder != null && !holder.getLoginNo().equals(loginNo)) throw BizException.of(ErrorCode.CONTACT_IN_USE);
        try {
            if (existing.isPresent()) {
                var row = existing.get();
                boolean same = normalized.equals(row.getCredValue());
                row.setCredValue(normalized);
                row.setScopeKey(scope);
                if (verified) row.setVerifiedAt(LocalDateTime.now());
                else if (!same) row.setVerifiedAt(null);
                credentials.update(row, Wrappers.<MchLoginCredential>lambdaUpdate()
                        .eq(MchLoginCredential::getId, row.getId())
                        .set(MchLoginCredential::getVerifiedAt, row.getVerifiedAt()));
            } else {
                credentials.insert(credential(login, credType, normalized, verified));
            }
        } catch (DuplicateKeyException taken) {
            throw BizException.of(ErrorCode.CONTACT_IN_USE);
        }
    }

    @Override
    public java.util.Map<String, View> views(java.util.Collection<String> loginNos) {
        var nos = loginNos.stream().filter(java.util.Objects::nonNull).distinct().toList();
        if (nos.isEmpty()) return java.util.Map.of();
        var creds = credentials.selectList(Wrappers.<MchLoginCredential>lambdaQuery()
                .in(MchLoginCredential::getLoginNo, nos)).stream()
                .collect(java.util.stream.Collectors.groupingBy(MchLoginCredential::getLoginNo));
        var out = new java.util.LinkedHashMap<String, View>();
        for (MchLogin l : logins.selectList(Wrappers.<MchLogin>lambdaQuery().in(MchLogin::getLoginNo, nos))) {
            var mine = creds.getOrDefault(l.getLoginNo(), List.of());
            var phone = mine.stream().filter(c -> MchLoginCredential.PHONE.equals(c.getCredType())).findFirst();
            var email = mine.stream().filter(c -> MchLoginCredential.EMAIL.equals(c.getCredType())).findFirst();
            boolean pwd = mine.stream().anyMatch(c -> MchLoginCredential.PASSWORD.equals(c.getCredType()));
            out.put(l.getLoginNo(), new View(l.getLoginNo(), l.getStatus(),
                    phone.map(MchLoginCredential::getCredValue).orElse(null), phone.map(MchLoginCredential::verified).orElse(false),
                    email.map(MchLoginCredential::getCredValue).orElse(null), email.map(MchLoginCredential::verified).orElse(false),
                    pwd, l.mustChangePassword()));
        }
        return out;
    }

    @Override
    public void touchLogin(String loginNo) {
        logins.update(null, Wrappers.<MchLogin>lambdaUpdate().eq(MchLogin::getLoginNo, loginNo)
                .set(MchLogin::getLastLoginAt, LocalDateTime.now()));
    }

    @Override
    public void setStatus(String loginNo, String status) {
        if (!MchLogin.ACTIVE.equals(status) && !MchLogin.DISABLED.equals(status))
            throw BizException.of(ErrorCode.BAD_REQUEST);
        logins.update(null, Wrappers.<MchLogin>lambdaUpdate().eq(MchLogin::getLoginNo, loginNo)
                .set(MchLogin::getStatus, status));
    }

    private static String scopeOf(MchLogin login) {
        return login.global() ? MchLoginCredential.GLOBAL : login.getScopeEntityNo();
    }

    private static MchLoginCredential credential(MchLogin login, String type, String value, boolean verified) {
        var row = new MchLoginCredential();
        row.setTenantNo(TENANT);
        row.setLoginNo(login.getLoginNo());
        row.setScopeKey(scopeOf(login));
        row.setCredType(type);
        row.setCredValue(value);
        row.setVerifiedAt(verified ? LocalDateTime.now() : null);
        return row;
    }
}
