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
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.service.LoginIdentityService;
import ai.neargo.shop.user.IdentityType;
import ai.neargo.shop.user.entity.UsrIdentity;
import ai.neargo.shop.user.entity.UsrAccount;
import ai.neargo.shop.user.mapper.UserMappers.IdentityMapper;
import ai.neargo.shop.user.mapper.UserMappers.UserMapper;
import ai.neargo.shop.user.service.AuthService;
import ai.neargo.shop.user.service.LoginTicketService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.*;
import java.util.function.BiFunction;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Application composition; merchant and user modules retain their domain boundaries. */
@Service
public class LoginIdentityServiceImpl implements LoginIdentityService {
    private static final String EMPLOYEE_CODE = "EMP_CODE";
    /** 门店代码登录的票据凭证：值是「门店号:员工编号」，userNo 是核过密码的那个人（19 号方案 §4.2） */
    static final String STORE_EMPLOYEE = "STORE_EMP";

    private final AuthService auth;
    private final LoginTicketService tickets;
    private final TokenStore tokens;
    private final TokenStore merchantTokens;
    private final LoginAuditor auditor;
    private final MchAccountMapper accounts;
    private final MchEntityMapper entities;
    private final MchStoreMapper stores;
    private final ai.neargo.shop.merchant.service.impl.StoreRoleGrants roles;
    private final IdentityMapper credentials;
    private final UserMapper users;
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

    /** 门店型员工的临时密码过期判断（19 号方案 §15.4）；没有时不判过期 */
    private ai.neargo.shop.merchant.service.impl.TempPasswords tempPasswords;

    @Autowired(required = false)
    void setTempPasswords(ai.neargo.shop.merchant.service.impl.TempPasswords tempPasswords) {
        this.tempPasswords = tempPasswords;
    }

    public LoginIdentityServiceImpl(AuthService auth, LoginTicketService tickets, TokenStore tokens,
            LoginAuditor auditor, MchAccountMapper accounts, MchEntityMapper entities, MchStoreMapper stores,
            ai.neargo.shop.merchant.service.impl.StoreRoleGrants roles, IdentityMapper credentials, UserMapper users, MessageSource messages) {
        this.auth = auth; this.tickets = tickets; this.tokens = tokens; this.auditor = auditor;
        this.merchantTokens = tokens instanceof TokenStores pools ? pools.of(Realm.MERCHANT) : tokens;
        this.accounts = accounts; this.entities = entities; this.stores = stores; this.roles = roles;
        this.credentials = credentials; this.users = users; this.messages = messages;
    }

    private String label(String code, Locale locale) {
        return switch (code) {
            case "OWNER" -> messages.getMessage("auth.identity.role.owner", null, code, locale);
            case "MANAGER" -> messages.getMessage("auth.identity.role.manager", null, code, locale);
            case "CLERK" -> messages.getMessage("auth.identity.role.clerk", null, code, locale);
            case "PICKER" -> messages.getMessage("auth.identity.role.picker", null, code, locale);
            case "COURIER" -> messages.getMessage("auth.identity.role.courier", null, code, locale);
            case "CS" -> messages.getMessage("auth.identity.role.cs", null, code, locale);
            default -> code;
        };
    }

    private UsrIdentity credential(String type, String value) {
        return credentials.selectOne(Wrappers.<UsrIdentity>lambdaQuery()
                .eq(UsrIdentity::getIdentityType, type).eq(UsrIdentity::getIdentityValue, value).last("LIMIT 1"));
    }

    @Override
    public void verifyPassword(LoginUser user, String password) {
        if (user == null || user.realm() != Realm.MERCHANT) throw BizException.of(ErrorCode.FORBIDDEN);
        DataScopeContext.executeWithoutScope(() -> {
            if (user.subjectKind() == SubjectKind.MCH) {
                var row = accounts.selectOne(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getMchAccountNo, user.userNo())
                        .eq(MchAccount::getStatus, MchAccount.ACTIVE).last("LIMIT 1"));
                if (row == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
                String principal = row.getLoginEmail() == null ? row.getLoginPhone() : row.getLoginEmail();
                if (principal == null) throw BizException.of(ErrorCode.PASSWORD_NOT_SET);
                var verified = auth.verify(new AuthService.LoginCommand(AuthService.GRANT_PASSWORD, principal, password,
                        null, null, null, null));
                if (!matchesEmployeeCredential(row, verified.userNo())) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            } else {
                String principal = phone(user.userNo());
                if (principal == null) principal = identityValue(user.userNo(), IdentityType.EMAIL);
                if (principal == null) throw BizException.of(ErrorCode.PASSWORD_NOT_SET);
                var verified = auth.verify(new AuthService.LoginCommand(AuthService.GRANT_PASSWORD, principal, password,
                        null, null, null, null));
                if (!user.userNo().equals(verified.userNo())) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            }
            return null;
        });
    }

    private String identityValue(String userNo, String type) {
        var row = credentials.selectOne(Wrappers.<UsrIdentity>lambdaQuery()
                .eq(UsrIdentity::getUserNo, userNo).eq(UsrIdentity::getIdentityType, type).last("LIMIT 1"));
        return row == null ? null : row.getIdentityValue();
    }

    private String phone(String userNo) {
        if (userNo == null) return null;
        var row = credentials.selectOne(Wrappers.<UsrIdentity>lambdaQuery()
                .eq(UsrIdentity::getUserNo, userNo).eq(UsrIdentity::getIdentityType, IdentityType.PHONE).last("LIMIT 1"));
        return row == null ? null : row.getIdentityValue();
    }

    private AuthService.VerifiedPrincipal effective(AuthService.VerifiedPrincipal p) {
        // 门店代码登录已按人核过密码：进入时就是这个人本身
        if (STORE_EMPLOYEE.equals(p.type())) p = new AuthService.VerifiedPrincipal("ACCOUNT", null, p.userNo());
        if ("ACCOUNT".equals(p.type())) {
            requireUser(p.userNo());
            return p;
        }
        var row = credential(p.type(), p.value());
        if (p.userNo() != null && (row == null || !p.userNo().equals(row.getUserNo())))
            throw BizException.of(ErrorCode.TOKEN_EXPIRED);
        String no = row == null ? null : row.getUserNo();
        if (no != null) requireUser(no);
        return new AuthService.VerifiedPrincipal(p.type(), p.value(), no);
    }

    private UsrAccount requireUser(String no) {
        var user = users.selectOne(Wrappers.<UsrAccount>lambdaQuery().eq(UsrAccount::getUserNo, no).last("LIMIT 1 FOR UPDATE"));
        if (user == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
        if (!user.usable()) throw BizException.of(ErrorCode.RISK_BLOCKED);
        return user;
    }

    private Identity owner(List<MchAccount> memberships, Locale locale) {
        var entityNos = memberships.stream().map(MchAccount::getEntityNo).distinct().toList();
        String first = entityNos.isEmpty() ? "" : entityNos.getFirst();
        MchEntity entity = first.isEmpty() ? null : entities.selectOne(Wrappers.<MchEntity>lambdaQuery()
                .eq(MchEntity::getEntityNo, first).last("LIMIT 1"));
        int count = entityNos.isEmpty() ? 0 : Math.toIntExact(stores.selectCount(Wrappers.<MchStore>lambdaQuery()
                .in(MchStore::getEntityNo, entityNos)));
        return new Identity("OWNER", "OWNER", first, entityNos.size() == 1 && entity != null ? entity.getName() : null,
                entityNos.size(), label("OWNER", locale), List.of("OWNER"), count,
                entity == null ? null : entity.getManagementNo(),
                !memberships.isEmpty() && Boolean.TRUE.equals(memberships.getFirst().getIsPrimary()));
    }

    private Identity staff(MchAccount row, Locale locale) {
        var entity = entities.selectOne(Wrappers.<MchEntity>lambdaQuery().eq(MchEntity::getEntityNo, row.getEntityNo()).last("LIMIT 1"));
        var grants = roles.ofAccounts(java.util.List.of(row.getMchAccountNo()));
        var codes = grants.stream().map(ai.neargo.shop.merchant.service.impl.StoreRoleGrants.StoreRole::role).distinct().sorted().toList();
        return new Identity("STAFF-" + row.getMchAccountNo(), "STAFF", row.getEntityNo(),
                entity == null ? null : entity.getName(), 1,
                String.join("、", codes.stream().map(c -> label(c, locale)).toList()), codes,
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

    private List<MchAccount> memberships(String no) {
        return memberships(no, false);
    }

    private List<MchAccount> memberships(String no, boolean lock) {
        return no == null ? List.of() : accounts.selectList(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getUserNo, no).eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .orderByDesc(MchAccount::getIsPrimary).orderByAsc(MchAccount::getId).last(lock ? "FOR UPDATE" : ""));
    }

    private List<Identity> list(AuthService.VerifiedPrincipal principal, Locale locale) {
        return list(principal, locale, false);
    }

    private List<Identity> list(AuthService.VerifiedPrincipal principal, Locale locale, boolean lock) {
        if (STORE_EMPLOYEE.equals(principal.type())) {
            // 只有登录时认出的那一个身份，且此刻仍在职、仍属于这家店、仍是这个人
            requireUser(principal.userNo());
            String[] key = principal.value().split(":", 2);
            MchStore store = storeOf(key[0]);
            if (store == null) return List.of();
            MchAccount row = codes.find(store.getEntityNo(), key[1], lock);
            if (row == null || !principal.userNo().equals(codes.personOf(row)) || !servesStore(row, store.getStoreNo()))
                return List.of();
            Identity only = Boolean.TRUE.equals(row.getIsOwner())
                    ? owner(memberships(row.getUserNo(), lock), locale) : staff(row, locale);
            return List.of(only.withDefault(true));
        }
        if (EMPLOYEE_CODE.equals(principal.type())) {
            requireUser(principal.userNo());
            String[] key = principal.value().split(":", 2);
            MchAccount employee = employeeByCode(key[0], key[1], lock);
            if (employee == null || !matchesEmployeeCredential(employee, principal.userNo())) return List.of();
            return withOneDefault(List.of(staff(employee, locale)));
        }
        var p = effective(principal);
        var result = new ArrayList<Identity>();
        var owned = memberships(p.userNo(), lock);
        if (!owned.isEmpty()) result.add(owner(owned, locale));
        String verifiedPhone = IdentityType.PHONE.equals(p.type()) ? p.value() : phone(p.userNo());
        if (verifiedPhone != null && !verifiedPhone.isBlank()) {
            var query = Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getLoginPhone, verifiedPhone)
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE).eq(MchAccount::getIsOwner, false)
                    .orderByDesc(MchAccount::getIsPrimary).orderByAsc(MchAccount::getId).last(lock ? "FOR UPDATE" : "");
            for (var row : accounts.selectList(query)) {
                if ((p.userNo() == null || !p.userNo().equals(row.getUserNo()))
                        && (!IdentityType.EMAIL.equals(p.type()) || row.getLoginEmail() == null)) {
                    result.add(staff(row, locale));
                }
            }
        }
        if (IdentityType.EMAIL.equals(p.type())) {
            var emailEmployees = accounts.selectList(Wrappers.<MchAccount>lambdaQuery()
                    .eq(MchAccount::getLoginEmail, p.value()).eq(MchAccount::getIsOwner, false)
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                    .orderByAsc(MchAccount::getId).last(lock ? "FOR UPDATE" : ""));
            for (var row : emailEmployees) {
                var no = "STAFF-" + row.getMchAccountNo();
                if ((row.getLoginUserNo() == null || Objects.equals(row.getLoginUserNo(), p.userNo()))
                        && result.stream().noneMatch(i -> i.identityNo().equals(no))) {
                    result.add(staff(row, locale));
                }
            }
        }
        return withOneDefault(result);
    }

    @Override
    public IdentityChoice verifyAndList(String grant, String principal, String credential, Boolean agreed,
                                        String market, Locale locale) {
        try {
            var verified = auth.verify(new AuthService.LoginCommand(grant, principal, credential, null, null, agreed, market));
            return DataScopeContext.executeWithoutScope(() -> issue(verified, agreed, market, null, null, locale));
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
                if (employee == null) throw BizException.of(ErrorCode.PASSWORD_INVALID);
                String principal = employee.getLoginEmail() == null ? employee.getLoginPhone() : employee.getLoginEmail();
                if (principal == null) throw BizException.of(ErrorCode.PASSWORD_INVALID);
                var verified = auth.verify(new AuthService.LoginCommand("PASSWORD", principal, password,
                        null, null, agreed, market));
                if (!matchesEmployeeCredential(employee, verified.userNo()))
                    throw BizException.of(ErrorCode.PASSWORD_INVALID);
                var proof = new AuthService.VerifiedPrincipal(EMPLOYEE_CODE, companyCode + ":" + employeeCode,
                        verified.userNo());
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
                auth.verifyPasswordOf(person, password);
            } catch (BizException wrong) {
                if (wrong.errorCode() == ErrorCode.PASSWORD_NOT_SET) throw fail(a, "PASSWORD_NOT_SET", true);
                if (wrong.errorCode() == ErrorCode.PASSWORD_INVALID) throw fail(a, "PASSWORD_WRONG", true);
                guard.failed(a, wrong.errorCode().name(), false);
                throw wrong;
            }
            // 临时密码过了 24 小时：与密码错同一个答复，审计记真实原因（19 号方案 §15.4）
            boolean mustChange = Integer.valueOf(1).equals(row.getPwdChangeRequired());
            if (mustChange && tempPasswords != null && tempPasswords.expired(row.getTempPwdExpiresAt())) {
                throw fail(a, "TEMP_PASSWORD_EXPIRED", true);
            }
            if (MchStore.CLOSED.equals(store.getStatus())) {
                guard.failed(a, "STORE_CLOSED", false);
                throw new BizDetailedException(ErrorCode.BIZ_ROLE_FORBIDDEN, Map.of("reason", "STORE_CLOSED"));
            }
            var proof = new AuthService.VerifiedPrincipal(STORE_EMPLOYEE, store.getStoreNo() + ":" + employeeCode, person);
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

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public IdentityChoice resetEmployeePassword(String grant, String principal, String otp,
                                                String newPassword, Boolean agreed, String market) {
        var proof = auth.verify(new AuthService.LoginCommand(grant, principal, otp,
                null, null, agreed, market));
        return DataScopeContext.executeWithoutScope(() -> {
            var current = effective(proof);
            boolean email = IdentityType.EMAIL.equals(current.type());
            var query = Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getIsOwner, false)
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE).last("FOR UPDATE");
            if (email) query.eq(MchAccount::getLoginEmail, current.value());
            else query.isNull(MchAccount::getLoginEmail).eq(MchAccount::getLoginPhone, current.value())
                    .isNotNull(MchAccount::getEmployeeCode);
            var invited = accounts.selectList(query).stream()
                    .filter(row -> row.getLoginUserNo() == null || row.getLoginUserNo().equals(current.userNo())).toList();
            if (invited.isEmpty()) throw BizException.of(ErrorCode.PASSWORD_INVALID);
            var account = auth.enterVerified(current, agreed, market);
            auth.setPassword(account.getUserNo(), newPassword);
            invited.stream().filter(row -> row.getLoginUserNo() == null).forEach(row -> {
                row.setLoginUserNo(account.getUserNo());
                accounts.updateById(row);
            });
            return new IdentityChoice(null, 0, List.of(), false, null);
        });
    }

    private MchAccount employeeByCode(String companyCode, String code, boolean lock) {
        return accounts.selectOne(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getEntityNo, companyCode).eq(MchAccount::getEmployeeCode, code)
                .eq(MchAccount::getIsOwner, false).eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .last(lock ? "LIMIT 1 FOR UPDATE" : "LIMIT 1"));
    }

    private boolean matchesEmployeeCredential(MchAccount employee, String userNo) {
        if (userNo == null) return false;
        var email = employee.getLoginEmail();
        var value = email == null ? employee.getLoginPhone() : email;
        if (value == null || employee.getLoginUserNo() != null && !userNo.equals(employee.getLoginUserNo())
                || email != null && employee.getLoginUserNo() == null) return false;
        var identity = credential(email == null ? IdentityType.PHONE : IdentityType.EMAIL, value);
        return identity != null && userNo.equals(identity.getUserNo());
    }

    private IdentityChoice issue(AuthService.VerifiedPrincipal p, Boolean agreed, String market,
                                 LoginUser origin, String token, Locale locale) {
        var identities = list(p, locale);
        if (EMPLOYEE_CODE.equals(p.type()) && identities.isEmpty()) throw BizException.of(ErrorCode.PASSWORD_INVALID);
        boolean canCreate = !EMPLOYEE_CODE.equals(p.type()) &&
                identities.stream().noneMatch(i -> i.type().equals("OWNER"));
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
            AuthService.VerifiedPrincipal p;
            if (live.user().subjectKind() == SubjectKind.MCH) {
                var row = accounts.selectOne(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getMchAccountNo, user.userNo())
                        .eq(MchAccount::getStatus, MchAccount.ACTIVE).last("LIMIT 1 FOR UPDATE"));
                if (row == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
                String email = row.getLoginEmail();
                if (email != null && row.getLoginUserNo() != null) {
                    var c = credential(IdentityType.EMAIL, email);
                    if (c == null || !row.getLoginUserNo().equals(c.getUserNo()))
                        throw BizException.of(ErrorCode.TOKEN_EXPIRED);
                    // A merchant staff session cannot turn into a personal owner session.
                    var own = staff(row, locale).withDefault(true);
                    return new IdentityChoice(null, 0, List.of(own), false, own.identityNo());
                }
                if (row.getLoginPhone() == null) throw BizException.of(ErrorCode.TOKEN_EXPIRED);
                var c = credential(IdentityType.PHONE, row.getLoginPhone());
                p = new AuthService.VerifiedPrincipal(IdentityType.PHONE, row.getLoginPhone(), c == null ? null : c.getUserNo());
            } else {
                requireUser(user.userNo());
                p = new AuthService.VerifiedPrincipal("ACCOUNT", null, user.userNo());
            }
            return issue(p, true, null, user, token, locale);
        });
    }

    @Override
    public Identity current(LoginUser user, Locale locale) {
        return DataScopeContext.executeWithoutScope(() -> {
            if (user.realm() != Realm.MERCHANT) throw BizException.of(ErrorCode.FORBIDDEN);
            if (user.subjectKind() == SubjectKind.USR) return owner(memberships(user.userNo()), locale);
            var row = accounts.selectOne(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getMchAccountNo, user.userNo())
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE).last("LIMIT 1 FOR UPDATE"));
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
     * 拿临时密码登录的门店型员工（19 号方案 §15.4）：进入前必须改密。按库里的 {@code pwd_change_required} 现判，
     * 不信票据 —— 票据签发后老板重发了临时密码，也以库为准。
     */
    private void changeTemporaryPassword(MchAccount row, String newPassword) {
        if (!Integer.valueOf(1).equals(row.getPwdChangeRequired())) return;
        if (newPassword == null) throw BizException.of(ErrorCode.PASSWORD_CHANGE_REQUIRED);
        if (newPassword.length() < 8 || newPassword.length() > 72 || newPassword.isBlank())
            throw BizException.of(ErrorCode.BAD_REQUEST);
        boolean same;
        try {
            auth.verifyPasswordOf(row.getLoginUserNo(), newPassword);
            same = true;
        } catch (BizException differs) {
            same = false;
        }
        if (same) throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "SAME_AS_TEMP_PASSWORD"));
        auth.setPassword(row.getLoginUserNo(), newPassword);
        row.setPwdChangeRequired(0);
        row.setTempPwdExpiresAt(null);
        accounts.update(null, Wrappers.<MchAccount>lambdaUpdate()
                .eq(MchAccount::getId, row.getId())
                .set(MchAccount::getPwdChangeRequired, 0)
                .set(MchAccount::getTempPwdExpiresAt, null));
    }

    @Override
    public <T> T enter(String token, String identityNo, Locale locale, String newPassword, EnterResponse<T> response) {
        try {
            Entry<T> result = DataScopeContext.executeWithoutScope(() -> tickets.locked(token, ticket -> {
                if (ticket.originHash() != null) {
                    merchantTokens.getByHash(ticket.originHash(), ticket.originPrincipal())
                            .filter(s -> s.user().realm() == Realm.MERCHANT && s.user().subjectKind().name().equals(ticket.originKind()))
                            .orElseThrow(() -> BizException.of(ErrorCode.LOGIN_TICKET_INVALID));
                    if ("MCH".equals(ticket.originKind())) {
                        var origin = accounts.selectOne(Wrappers.<MchAccount>lambdaQuery()
                                .eq(MchAccount::getMchAccountNo, ticket.originPrincipal())
                                .eq(MchAccount::getStatus, MchAccount.ACTIVE).last("LIMIT 1 FOR UPDATE"));
                        if (origin == null || !Objects.equals(origin.getLoginPhone(), ticket.principal().value()))
                            throw BizException.of(ErrorCode.LOGIN_TICKET_INVALID);
                    }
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
                if (newOwner || "OWNER".equals(identityNo)) {
                    var account = auth.enterVerified(effective(ticket.principal()), ticket.agreed(), ticket.marketCode());
                    user = LoginUser.merchantByUser(account.getUserNo(), account.getNickname());
                } else {
                    var no = identityNo.substring("STAFF-".length());
                    var row = accounts.selectOne(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getMchAccountNo, no)
                            .eq(MchAccount::getStatus, MchAccount.ACTIVE).last("LIMIT 1 FOR UPDATE"));
                    if (row == null) return new Entry<T>(null, allowed);
                    if (STORE_EMPLOYEE.equals(ticket.principal().type())) changeTemporaryPassword(row, newPassword);
                    if (IdentityType.EMAIL.equals(ticket.principal().type())
                            && Objects.equals(row.getLoginEmail(), ticket.principal().value())
                            && row.getLoginUserNo() == null) {
                        var loginUser = auth.enterVerified(effective(ticket.principal()),
                                ticket.agreed(), ticket.marketCode());
                        row.setLoginUserNo(loginUser.getUserNo());
                        accounts.updateById(row);
                    }
                    user = LoginUser.merchant(row.getMchAccountNo(), row.getDisplayName());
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
