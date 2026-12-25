package ai.neargo.shop.merchantbridge.impl;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.common.config.ModuleDataSources;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.auth.store.TokenHash;
import ai.neargo.shop.auth.*;
import ai.neargo.shop.auth.store.DbTokenStore;
import ai.neargo.shop.common.*;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.service.LoginIdentityService;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.user.service.LoginTicketService;
import ai.neargo.shop.user.service.VerifiedPrincipal;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 商家端登录选身份（TDD-商家端独立登录与员工帐号 W3）：登录人与凭证只在 {@code mch_login*}，不读写会员表。
 *
 * <p>票据里的 principal（沿用 {@link VerifiedPrincipal} 这个值类型，其 {@code userNo} 存商家登录人号）：
 * <ul>
 *   <li>{@code ACCOUNT} —— 已证明持有该全局登录人（手机 / Email + 密码，或已登录的老板会话）；列老板身份，
 *       再加该老板已验证号码对应的各主体员工身份</li>
 *   <li>{@code PHONE} / {@code EMAIL} —— 验证码证明持有这个号码；列该号码的全局登录人（老板）与已验证的员工登录人，
 *       没有老板身份时可开新店（{@code NEW_OWNER}）</li>
 *   <li>{@link #STORE_EMPLOYEE} / {@code EMP_CODE} —— 门店代码（或旧的主体号）＋员工编号＋密码；只列认出的那一个</li>
 * </ul>
 * 员工号码只在本主体唯一，所以员工不能用手机 / Email＋密码登录（只找全局登录人）。
 */
@Service
public class LoginIdentityServiceImpl implements LoginIdentityService {
    private static final String EMPLOYEE_CODE = "EMP_CODE";
    private static final String ACCOUNT = "ACCOUNT";
    /** 门店代码登录的票据凭证：值是「门店号:员工编号」，userNo 是核过密码的那个登录人（19 号方案 §4.2） */
    static final String STORE_EMPLOYEE = "STORE_EMP";

    /** 注册地区清单（setter 注入：手工装配的测试不必传，按缺省配置算） */
    private ai.neargo.shop.merchantbridge.MerchantSignupMarkets signupMarkets;

    @Autowired(required = false)
    public void setSignupMarkets(ai.neargo.shop.merchantbridge.MerchantSignupMarkets signupMarkets) {
        this.signupMarkets = signupMarkets;
    }

    private final MerchantCredentialVerifier verifier;
    private final MerchantLoginService logins;
    private final LoginTicketService tickets;
    private final TokenStore tokens;
    private final TokenStore merchantTokens;
    private final LoginAuditor auditor;
    private final MchAccountMapper accounts;
    private final MchEntityMapper entities;
    private final MchStoreMapper stores;
    private final ai.neargo.shop.merchant.service.impl.StoreRoleGrants roles;
    private final MessageSource messages;
    private ai.neargo.shop.merchant.service.DeviceBindingService devices;
    private StoreLoginGuard guard;
    private EmployeeCodeAccounts codes;

    /** 门店代码登录用；setter 注入，手工构造本类的测试不必跟着改 */
    @Autowired(required = false)
    void setStoreLogin(ai.neargo.shop.merchant.service.DeviceBindingService devices, StoreLoginGuard guard,
                       EmployeeCodeAccounts codes) {
        this.devices = devices;
        this.guard = guard;
        this.codes = codes;
    }

    /** 临时密码过期判断（19 号方案 §15.4）；没有时不判过期 */
    private ai.neargo.shop.merchant.service.impl.TempPasswords tempPasswords;

    @Autowired(required = false)
    void setTempPasswords(ai.neargo.shop.merchant.service.impl.TempPasswords tempPasswords) {
        this.tempPasswords = tempPasswords;
    }

    public LoginIdentityServiceImpl(MerchantCredentialVerifier verifier, MerchantLoginService logins,
            LoginTicketService tickets, TokenStore tokens, LoginAuditor auditor, MchAccountMapper accounts,
            MchEntityMapper entities, MchStoreMapper stores,
            ai.neargo.shop.merchant.service.impl.StoreRoleGrants roles, MessageSource messages) {
        this.verifier = verifier; this.logins = logins; this.tickets = tickets; this.tokens = tokens;
        this.auditor = auditor;
        this.merchantTokens = tokens instanceof TokenStores pools ? pools.of(Realm.MERCHANT) : tokens;
        this.accounts = accounts; this.entities = entities; this.stores = stores; this.roles = roles;
        this.messages = messages;
    }

    /**
     * 平台共享岗位（{@code SYS_} 开头）取岗位名。共享店长与旧码同一个词：旧版 Pocket 按这段文字认人，
     * 「店長」在它那边是老板；商家自建的岗位可能就叫这个名字，仍给角色码。
     */
    private String label(String code, java.util.Map<String, String> names, Locale locale) {
        return switch (code) {
            case "OWNER" -> messages.getMessage("auth.identity.role.owner", null, code, locale);
            case "MANAGER", "SYS_MANAGER" -> messages.getMessage("auth.identity.role.manager", null, code, locale);
            case "CLERK" -> messages.getMessage("auth.identity.role.clerk", null, code, locale);
            case "PICKER" -> messages.getMessage("auth.identity.role.picker", null, code, locale);
            case "COURIER" -> messages.getMessage("auth.identity.role.courier", null, code, locale);
            case "CS" -> messages.getMessage("auth.identity.role.cs", null, code, locale);
            default -> code.startsWith("SYS_") ? names.getOrDefault(code, code) : code;
        };
    }

    @Override
    public void verifyPassword(LoginUser user, String password) {
        if (user == null || user.realm() != Realm.MERCHANT) throw BizException.of(ErrorCode.FORBIDDEN);
        DataScopeContext.executeWithoutScope(() -> {
            String loginNo;
            if (user.subjectKind() == SubjectKind.MCH) {
                var row = activeAccount(user.userNo(), false);
                if (row == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
                loginNo = row.getLoginNo();
            } else {
                loginNo = user.userNo();
            }
            if (loginNo == null) throw BizException.of(ErrorCode.PASSWORD_NOT_SET);
            // 连错计数与 10429 与密码登录共用（按人）
            verifier.verifyPasswordOf(loginNo, password);
            return null;
        });
    }

    private MchAccount activeAccount(String mchAccountNo, boolean lock) {
        return accounts.selectOne(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getMchAccountNo, mchAccountNo)
                .eq(MchAccount::getStatus, MchAccount.ACTIVE).last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
    }

    /** 可用的全局登录人（老板）；不是、停用或不存在都抛 —— 票据签发后被停用也在这里挡 */
    private MchLogin requireGlobal(String loginNo) {
        var login = logins.byNo(loginNo).filter(MchLogin::global)
                .orElseThrow(() -> BizException.of(ErrorCode.TOKEN_EXPIRED));
        if (!login.usable()) throw BizException.of(ErrorCode.RISK_BLOCKED);
        return login;
    }

    private Identity owner(List<MchAccount> memberships, Locale locale) {
        var entityNos = memberships.stream().map(MchAccount::getEntityNo).distinct().toList();
        String first = entityNos.isEmpty() ? "" : entityNos.getFirst();
        MchEntity entity = first.isEmpty() ? null : entities.selectOne(Wrappers.<MchEntity>lambdaQuery()
                .eq(MchEntity::getEntityNo, first).last("LIMIT 1"));
        int count = entityNos.isEmpty() ? 0 : Math.toIntExact(stores.selectCount(Wrappers.<MchStore>lambdaQuery()
                .in(MchStore::getEntityNo, entityNos)));
        return new Identity("OWNER", "OWNER", first, entityNos.size() == 1 && entity != null ? entity.getName() : null,
                entityNos.size(), label("OWNER", java.util.Map.of(), locale), List.of("OWNER"), count,
                entity == null ? null : entity.getManagementNo(),
                !memberships.isEmpty() && Boolean.TRUE.equals(memberships.getFirst().getIsPrimary()));
    }

    private Identity staff(MchAccount row, Locale locale) {
        var entity = entities.selectOne(Wrappers.<MchEntity>lambdaQuery().eq(MchEntity::getEntityNo, row.getEntityNo()).last("LIMIT 1"));
        var grants = roles.ofAccounts(java.util.List.of(row.getMchAccountNo()));
        List<String> codes = grants.stream().map(ai.neargo.shop.merchant.service.impl.StoreRoleGrants.StoreRole::role).distinct().sorted().toList();
        var names = roles.localNames(row.getEntityNo(), codes);
        return new Identity("STAFF-" + row.getMchAccountNo(), "STAFF", row.getEntityNo(),
                entity == null ? null : entity.getName(), 1,
                String.join("、", codes.stream().map(c -> label(c, names, locale)).toList()), codes,
                (int) grants.stream().map(ai.neargo.shop.merchant.service.impl.StoreRoleGrants.StoreRole::storeNo).distinct().count(),
                entity == null ? null : entity.getManagementNo(), Boolean.TRUE.equals(row.getIsPrimary()));
    }

    /** 恰好一个默认身分：第一个带默认标的；都没有时列表第一个（09-API设计 §1） */
    private static List<Identity> withOneDefault(List<Identity> identities) {
        int chosen = 0;
        for (int i = 0; i < identities.size(); i++) {
            if (identities.get(i).isDefault()) {
                chosen = i;
                break;
            }
        }
        var out = new ArrayList<Identity>(identities.size());
        for (int i = 0; i < identities.size(); i++) out.add(identities.get(i).withDefault(i == chosen));
        return List.copyOf(out);
    }

    /** 这个登录人在各主体的在职成员行（老板：他拥有的主体；员工登录人：本主体那一行） */
    private List<MchAccount> memberships(String loginNo, boolean lock) {
        return loginNo == null ? List.of() : accounts.selectList(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getLoginNo, loginNo).eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .orderByDesc(MchAccount::getIsPrimary).orderByAsc(MchAccount::getId).last(lock ? "FOR UPDATE" : ""));
    }

    /** 已验证号码对应的各主体员工身份（员工登录人只属于一个主体，最多一行在职成员） */
    private List<Identity> staffByNumber(String type, String value, boolean lock, Locale locale) {
        var out = new ArrayList<Identity>();
        if (value == null) return out;
        for (MchLogin login : logins.findVerified(type, value)) {
            if (login.global()) continue;
            for (MchAccount row : memberships(login.getLoginNo(), lock)) {
                if (!Boolean.TRUE.equals(row.getIsOwner())) out.add(staff(row, locale));
            }
        }
        return out;
    }

    private List<Identity> list(VerifiedPrincipal principal, Locale locale) {
        return list(principal, locale, false);
    }

    private List<Identity> list(VerifiedPrincipal principal, Locale locale, boolean lock) {
        if (STORE_EMPLOYEE.equals(principal.type())) {
            // 只有登录时认出的那一个身份，且此刻仍在职、仍属于这家店、仍是这个登录人
            String[] key = principal.value().split(":", 2);
            MchStore store = storeOf(key[0]);
            if (store == null) return List.of();
            MchAccount row = codes.find(store.getEntityNo(), key[1], lock);
            if (row == null || !principal.userNo().equals(codes.personOf(row)) || !servesStore(row, store.getStoreNo()))
                return List.of();
            if (!logins.byNo(principal.userNo()).map(MchLogin::usable).orElse(false)) return List.of();
            Identity only = Boolean.TRUE.equals(row.getIsOwner())
                    ? owner(memberships(row.getLoginNo(), lock).stream()
                            .filter(r -> Boolean.TRUE.equals(r.getIsOwner())).toList(), locale)
                    : staff(row, locale);
            return List.of(only.withDefault(true));
        }
        if (EMPLOYEE_CODE.equals(principal.type())) {
            String[] key = principal.value().split(":", 2);
            MchAccount employee = employeeByCode(key[0], key[1], lock);
            if (employee == null || !principal.userNo().equals(employee.getLoginNo())) return List.of();
            return withOneDefault(List.of(staff(employee, locale)));
        }
        var result = new ArrayList<Identity>();
        if (ACCOUNT.equals(principal.type())) {
            requireGlobal(principal.userNo());
            addGlobal(result, principal.userNo(), lock, locale);
            addStaffOfContacts(result, principal.userNo(), lock, locale);
            return withOneDefault(result);
        }
        // 验证码：这个号码的全局登录人（老板）+ 已验证的各主体员工登录人
        String global = principal.userNo();
        if (global != null) {
            requireGlobal(global);
            addGlobal(result, global, lock, locale);
        }
        addMissing(result, staffByNumber(principal.type(), principal.value(), lock, locale));
        // 老板用 Email 登录：他已验证的手机若也是员工号码，一并列出（反之亦然）
        if (global != null) addStaffOfContacts(result, global, lock, locale);
        return withOneDefault(result);
    }

    /**
     * 全局登录人的身份：当老板的主体合成一个「老板」身份；不是老板的成员行（老板移转后原老板留下的员工行）各列一个员工身份。
     */
    private void addGlobal(List<Identity> into, String loginNo, boolean lock, Locale locale) {
        var rows = memberships(loginNo, lock);
        var owned = rows.stream().filter(r -> Boolean.TRUE.equals(r.getIsOwner())).toList();
        if (!owned.isEmpty()) into.add(owner(owned, locale));
        addMissing(into, rows.stream().filter(r -> !Boolean.TRUE.equals(r.getIsOwner())).map(r -> staff(r, locale)).toList());
    }

    /** 老板已验证的手机 / Email 若也是别家店的员工号码：一并列出，可以切过去 */
    private void addStaffOfContacts(List<Identity> into, String loginNo, boolean lock, Locale locale) {
        for (String type : List.of(MchLoginCredential.PHONE, MchLoginCredential.EMAIL)) {
            logins.credentialOf(loginNo, type).filter(MchLoginCredential::verified)
                    .ifPresent(c -> addMissing(into, staffByNumber(type, c.getCredValue(), lock, locale)));
        }
    }

    private static void addMissing(List<Identity> into, List<Identity> more) {
        for (Identity i : more) {
            if (into.stream().noneMatch(x -> x.identityNo().equals(i.identityNo()))) into.add(i);
        }
    }

    private static VerifiedPrincipal principal(MerchantCredentialVerifier.Verified v, String grant) {
        // 密码登录证明的是「这个全局登录人」；验证码证明的是「这个号码」
        return MerchantCredentialVerifier.GRANT_PASSWORD.equals(grant)
                ? new VerifiedPrincipal(ACCOUNT, null, v.loginNo())
                : new VerifiedPrincipal(v.type(), v.value(), v.loginNo());
    }

    @Override
    public IdentityChoice verifyAndList(String grant, String principal, String credential, Boolean agreed,
                                        String market, Locale locale) {
        try {
            var verified = verifier.verify(grant, principal, credential);
            return DataScopeContext.executeWithoutScope(() -> issue(principal(verified, grant), agreed, market, null, null, locale));
        } catch (BizException failure) {
            auditor.failed(Realm.MERCHANT, LoginAuditor.maskPrincipal(principal), failure.errorCode().name());
            throw failure;
        }
    }

    @Override
    public IdentityChoice verifyEmployeeCode(String companyCode, String employeeCode, String password,
                                             Boolean agreed, String market, Locale locale) {
        try {
            return DataScopeContext.executeWithoutScope(() -> {
                var employee = employeeByCode(companyCode, employeeCode, false);
                if (employee == null || employee.getLoginNo() == null) throw BizException.of(ErrorCode.PASSWORD_INVALID);
                logins.verifyPassword(employee.getLoginNo(), password);
                var proof = new VerifiedPrincipal(EMPLOYEE_CODE, companyCode + ":" + employeeCode,
                        employee.getLoginNo());
                return issue(proof, agreed, market, null, null, locale);
            });
        } catch (BizException failure) {
            auditor.failed(Realm.MERCHANT, "***", failure.errorCode().name());
            if (failure.errorCode() == ErrorCode.PASSWORD_NOT_SET) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            throw failure;
        }
    }

    @Override
    public IdentityChoice verifyStoreEmployee(String storeCode, String employeeCode, String password,
                                              String deviceId, String deviceToken, Boolean agreed,
                                              String market, Locale locale) {
        var a = new StoreLoginGuard.Attempt(storeCode, employeeCode, deviceId, StoreLoginGuard.clientIp());
        try {
            guard.requireOpen(a);
        } catch (BizException limited) {
            guard.rateLimited(a);
            throw limited;
        }
        return DataScopeContext.executeWithoutScope(() -> {
            MchStore store = stores.selectOne(Wrappers.<MchStore>lambdaQuery()
                    .eq(MchStore::getLoginCode, storeCode).last("LIMIT 1"));
            if (store == null) throw fail(a, "STORE_NOT_FOUND", false);
            a.storeNo = store.getStoreNo();
            a.entityNo = store.getEntityNo();
            MchAccount row = codes.find(store.getEntityNo(), employeeCode, false);
            String person = row == null ? null : codes.personOf(row);
            if (person != null) {
                a.person(person);
                a.accountNo = row.getMchAccountNo();
            } else {
                a.unknownPerson();
            }
            // 认出门店与人之后再看一次额度：这两个键第一次检查时还不知道
            try {
                guard.requireOpen(a);
            } catch (BizException limited) {
                guard.rateLimited(a);
                throw limited;
            }
            if (!devices.verifySecret(store.getTenantNo(), deviceId, deviceToken, store.getStoreNo())) {
                guard.failed(a, "DEVICE_NOT_BOUND", false);
                throw new BizDetailedException(ErrorCode.BIZ_ROLE_FORBIDDEN, Map.of("reason", "DEVICE_NOT_BOUND"));
            }
            if (row == null) throw fail(a, "EMPLOYEE_NOT_FOUND", true);
            if (person == null) throw fail(a, "PASSWORD_NOT_SET", true);
            if (!servesStore(row, store.getStoreNo())) throw fail(a, "NOT_IN_STORE", true);
            try {
                logins.verifyPassword(person, password);
            } catch (BizException wrong) {
                if (wrong.errorCode() == ErrorCode.PASSWORD_NOT_SET) throw fail(a, "PASSWORD_NOT_SET", true);
                if (wrong.errorCode() == ErrorCode.PASSWORD_INVALID) throw fail(a, "PASSWORD_WRONG", true);
                guard.failed(a, wrong.errorCode().name(), false);
                throw wrong;
            }
            // 临时密码过了 24 小时：与密码错同一个答复，审计记真实原因（19 号方案 §15.4）；预设密码没有到期时间
            MchLogin login = logins.byNo(person).orElseThrow(() -> fail(a, "PASSWORD_NOT_SET", true));
            boolean mustChange = login.mustChangePassword();
            if (mustChange && tempPasswords != null && tempPasswords.expired(login.getTempPwdExpiresAt())) {
                throw fail(a, "TEMP_PASSWORD_EXPIRED", true);
            }
            if (MchStore.CLOSED.equals(store.getStatus())) {
                guard.failed(a, "STORE_CLOSED", false);
                throw new BizDetailedException(ErrorCode.BIZ_ROLE_FORBIDDEN, Map.of("reason", "STORE_CLOSED"));
            }
            var proof = new VerifiedPrincipal(STORE_EMPLOYEE, store.getStoreNo() + ":" + employeeCode, person);
            var identities = list(proof, locale);
            if (identities.isEmpty()) throw fail(a, "NOT_IN_STORE", true);
            var issued = tickets.issue(proof, agreed, market, identities.stream().map(Identity::identityNo).toList(),
                    false, null, null, null);
            guard.succeeded(a, person, Boolean.TRUE.equals(row.getIsOwner()));
            return new IdentityChoice(issued.ticket(), issued.expiresInSeconds(), identities, false, null,
                    store.getStoreNo(), mustChange);
        });
    }

    /** 记一次失败，对外统一 10456「門店代碼、員工編號或密碼不正確」 */
    private BizException fail(StoreLoginGuard.Attempt a, String reason, boolean countStore) {
        guard.failed(a, reason, countStore);
        return BizException.of(ErrorCode.PASSWORD_INVALID);
    }

    private MchStore storeOf(String storeNo) {
        return stores.selectOne(Wrappers.<MchStore>lambdaQuery().eq(MchStore::getStoreNo, storeNo).last("LIMIT 1"));
    }

    /** 老板：主体内所有门店；员工：在这家店至少有一个角色 */
    private boolean servesStore(MchAccount row, String storeNo) {
        if (Boolean.TRUE.equals(row.getIsOwner())) return true;
        return roles.ofAccounts(List.of(row.getMchAccountNo())).stream().anyMatch(r -> storeNo.equals(r.storeNo()));
    }

    /**
     * 员工忘记密码 / 第一次设密码（验证码）：这个号码在各主体的员工登录人一起设成新密码，并把号码记为已验证
     * （收到码即证明持有，老板代填的号码从此可用于验证码登录）。没有任何员工登录人 10456。
     */
    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public IdentityChoice resetEmployeePassword(String grant, String principal, String otp,
                                                String newPassword, Boolean agreed, String market) {
        var verified = verifier.verify(grant, principal, otp);
        return DataScopeContext.executeWithoutScope(() -> {
            var staffLogins = logins.findInAnyScope(verified.type(), verified.value()).stream()
                    .filter(l -> !l.global() && !memberships(l.getLoginNo(), true).isEmpty()).toList();
            if (staffLogins.isEmpty()) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            for (MchLogin login : staffLogins) {
                logins.setPassword(login.getLoginNo(), newPassword, login.getLoginNo(), false, null);
                logins.setContact(login.getLoginNo(), verified.type(), verified.value(), true);
            }
            return new IdentityChoice(null, 0, List.of(), false, null);
        });
    }

    private MchAccount employeeByCode(String companyCode, String code, boolean lock) {
        return accounts.selectOne(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getEntityNo, companyCode).eq(MchAccount::getEmployeeCode, code)
                .eq(MchAccount::getIsOwner, false).eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
    }

    private IdentityChoice issue(VerifiedPrincipal p, Boolean agreed, String market,
                                 LoginUser origin, String token, Locale locale) {
        var identities = list(p, locale);
        if (EMPLOYEE_CODE.equals(p.type()) && identities.isEmpty()) throw BizException.of(ErrorCode.PASSWORD_INVALID);
        // 只有验证码证明的号码、且没有老板身份时才能开新店（密码登录的本来就是老板）
        boolean canCreate = (MchLoginCredential.PHONE.equals(p.type()) || MchLoginCredential.EMAIL.equals(p.type()))
                && identities.stream().noneMatch(i -> i.type().equals("OWNER"));
        var issued = tickets.issue(p, agreed, market, identities.stream().map(Identity::identityNo).toList(), canCreate,
                token, origin == null ? null : origin.userNo(), origin == null ? null : origin.subjectKind().name());
        return new IdentityChoice(issued.ticket(), issued.expiresInSeconds(), identities, canCreate,
                origin == null ? null : current(origin, locale).identityNo());
    }

    @Override
    public IdentityChoice mine(LoginUser user, String token, Locale locale) {
        return DataScopeContext.executeWithoutScope(() -> {
            var live = merchantTokens.getByHash(TokenHash.of(token), user.userNo())
                    .filter(s -> s.user().subjectKind() == user.subjectKind() && s.user().realm() == Realm.MERCHANT)
                    .orElseThrow(() -> BizException.of(ErrorCode.TOKEN_EXPIRED));
            if (live.user().subjectKind() == SubjectKind.MCH) {
                // 员工会话不能变成别的身份：员工登录人只属于这一个主体
                var row = activeAccount(user.userNo(), true);
                if (row == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
                var own = staff(row, locale).withDefault(true);
                return new IdentityChoice(null, 0, List.of(own), false, own.identityNo());
            }
            requireGlobal(user.userNo());
            return issue(new VerifiedPrincipal(ACCOUNT, null, user.userNo()), true, null, user, token, locale);
        });
    }

    @Override
    public Identity current(LoginUser user, Locale locale) {
        return DataScopeContext.executeWithoutScope(() -> {
            if (user.realm() != Realm.MERCHANT) throw BizException.of(ErrorCode.FORBIDDEN);
            if (user.subjectKind() == SubjectKind.USR) return owner(memberships(user.userNo(), false).stream()
                    .filter(r -> Boolean.TRUE.equals(r.getIsOwner())).toList(), locale);
            var row = activeAccount(user.userNo(), true);
            if (row == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
            return staff(row, locale);
        });
    }

    private record Entry<T>(T response, List<Identity> invalid) {}

    @Override
    public <T> T enter(String token, String identityNo, Locale locale, BiFunction<LoginUser, String, T> response) {
        return enter(token, identityNo, locale, (EnterResponse<T>) (u, t, store) -> response.apply(u, t));
    }

    @Override
    public <T> T enter(String token, String identityNo, Locale locale, EnterResponse<T> response) {
        return enter(token, identityNo, locale, null, response);
    }

    /**
     * 拿预设或临时密码登录的员工（19 号方案 §15.4）：进入前必须改密。按库里的登录人现判，不信票据 ——
     * 票据签发后老板重设了密码，也以库为准。新密码不能与当前密码相同。
     */
    private void changeTemporaryPassword(MchAccount row, String newPassword) {
        var login = logins.byNo(row.getLoginNo()).orElseThrow(() -> BizException.of(ErrorCode.TOKEN_EXPIRED));
        if (!login.mustChangePassword()) return;
        if (newPassword == null) throw BizException.of(ErrorCode.PASSWORD_CHANGE_REQUIRED);
        if (newPassword.length() < MerchantLoginService.PASSWORD_MIN || newPassword.length() > MerchantLoginService.PASSWORD_MAX
                || newPassword.isBlank())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        if (logins.isCurrentPassword(login.getLoginNo(), newPassword))
            throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "SAME_AS_TEMP_PASSWORD"));
        logins.setPassword(login.getLoginNo(), newPassword, login.getLoginNo(), false, null);
    }

    /** 选「老板」进入：密码 / 老板会话给的是登录人；验证码给的是号码，按号码找全局登录人并记为已验证 */
    private MchLogin ownerLogin(VerifiedPrincipal p) {
        String loginNo = p.userNo();
        if (loginNo == null && p.value() != null)
            loginNo = logins.findByCredential(MchLoginCredential.GLOBAL, p.type(), p.value()).map(MchLogin::getLoginNo).orElse(null);
        MchLogin login = requireGlobal(loginNo);
        if (MchLoginCredential.PHONE.equals(p.type()) || MchLoginCredential.EMAIL.equals(p.type()))
            logins.setContact(login.getLoginNo(), p.type(), p.value(), true);
        return login;
    }

    @Override
    public <T> T enter(String token, String identityNo, Locale locale, String newPassword, EnterResponse<T> response) {
        try {
            Entry<T> result = DataScopeContext.executeWithoutScope(() -> tickets.locked(token, ticket -> {
                if (ticket.originHash() != null) {
                    merchantTokens.getByHash(ticket.originHash(), ticket.originPrincipal())
                            .filter(s -> s.user().realm() == Realm.MERCHANT && s.user().subjectKind().name().equals(ticket.originKind()))
                            .orElseThrow(() -> BizException.of(ErrorCode.LOGIN_TICKET_INVALID));
                    if ("MCH".equals(ticket.originKind()) && activeAccount(ticket.originPrincipal(), true) == null)
                        throw BizException.of(ErrorCode.LOGIN_TICKET_INVALID);
                }
                var identities = list(ticket.principal(), locale, true);
                var allowed = identities.stream().filter(i -> ticket.identities().contains(i.identityNo())).toList();
                boolean newOwner = "NEW_OWNER".equals(identityNo) && ticket.canCreateOwner()
                        && identities.stream().noneMatch(i -> i.type().equals("OWNER"));
                var chosen = allowed.stream().filter(i -> i.identityNo().equals(identityNo)).findFirst();
                if (!newOwner && chosen.isEmpty()) {
                    tickets.narrow(ticket, allowed.stream().map(Identity::identityNo).toList());
                    return new Entry<T>(null, allowed);
                }
                LoginUser user;
                if (newOwner) {
                    // 开新店：用验证码证明过的号码建全局登录人（商家端自己的帐号，不建会员帐号）
                    if (!Boolean.TRUE.equals(ticket.agreed())) throw BizException.of(ErrorCode.BAD_REQUEST);
                    var p = ticket.principal();
                    var existing = logins.findByCredential(MchLoginCredential.GLOBAL, p.type(), p.value());
                    MchLogin login = existing.isPresent() ? requireGlobal(existing.get().getLoginNo())
                            : logins.createGlobal(null, p.type(), p.value(), MchLogin.ORIGIN_SIGNUP,
                                    ai.neargo.shop.merchantbridge.MerchantSignupMarkets.resolve(signupMarkets, ticket.marketCode()));
                    user = LoginUser.merchantByUser(login.getLoginNo(), "");
                    logins.touchLogin(login.getLoginNo());
                } else if ("OWNER".equals(identityNo)) {
                    MchLogin login = ownerLogin(ticket.principal());
                    user = LoginUser.merchantByUser(login.getLoginNo(), login.getDisplayName() == null ? "" : login.getDisplayName());
                    logins.touchLogin(login.getLoginNo());
                } else {
                    var no = identityNo.substring("STAFF-".length());
                    var row = activeAccount(no, true);
                    if (row == null) return new Entry<T>(null, allowed);
                    String kind = ticket.principal().type();
                    if (STORE_EMPLOYEE.equals(kind) || EMPLOYEE_CODE.equals(kind)) changeTemporaryPassword(row, newPassword);
                    user = LoginUser.merchant(row.getMchAccountNo(), row.getDisplayName());
                    if (row.getLoginNo() != null) logins.touchLogin(row.getLoginNo());
                }
                tickets.consume(ticket);
                String session = tokens.issue(TokenStore.SessionData.of(user));
                // DB session writes share the ticket transaction. Evict issued credentials on rollback,
                // including commit failures; the same compensation also covers local cache stores.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() {
                        // External/cache stores cannot roll back an immediate deletion.
                        if (ticket.originHash() != null && !(merchantTokens instanceof DbTokenStore))
                            merchantTokens.revokeByHash(ticket.originHash(), ticket.originPrincipal());
                    }
                    @Override public void afterCompletion(int status) {
                        if (status != STATUS_COMMITTED) tokens.revoke(session);
                    }
                });
                String preselected = STORE_EMPLOYEE.equals(ticket.principal().type())
                        ? ticket.principal().value().split(":", 2)[0] : null;
                T answer = response.apply(user, session, preselected);
                auditor.succeeded(Realm.MERCHANT, user.userNo());
                if (ticket.originHash() != null && merchantTokens instanceof DbTokenStore)
                    merchantTokens.revokeByHash(ticket.originHash(), ticket.originPrincipal());
                return new Entry<T>(answer, null);
            }));
            if (result.invalid() != null) throw new IdentityUnavailable(result.invalid());
            return result.response();
        } catch (BizException failure) {
            auditor.failed(Realm.MERCHANT, "***", failure.errorCode().name());
            throw failure;
        }
    }

}
