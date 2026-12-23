package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.dto.StaffVO;
import ai.neargo.shop.merchant.service.RoleCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.entity.MchPersonnel;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.entity.MchLoginCredential;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.entity.MchStoreRole;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.common.OtpStore;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** {@link MerchantStaffService} 实现。 */
@Service
public class MerchantStaffServiceImpl implements MerchantStaffService {

    private final MchAccountMapper staffMapper;
    private RoleCatalog catalog;
    private RoleCatalog.StorePolicy storePolicy;

    @Autowired(required = false)
    public void setSharedRoles(RoleCatalog catalog, RoleCatalog.StorePolicy policy) {
        this.catalog = catalog;
        this.storePolicy = policy;
    }

    /**
     * 踢会话用。
     *
     * <p>A7 之后店员会话在 {@code MERCHANT} 池（{@code mch_session}，主体是
     * {@code mch_account_no}），签发与吊销都取那个池。
     *
     * <p><b>这里原来写着一条「改一个不会漏掉另一个」的注释，然后还是漏了。</b>
     * 理由值得记下来：签发在 {@code issueStaffSession}、吊销在 {@code kicked}，
     * 两个方法隔着两百行，「同一个方法区」是当时的错觉。靠注释串联两处相隔的改动
     * 是不管用的 —— 管用的是 {@code disablingStaffKicksTheirLiveSession} 那条测试，
     * 它拿被停用者手里的真令牌再打一次，池错了当场就红。
     */
    private final ai.neargo.shop.auth.TokenStores tokenStores;
    private final MchStoreMapper storeMapper;
    private final StoreRoleGrants roleGrants;
    private final ai.neargo.shop.merchant.mapper.MerchantMappers.MchRoleMapper roleDefMapper;
    private final StaffAuditLogger audit;
    private final TokenStore tokenStore;
    private final OtpStore otpStore;
    private ai.neargo.shop.spi.user.StoreOwnershipWritePort ownership;
    /** 员工编号（19 号方案 §3.3）：不传就分配下一个号；setter 注入，手工构造本类的测试可以没有（那时不自动分配） */
    private EmployeeCodes employeeCodes;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setEmployeeCodes(EmployeeCodes employeeCodes) {
        this.employeeCodes = employeeCodes;
    }

    /** 员工的登录资料（手机、Email、密码）只在商家登录表（TDD-商家端独立登录与员工帐号 W3） */
    private MerchantLoginService logins;

    @org.springframework.beans.factory.annotation.Autowired
    public void setLogins(MerchantLoginService logins) {
        this.logins = logins;
    }

    /** 员工预设密码（AC6、AC7）；setter 注入，手工构造本类的测试可以没有（那时不传密码一律拒绝） */
    private StaffDefaultPassword defaults;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setDefaults(StaffDefaultPassword defaults) {
        this.defaults = defaults;
    }

    /** 账号绑给了哪位业务人员；setter 注入，手工构造本类的测试可以没有（那时不带） */
    private ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelMapper personnelMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPersonnelMapper(ai.neargo.shop.merchant.mapper.MerchantMappers.PersonnelMapper personnelMapper) {
        this.personnelMapper = personnelMapper;
    }

    private static final String PHONE = MchLoginCredential.PHONE;
    private static final String EMAIL = MchLoginCredential.EMAIL;

    @Override
    public String suggestEmployeeCode(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() -> employeeCodes.suggest(merchantNo));
    }

    private String nextEmployeeCode(String merchantNo) {
        return employeeCodes == null ? null : employeeCodes.next(merchantNo);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public void setOwnership(ai.neargo.shop.spi.user.StoreOwnershipWritePort ownership) {
        this.ownership = ownership;
    }

    /** 主体表：只为取市场（号码按市场校验）。setter 注入，手工构造本类的测试不必跟着改；缺省按大陆口径 */
    private ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper entityMapper;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setEntityMapper(ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper entityMapper) {
        this.entityMapper = entityMapper;
    }

    /**
     * 大陆主体保持原口径（11 位数字，不收紧成号段规则 —— 那会让存量里的号加不回来）；
     * 其它市场用 {@link ai.neargo.shop.common.Phones#INTL_MOBILE} 宽判据。
     */
    static boolean validStaffPhone(String phone, String market) {
        boolean mainland = market == null || market.isBlank() || "CN".equals(market);
        return mainland ? phone.matches("\\d{11}") : phone.matches(ai.neargo.shop.common.Phones.INTL_MOBILE);
    }

    /** 主体的市场码；查不到或未设返回 null，{@code Phones.valid} 把 null 当大陆 */
    private String marketOf(String merchantNo) {
        if (entityMapper == null || merchantNo == null) {
            return null;
        }
        var e = ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() -> entityMapper.selectOne(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<ai.neargo.shop.merchant.entity.MchEntity>lambdaQuery()
                        .eq(ai.neargo.shop.merchant.entity.MchEntity::getEntityNo, merchantNo).last("LIMIT 1")));
        return e == null ? null : e.getMarket();
    }

    public MerchantStaffServiceImpl(MchAccountMapper staffMapper,
                                    ai.neargo.shop.auth.TokenStores tokenStores, MchStoreMapper storeMapper,
                                    StoreRoleGrants roleGrants,
                                    ai.neargo.shop.merchant.mapper.MerchantMappers.MchRoleMapper roleDefMapper,
                                    StaffAuditLogger audit, TokenStore tokenStore,
                                    OtpStore otpStore) {
        this.staffMapper = staffMapper;
        this.tokenStores = tokenStores;
        this.storeMapper = storeMapper;
        this.roleGrants = roleGrants;
        this.roleDefMapper = roleDefMapper;
        this.audit = audit;
        this.tokenStore = tokenStore;
        this.otpStore = otpStore;
    }

    @Override
    public String loginByPhone(String phone, String code) {
        if (!otpStore.verifyAndConsume(phone, code)) {
            // 与 AuthServiceImpl.verifyOtp 同一个码：**同一件事在两条登录路上
            // 不该有两种说法**（此前这条回 10401「未登录」，而他正在登录）
            throw BizException.of(ErrorCode.OTP_INVALID);
        }
        /*
         * 验证码对了但不是员工 —— 报 403 而不是「账号不存在」。
         * 后者会把「某个手机号是不是这家店的员工」变成一条可枚举的信息，
         * 而验证码本来就是任何人都能给自己的手机号要的。
         */
        return issueStaffSession(phone)
                .orElseThrow(() -> BizException.of(ErrorCode.FORBIDDEN));
    }

    /**
     * 按登录手机号找那一行 B 端账号。**签会话与只问身份走的是同一个查询** ——
     * 两处各写一遍的话，口径迟早分家，而症状是「页面说你是店员、点进去说你不是」。
     */
    private MchAccount findActiveStaff(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        return DataScopeContext.executeWithoutScope(() -> {
            List<String> loginNos;
            try {
                loginNos = logins.findInAnyScope(PHONE, phone).stream().filter(l -> !l.global())
                        .map(MchLogin::getLoginNo).toList();
            } catch (BizException unknownFormat) {
                return null;
            }
            if (loginNos.isEmpty()) return null;
            return staffMapper.selectOne(Wrappers.<MchAccount>lambdaQuery()
                    .in(MchAccount::getLoginNo, loginNos)
                    .eq(MchAccount::getStatus, MchAccount.ACTIVE)
                    // 多主体时取默认那个；排序确定，否则"今天进 A 店明天进 B 店"没人能复现
                    .orderByDesc(MchAccount::getIsPrimary)
                    .orderByAsc(MchAccount::getId)
                    .last("limit 1"));
        });
    }

    @Override
    public java.util.Optional<String> issueStaffSession(String phone) {
        MchAccount staff = findActiveStaff(phone);
        if (staff == null) {
            return java.util.Optional.empty();
        }
        /*
         * principal 用 mch_account_no：这个员工可能**根本没有 C 端账号**。
         * BizIdentityResolver 两条路径都认（user_no 或 mch_account_no）。
         */
        /*
         * **A7：签进 MERCHANT 池，主体是 mch_account_no（kind=MCH）。**
         * 此前签的是 LoginUser.consumer(mchAccountNo, "") —— C 端令牌装着商家账号号，
         * 靠号段恰好不撞。现在 subject_kind 把「这个号去哪张表查」写进了会话行。
         */
        return java.util.Optional.of(tokenStore.issue(TokenStore.SessionData.of(
                LoginUser.merchant(staff.getMchAccountNo(), staff.getDisplayName()))));
    }

    @Override
    public String loginPhoneOf(String principal) {
        var staff = currentAccount(principal);
        String phone = staff == null ? null : phoneOf(staff);
        return phone == null ? "" : phone;
    }

    /** 成员行对应登录人的手机（老板是全局登录人的手机） */
    private String phoneOf(MchAccount row) {
        var view = DataScopeContext.executeWithoutScope(() -> logins.view(row.getLoginNo()));
        return view == null ? null : ai.neargo.shop.common.PhoneRegions.local(view.phone());
    }

    @Override
    public ProfileDetails profileDetails(LoginUser user) {
        var staff = DataScopeContext.executeWithoutScope(() -> staffMapper.selectOne(
                MerchantMemberships.active(user.userNo(), user.subjectKind()).last("limit 1")));
        return staff == null ? new ProfileDetails("", "")
                : new ProfileDetails(staff.getDisplayName(), phoneOf(staff));
    }

    @Override
    public Operator operatorOf(String merchantNo, LoginUser user) {
        var row = DataScopeContext.executeWithoutScope(() -> staffMapper.selectOne(
                MerchantMemberships.active(user.userNo(), user.subjectKind())
                        .eq(MchAccount::getEntityNo, merchantNo).last("limit 1")));
        boolean staffSession = user.subjectKind() == ai.neargo.auth.store.SubjectKind.MCH;
        if (row == null) {
            return new Operator(staffSession ? null : user.userNo(), null, user.nickname(), null);
        }
        // 操作人号一律是商家登录人号：老板会话本身就是，员工取成员行的 login_no
        String loginNo = staffSession ? row.getLoginNo() : user.userNo();
        String name = row.getDisplayName() == null || row.getDisplayName().isBlank() ? user.nickname() : row.getDisplayName();
        return new Operator(loginNo, row.getMchAccountNo(), name, row.getEmployeeCode());
    }

    @Override
    public String accountOfLogin(String merchantNo, String loginNo, String principal) {
        var rows = DataScopeContext.executeWithoutScope(() -> staffMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getEntityNo, merchantNo).eq(MchAccount::getStatus, MchAccount.ACTIVE)
                .eq(MchAccount::getLoginNo, loginNo)
                .orderByDesc(MchAccount::getIsOwner).orderByAsc(MchAccount::getId)));
        return rows.isEmpty() ? null : rows.getFirst().getMchAccountNo();
    }

    private MchAccount currentAccount(String principal) {
        if (principal == null || principal.isBlank()) return null;
        return DataScopeContext.executeWithoutScope(() -> staffMapper.selectOne(
                MerchantMemberships.active(principal, null).last("limit 1")));
    }

    @Override
    public String displayNameOf(String principal) {
        MchAccount a = currentAccount(principal);
        return a == null || a.getDisplayName() == null ? "" : a.getDisplayName();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void renameSelf(String principal, String displayName) {
        String name = displayName == null ? "" : displayName.trim();
        // 显示名不是登录凭证，但它会出现在订单/审计里：空的没意义，超长会撑破列表
        if (name.isEmpty() || name.length() > 20) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchAccount a = currentAccount(principal);
        if (a == null) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        ownership.lockEntityAndCheck("MAIN", a.getEntityNo());
        a.setDisplayName(name);
        MchAccount toSave = a;
        DataScopeContext.executeWithoutScope(() -> staffMapper.updateById(toSave));
    }

    // ---------------------------------------------------------------- 员工管理

    @Override
    public List<StaffVO> list(String merchantNo) {
        List<MchAccount> accounts = accounts(merchantNo);
        Map<String, String> storeNames = storeNames(merchantNo);
        Map<String, List<StoreRoleGrants.StoreRole>> byAccount = rolesOf(accounts).stream()
                .collect(Collectors.groupingBy(StoreRoleGrants.StoreRole::accountNo));
        var views = DataScopeContext.executeWithoutScope(() ->
                logins.views(accounts.stream().map(MchAccount::getLoginNo).toList()));
        Map<String, StaffVO.LinkedPersonnel> linked = linkedPersonnel(merchantNo);
        return accounts.stream().map(a -> toVO(a, byAccount, storeNames, views.get(a.getLoginNo()))
                .withLinkedPersonnel(linked.get(a.getMchAccountNo()))).toList();
    }

    /** 账号号 → 绑定的业务人员；停用、离职的也算占着，与绑定时的占用检查同一口径。 */
    private Map<String, StaffVO.LinkedPersonnel> linkedPersonnel(String merchantNo) {
        if (personnelMapper == null) return Map.of();
        return DataScopeContext.executeWithoutScope(() -> personnelMapper.selectList(
                        Wrappers.<MchPersonnel>lambdaQuery().eq(MchPersonnel::getEntityNo, merchantNo)
                                .isNotNull(MchPersonnel::getMchAccountNo))).stream()
                .collect(Collectors.toMap(MchPersonnel::getMchAccountNo, p -> new StaffVO.LinkedPersonnel(
                        p.getPersonnelNo(), p.getName(), p.getStatus(), p.getVersion()), (first, other) -> first));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO add(String merchantNo, String loginPhone, String displayName) {
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        /*
         * 按主体市场校验（商户App服务端能力清单 P0）。此前写死 \d{11}：台湾店主送 +886… 一律 10400，
         * 加不了员工。号码存进商家登录凭证时统一换算 E.164。
         */
        if (loginPhone == null || !validStaffPhone(loginPhone, marketOf(merchantNo))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchAccount existing = holder(merchantNo, accounts(merchantNo), PHONE, loginPhone);
        if (existing != null) {
            /*
             * 已存在就**把停用的重新启用**，而不是报「已存在」。
             * 店员离职再回来是常事；报错只会让店长去建一个带后缀的假号码，
             * 而那个假号码收不到验证码。
             */
            existing.setStatus(MchAccount.ACTIVE);
            if (existing.getEmployeeCode() == null) existing.setEmployeeCode(nextEmployeeCode(merchantNo));
            // 回来时顺手更新备注名：离职再回来常伴随「这次是小李不是小张」
            if (displayName != null && !displayName.isBlank()) {
                existing.setDisplayName(displayName.trim());
            }
            DataScopeContext.executeWithoutScope(() -> staffMapper.updateById(existing));
            // 对老板来说这就是「把人加回来」，所以记 STAFF_ADD 而不是 ENABLE ——
            // 审计要还原他做了什么，不是还原代码走了哪个分支
            log(merchantNo, existing.getMchAccountNo(), StaffAuditLogger.STAFF_ADD,
                    null, null, "重新启用已存在的员工 " + mask(loginPhone));
            return single(merchantNo, existing);
        }
        MchAccount a = newStaff(merchantNo, displayName, nextEmployeeCode(merchantNo), loginPhone, null);
        log(merchantNo, a.getMchAccountNo(), StaffAuditLogger.STAFF_ADD,
                null, null, "新增员工 " + mask(loginPhone));
        return single(merchantNo, a);
    }

    /**
     * 新员工：本主体登录人（老板代填的手机 / Email 记为未验证）＋ 成员行。登录资料不再写成员行
     * （{@code login_phone} 等列已冻结，TDD-商家端独立登录与员工帐号）。
     */
    private MchAccount newStaff(String merchantNo, String displayName, String employeeCode, String phone, String email) {
        String name = displayName == null || displayName.isBlank() ? null : displayName.trim();
        return DataScopeContext.executeWithoutScope(() -> {
            MchLogin login = logins.createForEntity(merchantNo, name);
            if (phone != null) logins.setContact(login.getLoginNo(), PHONE, phone, false);
            if (email != null) logins.setContact(login.getLoginNo(), EMAIL, email, false);
            MchAccount account = new MchAccount();
            account.setMchAccountNo(BizKey.next(BizKey.MERCHANT_STAFF));
            account.setEntityNo(merchantNo);
            account.setLoginNo(login.getLoginNo());
            account.setEmployeeCode(employeeCode);
            account.setIsOwner(false);
            // 不是主账号：主账号决定登录后默认进哪个主体，那是老板的位置
            account.setIsPrimary(false);
            account.setStatus(MchAccount.ACTIVE);
            account.setDisplayName(name);
            staffMapper.insert(account);
            return account;
        });
    }

    /** 本主体里登录手机 / Email 是这个号的成员行；号码认不出时为空（调用方另行校验格式） */
    private MchAccount holder(String merchantNo, List<MchAccount> members, String type, String value) {
        if (value == null) return null;
        java.util.Optional<MchLogin> login;
        try {
            login = DataScopeContext.executeWithoutScope(() -> logins.findByCredential(merchantNo, type, value));
        } catch (BizException unknownFormat) {
            return null;
        }
        return login.flatMap(l -> members.stream().filter(m -> l.getLoginNo().equals(m.getLoginNo())).findFirst())
                .orElse(null);
    }

    /** 成员行的登录人；早期没有登录人的行（迁移前建的测试数据）补建一个 */
    private MchLogin ensureLogin(MchAccount a) {
        return DataScopeContext.executeWithoutScope(() -> {
            if (a.getLoginNo() != null) {
                var found = logins.byNo(a.getLoginNo());
                if (found.isPresent()) return found.get();
            }
            MchLogin login = logins.createForEntity(a.getEntityNo(), a.getDisplayName());
            a.setLoginNo(login.getLoginNo());
            staffMapper.update(null, Wrappers.<MchAccount>lambdaUpdate().eq(MchAccount::getId, a.getId())
                    .set(MchAccount::getLoginNo, login.getLoginNo()));
            return login;
        });
    }

    private MerchantLoginService.View viewOf(MchAccount a) {
        var view = a.getLoginNo() == null ? null : DataScopeContext.executeWithoutScope(() -> logins.view(a.getLoginNo()));
        return view != null ? view
                : new MerchantLoginService.View(a.getLoginNo(), null, null, false, null, false, false, false);
    }

    private static String normalized(String type, String value) {
        return value == null ? null : MerchantLoginService.normalize(type, value);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO addWithLogin(String merchantNo, String loginPhone, String displayName,
                                String loginEmail, String employeeCode, String storeNo, String role) {
        if (employeeCode != null) EmployeeCodes.requireAssignable(employeeCode);
        if ((loginPhone == null && loginEmail == null)
                || (loginPhone != null && !loginPhone.matches(ai.neargo.shop.common.Phones.INTL_MOBILE))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        List<MchAccount> members = accounts(merchantNo);
        MchAccount byPhone = holder(merchantNo, members, PHONE, loginPhone);
        MchAccount byEmail = holder(merchantNo, members, EMAIL, loginEmail);
        if (byPhone != null && byEmail != null && byPhone != byEmail) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        MchAccount existing = byPhone != null ? byPhone : byEmail;
        if (employeeCode != null && members.stream().anyMatch(a -> a != existing && employeeCode.equals(a.getEmployeeCode()))) {
            throw EmployeeCodes.taken();
        }

        if (existing != null) {
            var view = viewOf(existing);
            if (Boolean.TRUE.equals(existing.getIsOwner())
                    || loginPhone != null && !normalized(PHONE, loginPhone).equals(view.phone())
                    || loginEmail != null && view.email() != null && !normalized(EMAIL, loginEmail).equals(view.email())
                    || employeeCode != null && existing.getEmployeeCode() != null && !employeeCode.equals(existing.getEmployeeCode())) {
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (loginEmail != null && view.email() == null) {
                // Adding a second sign-in method also grants the recipient access to all existing store roles.
                // Keep legacy phone accounts intact until a verified linking workflow is available.
                throw BizException.of(ErrorCode.CONFLICT);
            }
            if (existing.getEmployeeCode() == null) {
                String code = employeeCode != null ? employeeCode : nextEmployeeCode(merchantNo);
                if (code != null) {
                    existing.setEmployeeCode(code);
                    DataScopeContext.executeWithoutScope(() -> staffMapper.updateById(existing));
                    log(merchantNo, existing.getMchAccountNo(), StaffAuditLogger.STAFF_ADD,
                            null, null, "分配員工編號 " + code);
                }
            }
            if (storeNo != null && !MchAccount.ACTIVE.equals(existing.getStatus()))
                throw BizException.of(ErrorCode.CONFLICT);
            return storeNo == null ? single(merchantNo, existing)
                    : grantStore(merchantNo, existing.getMchAccountNo(), storeNo, role, true);
        }

        MchAccount account = newStaff(merchantNo, displayName,
                employeeCode != null ? employeeCode : nextEmployeeCode(merchantNo), loginPhone, loginEmail);
        log(merchantNo, account.getMchAccountNo(), StaffAuditLogger.STAFF_ADD, null, null, "新增員工");
        return storeNo == null ? single(merchantNo, account)
                : grantStore(merchantNo, account.getMchAccountNo(), storeNo, role, true);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO addStoreOnly(String merchantNo, String displayName, String employeeCode, String storeNo,
                                String role, String tempPassword, java.time.LocalDateTime tempExpiresAt,
                                String issuedBy) {
        if (storeNo == null || role == null || tempPassword == null) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (employeeCode != null) EmployeeCodes.requireAssignable(employeeCode);
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        if (employeeCode != null && accounts(merchantNo).stream().anyMatch(a -> employeeCode.equals(a.getEmployeeCode()))) {
            throw EmployeeCodes.taken();
        }
        MchAccount account = newStaff(merchantNo, displayName,
                employeeCode != null ? employeeCode : nextEmployeeCode(merchantNo), null, null);
        DataScopeContext.executeWithoutScope(() -> {
            logins.setPassword(account.getLoginNo(), tempPassword, issuedBy, true, tempExpiresAt);
            return null;
        });
        log(merchantNo, account.getMchAccountNo(), StaffAuditLogger.STAFF_ADD, null, null, "新增門店型員工");
        return grantStore(merchantNo, account.getMchAccountNo(), storeNo, role, true);
    }

    @Override
    public PasswordTarget passwordTarget(String merchantNo, String storeNo, String actorNo, String employeeCode) {
        if (storeNo == null || storeNo.isBlank() || actorNo == null || actorNo.isBlank()) throw notManageable();
        if (employeeCode == null || !employeeCode.matches("[0-9]{4,8}")) throw notManageable();
        var matches = DataScopeContext.executeWithoutScope(() ->
                staffMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                        .eq(MchAccount::getEntityNo, merchantNo)
                        .eq(MchAccount::getEmployeeCode, employeeCode)));
        if (matches.size() != 1) throw notManageable();
        var account = matches.getFirst();
        String no = account.getMchAccountNo();
        if (actorNo.equals(no) || !employeeCode.equals(account.getEmployeeCode())
                || !MchAccount.ACTIVE.equals(account.getStatus())) throw notManageable();
        requireManageable(account, false, storeNo);
        var login = DataScopeContext.executeWithoutScope(() -> logins.view(account.getLoginNo()));
        if (login == null || !login.storeOnly() || !"ACTIVE".equals(login.status())) throw notManageable();
        String name = account.getDisplayName();
        String masked = name == null || name.isBlank() ? "***" : name.substring(0, name.offsetByCodePoints(0, 1)) + "***";
        return new PasswordTarget(no, account.getEmployeeCode(), masked);
    }

    @Override
    public String tempPasswordTarget(String merchantNo, String mchAccountNo, boolean byOwner, String actorStoreNo) {
        // 范围与 A2 相同（表结构方案 §13-②）：本店非店长员工，不再限门店型
        MchAccount a = manageable(merchantNo, mchAccountNo, byOwner, actorStoreNo);
        if (!MchAccount.ACTIVE.equals(a.getStatus())) throw BizException.of(ErrorCode.CONFLICT);
        return a.getLoginNo();
    }

    /**
     * 管理员工登录资料的范围（A2 重设密码、临时密码、A3 改手机 / Email / 编号共用，表结构方案 §12.2）：
     * 目标是本主体的员工登录人（不是老板、不是全局登录人）；店长（{@code byOwner=false}）另要求对方在
     * {@code actorStoreNo} 有角色、且没有任何店长角色 —— 否则 70006 {@code TARGET_NOT_MANAGEABLE}。
     */
    private MchAccount manageable(String merchantNo, String mchAccountNo, boolean byOwner, String actorStoreNo) {
        return requireManageable(require(merchantNo, mchAccountNo), byOwner, actorStoreNo);
    }

    @Override
    public Map<String, String> localRoleNames(String entity, List<String> codes) {
        return roleGrants.localNames(entity, codes);
    }

    private MchAccount requireManageable(MchAccount a, boolean byOwner, String actorStoreNo) {
        boolean globalLogin = a.getLoginNo() != null && DataScopeContext.executeWithoutScope(
                () -> logins.byNo(a.getLoginNo()).map(MchLogin::global).orElse(false));
        if (Boolean.TRUE.equals(a.getIsOwner()) || globalLogin) throw notManageable();
        if (a.getLoginNo() == null) throw BizException.of(ErrorCode.CONFLICT);
        if (!byOwner) {
            var roles = rolesOf(List.of(a));
            boolean inStore = actorStoreNo != null && roles.stream().anyMatch(r -> actorStoreNo.equals(r.storeNo()));
            boolean manager = roles.stream().anyMatch(r -> MchStoreRole.MANAGER.equals(r.role()));
            if (!inStore || manager || roleGrants.hasManagerOrigin(a.getEntityNo(),
                    roles.stream().map(StoreRoleGrants.StoreRole::role).toList())) throw notManageable();
        }
        return a;
    }

    private static BizException notManageable() {
        return new ai.neargo.shop.common.BizDetailedException(ErrorCode.BIZ_ROLE_FORBIDDEN,
                Map.of("reason", "TARGET_NOT_MANAGEABLE"));
    }

    /** 不传密码时的预设密码；没配 → 400 {@code DEFAULT_PASSWORD_NOT_CONFIGURED} */
    private String defaultPassword() {
        return (defaults == null ? java.util.Optional.<String>empty() : defaults.get())
                .orElseThrow(() -> new ai.neargo.shop.common.BizDetailedException(ErrorCode.BAD_REQUEST,
                        Map.of("reason", "DEFAULT_PASSWORD_NOT_CONFIGURED")));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO create(String merchantNo, String loginPhone, String loginEmail, String displayName,
                          String employeeCode, String storeNo, String role, String password, String issuedBy) {
        String pwd = password != null ? password : defaultPassword();
        boolean mustChange = password == null;
        if (loginPhone == null && loginEmail == null) {
            // 门店型：只能用门店代码 + 员工编号 + 密码进这家店，门店与角色必填
            if (storeNo == null || role == null) throw BizException.of(ErrorCode.BAD_REQUEST);
            StaffVO vo = addStoreOnly(merchantNo, displayName, employeeCode, storeNo, role, pwd, null, issuedBy);
            if (!mustChange) {
                MchAccount a = require(merchantNo, vo.mchAccountNo());
                DataScopeContext.executeWithoutScope(() -> {
                    logins.setPassword(a.getLoginNo(), pwd, issuedBy, false, null);
                    return null;
                });
            }
            return single(merchantNo, require(merchantNo, vo.mchAccountNo()));
        }
        if (loginPhone != null && !validStaffPhone(loginPhone, marketOf(merchantNo))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 只有手机：沿用「已停用的重新启用」那条路
        StaffVO vo = loginEmail == null && employeeCode == null && storeNo == null
                ? add(merchantNo, loginPhone, displayName)
                : addWithLogin(merchantNo, loginPhone, displayName, loginEmail, employeeCode, storeNo, role);
        MchAccount a = require(merchantNo, vo.mchAccountNo());
        // 新建的员工设密码；已有的员工（重新加回来）只有老板明确给了密码才覆盖
        if (password != null || !viewOf(a).hasPassword()) {
            DataScopeContext.executeWithoutScope(() -> {
                logins.setPassword(a.getLoginNo(), pwd, issuedBy, mustChange, null);
                return null;
            });
        }
        return single(merchantNo, a);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO resetPassword(String merchantNo, String mchAccountNo, String password, boolean byOwner,
                                 String actorStoreNo, String issuedBy) {
        String pwd = password != null ? password : defaultPassword();
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        MchAccount a = manageable(merchantNo, mchAccountNo, byOwner, actorStoreNo);
        DataScopeContext.executeWithoutScope(() -> {
            logins.setPassword(a.getLoginNo(), pwd, issuedBy, password == null, null);
            return null;
        });
        kicked(mchAccountNo);
        log(merchantNo, mchAccountNo, StaffAuditLogger.STAFF_PWD_RESET, null, null,
                password == null ? "重設密碼為預設密碼（首次登入須改密）" : "重設密碼");
        return single(merchantNo, a);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO updateLogin(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                               String employeeCode, boolean byOwner, String actorStoreNo) {
        // 老板走原有检查（老板本人的成员行回 409 / 编号固定）；店长先过共用范围
        if (!byOwner) manageable(merchantNo, mchAccountNo, false, actorStoreNo);
        return updateLogin(merchantNo, mchAccountNo, loginPhone, loginEmail, employeeCode);
    }

    /** 员工本人（会话 MCH）的成员行；停用的不行 */
    private MchAccount self(String mchAccountNo) {
        MchAccount a = DataScopeContext.executeWithoutScope(() -> staffMapper.selectOne(Wrappers.<MchAccount>lambdaQuery()
                .eq(MchAccount::getMchAccountNo, mchAccountNo).last("LIMIT 1")));
        if (a == null || a.getLoginNo() == null || !MchAccount.ACTIVE.equals(a.getStatus())
                || Boolean.TRUE.equals(a.getIsOwner())) {
            throw BizException.of(ErrorCode.FORBIDDEN);
        }
        return a;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void changeOwnPassword(String mchAccountNo, String password, String keepToken) {
        MchAccount a = self(mchAccountNo);
        if (defaults != null && defaults.matches(password)) {
            throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.BAD_REQUEST,
                    Map.of("reason", "SAME_AS_DEFAULT_PASSWORD"));
        }
        DataScopeContext.executeWithoutScope(() -> {
            logins.setPassword(a.getLoginNo(), password, a.getMchAccountNo(), false, null);
            return null;
        });
        tokenStores.of(ai.neargo.shop.auth.Realm.MERCHANT).revokeUserExcept(mchAccountNo, keepToken);
        log(a.getEntityNo(), mchAccountNo, StaffAuditLogger.STAFF_PWD_RESET, null, null, "員工自行修改密碼");
    }

    @Override
    public String ownContactTarget(String mchAccountNo, String loginPhone, String loginEmail) {
        if ((loginPhone == null) == (loginEmail == null)) throw BizException.of(ErrorCode.BAD_REQUEST);
        MchAccount a = self(mchAccountNo);
        if (loginPhone != null && !validStaffPhone(loginPhone, marketOf(a.getEntityNo()))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        List<MchAccount> members = accounts(a.getEntityNo());
        MchAccount taken = loginPhone != null ? holder(a.getEntityNo(), members, PHONE, loginPhone)
                : holder(a.getEntityNo(), members, EMAIL, loginEmail);
        if (taken != null && !taken.getMchAccountNo().equals(mchAccountNo)) {
            throw BizException.of(ErrorCode.CONTACT_IN_USE);
        }
        return a.getEntityNo();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO setOwnContact(String mchAccountNo, String loginPhone, String loginEmail, String keepToken) {
        String merchantNo = ownContactTarget(mchAccountNo, loginPhone, loginEmail);
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        MchAccount a = self(mchAccountNo);
        var before = viewOf(a);
        // 员工本人收到了验证码：号码记为已验证
        DataScopeContext.executeWithoutScope(() -> {
            if (loginPhone != null) logins.setContact(a.getLoginNo(), PHONE, loginPhone, true);
            else logins.setContact(a.getLoginNo(), EMAIL, loginEmail, true);
            return null;
        });
        tokenStores.of(ai.neargo.shop.auth.Realm.MERCHANT).revokeUserExcept(mchAccountNo, keepToken);
        log(merchantNo, mchAccountNo, StaffAuditLogger.STAFF_CONTACT_CHANGE, null, null,
                loginPhone != null ? "員工自行修改手机号 " + mask(before.phone()) + " → " + mask(normalized(PHONE, loginPhone))
                        : "員工自行修改邮箱");
        return single(merchantNo, a);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void markTempPassword(String merchantNo, String mchAccountNo, java.time.LocalDateTime expiresAt,
                                 String issuedBy) {
        // 临时密码本身与到期时间由调用方写进登录人（setPassword mustChange）；这里踢会话、记审计
        require(merchantNo, mchAccountNo);
        kicked(mchAccountNo);
        log(merchantNo, mchAccountNo, StaffAuditLogger.STAFF_PWD_RESET, null, null, "重發臨時密碼");
    }

    @Override
    public String contactTarget(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail) {
        if ((loginPhone == null) == (loginEmail == null)
                || loginPhone != null && !loginPhone.matches(ai.neargo.shop.common.Phones.INTL_MOBILE)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        MchAccount a = require(merchantNo, mchAccountNo);
        if (a.getLoginNo() == null || !viewOf(a).storeOnly()) {
            throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", "NOT_STORE_ONLY"));
        }
        List<MchAccount> members = accounts(merchantNo);
        MchAccount taken = loginPhone != null ? holder(merchantNo, members, PHONE, loginPhone)
                : holder(merchantNo, members, EMAIL, loginEmail);
        if (taken != null && !taken.getMchAccountNo().equals(mchAccountNo)) {
            throw BizException.of(ErrorCode.CONTACT_IN_USE);
        }
        return a.getLoginNo();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO convertToContact(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail) {
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        String loginNo = contactTarget(merchantNo, mchAccountNo, loginPhone, loginEmail);
        // 员工当面告知了验证码：号码记为已验证，从此可用验证码登录
        DataScopeContext.executeWithoutScope(() -> {
            if (loginPhone != null) logins.setContact(loginNo, PHONE, loginPhone, true);
            else logins.setContact(loginNo, EMAIL, loginEmail, true);
            return null;
        });
        MchAccount a = require(merchantNo, mchAccountNo);
        log(merchantNo, mchAccountNo, StaffAuditLogger.STAFF_CONTACT_CHANGE, null, null,
                "轉為聯絡型：" + (loginPhone != null ? "手机号 " + mask(loginPhone) : "邮箱"));
        return single(merchantNo, a);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO setStatus(String merchantNo, String mchAccountNo, boolean active) {
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        MchAccount a = require(merchantNo, mchAccountNo);
        /*
         * 老板不能被停用：停掉之后这个主体没有人能管，恢复要平台介入。
         * 一个能把自己锁在门外的按钮不该存在。
         */
        if (Boolean.TRUE.equals(a.getIsOwner()) && !active) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        a.setStatus(active ? MchAccount.ACTIVE : MchAccount.DISABLED);
        DataScopeContext.executeWithoutScope(() -> staffMapper.updateById(a));
        if (!active) {
            /*
             * **停用要踢掉在线会话。**
             *
             * 只改状态的话，他手里那个令牌在 30 天过期之前照常能用 ——
             * 而按下停用的老板以为立刻生效了。运营端（OpsServiceImpl）与 C 端
             * （UserServiceImpl）早就这么做了，**只有 B 端一直没有**。
             *
             * 会话进库之后还有第二道：MerchantIdentityLoader 每请求都查 status，
             * 停用的账号下一个请求就 401。两道都要 —— 那道依赖 token-store=db，
             * 而它今天还没开。
             */
            kicked(mchAccountNo);
        }
        log(merchantNo, mchAccountNo,
                active ? StaffAuditLogger.STAFF_ENABLE : StaffAuditLogger.STAFF_DISABLE, null, null,
                // 停用不删门店授权，日志里点明 —— 否则事后会以为权限已经收回了
                active ? "启用员工" : "停用员工（门店授权保留）");
        return single(merchantNo, a);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO updateLogin(String merchantNo, String mchAccountNo, String loginPhone, String loginEmail,
                               String employeeCode) {
        if (loginPhone == null && loginEmail == null && employeeCode == null
                || loginPhone != null && !loginPhone.matches(ai.neargo.shop.common.Phones.INTL_MOBILE)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        ownership.lockEntityAndCheck("MAIN", merchantNo);
        MchAccount a = require(merchantNo, mchAccountNo);
        if (Boolean.TRUE.equals(a.getIsOwner())) {
            // 老板固定 1001，编号不能改（19 号方案 A8：70006）；其余登录方式老板走自己的帐号设置
            if (employeeCode != null) {
                throw new ai.neargo.shop.common.BizDetailedException(ErrorCode.BIZ_ROLE_FORBIDDEN,
                        java.util.Map.of("reason", "OWNER_EMPLOYEE_CODE_FIXED"));
            }
            throw BizException.of(ErrorCode.CONFLICT);
        }
        if (employeeCode != null) EmployeeCodes.requireAssignable(employeeCode);
        // 与加员工同一套唯一性：本主体内任一登录方式不能撞到别人
        List<MchAccount> members = accounts(merchantNo);
        for (MchAccount other : java.util.Arrays.asList(holder(merchantNo, members, PHONE, loginPhone),
                holder(merchantNo, members, EMAIL, loginEmail))) {
            if (other != null && !other.getMchAccountNo().equals(mchAccountNo)) throw BizException.of(ErrorCode.CONFLICT);
        }
        if (employeeCode != null && members.stream().anyMatch(o -> !o.getMchAccountNo().equals(mchAccountNo)
                && employeeCode.equals(o.getEmployeeCode()))) {
            throw EmployeeCodes.taken();
        }
        MchLogin login = ensureLogin(a);
        var before = viewOf(a);
        String phone = normalized(PHONE, loginPhone);
        String email = normalized(EMAIL, loginEmail);
        java.util.List<String> changes = new java.util.ArrayList<>();
        // 老板代填、免验证码（A3）：号码记为未验证，员工收到验证码登录或找回密码时才转为已验证
        if (phone != null && !phone.equals(before.phone())) {
            changes.add("手机号 " + mask(before.phone()) + " → " + mask(phone));
            DataScopeContext.executeWithoutScope(() -> { logins.setContact(login.getLoginNo(), PHONE, phone, false); return null; });
        }
        if (email != null && !email.equals(before.email())) {
            changes.add("邮箱");
            DataScopeContext.executeWithoutScope(() -> { logins.setContact(login.getLoginNo(), EMAIL, email, false); return null; });
        }
        boolean identityChanged = !changes.isEmpty();
        if (employeeCode != null && !employeeCode.equals(a.getEmployeeCode())) {
            changes.add("員工編號 " + employeeCode);
            a.setEmployeeCode(employeeCode);
            DataScopeContext.executeWithoutScope(() -> staffMapper.updateById(a));
        }
        if (changes.isEmpty()) {
            return single(merchantNo, a);
        }
        if (identityChanged) {
            kicked(mchAccountNo);
        }
        log(merchantNo, mchAccountNo, StaffAuditLogger.STAFF_LOGIN_CHANGE, null, null,
                "修改登录方式：" + String.join("、", changes));
        return single(merchantNo, a);
    }

    /**
     * 踢掉这个员工的在线会话。
     *
     * <p><b>只在「停用」时调，不在「改门店授权」时调</b> ——
     * 门店归属由 {@code BizIdentityResolver} 每请求现算（按 {@code X-Store-No} 校验），
     * 改了下一个请求就生效，不需要打断他。
     * 停用不一样：那是「这个人不该再进来」，而身份是不是还有效，
     * 在 token-store 还没切库的今天只有踢会话这一条路。
     */
    private void kicked(String mchAccountNo) {
        /*
         * **踢 MERCHANT 池，不是 CONSUMER 池。**
         *
         * A7 之前店员会话发的是 ctk_、落在 C 端池，所以这里写 CONSUMER 是对的。
         * A7 把它改成 btk_ 之后，这一行**变成了一次空吊销** —— 不报错、不记日志，
         * 「停用店员」照常返回成功，而那个人的 App 还能继续下单发货。
         * 停用是安全动作，它失败时必须是显式的，而这一版的失败方式是彻底无声。
         *
         * 两个池都踢：一个人可能既是店员（MCH 主体）又用同号开过自己的店（USR 主体），
         * 而 revokeUser 对不存在的主体是无害的空操作。
         */
        tokenStores.of(ai.neargo.shop.auth.Realm.MERCHANT).revokeUser(mchAccountNo);
        tokenStores.of(ai.neargo.shop.auth.Realm.CONSUMER).revokeUser(mchAccountNo);
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public StaffVO grantStore(String merchantNo, String mchAccountNo, String storeNo,
                              String role, boolean granted) {
        MchAccount a = require(merchantNo, mchAccountNo);
        // 只能授权本主体的门店 —— 否则就是把别人的店交给自己的员工。
        // 先判存在再加锁：锁检查对别家的店报 CONFLICT，等于确认这个号存在
        if (!storeNames(merchantNo).containsKey(storeNo)) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        ownership.lockAndCheck("MAIN", merchantNo, storeNo);
        /*
         * 角色必须是**这家商家可用的**角色（V71 起含自定义）。
         *
         * <p>此前这里判的是 {@code MchStoreRole.GRANTABLE} 那张写死的五元组 ——
         * 自定义角色一上来，授权就全被这行挡住了，而报的是「参数有误」，
         * 老板刚建完角色转头就用不了，且看不出为什么。
         *
         * <p><b>OWNER 授不出去</b>：老板不在 mch_store_role 里，
         * 把它当角色授给别人等于凭空造一个第二老板。
         *
         * <p>空角色由入参校验挡（{@code GrantReq.role @NotBlank}）；
         * 加员工顺带授权那条路传进来的空角色查不到定义，下面「可用角色」一样拒。
         */
        if (MchStoreRole.OWNER_CODE.equalsIgnoreCase(role)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 用 selectList 判有无而不是 exists()：后者生成 SELECT EXISTS(...)，
        // 数据域拦截器改写它时会翻车（表现是 10500，而不是一句「角色不存在」）
        var definitions = DataScopeContext.executeWithoutScope(() ->
                roleDefMapper.selectList(Wrappers.<ai.neargo.shop.merchant.entity.MchRole>lambdaQuery()
                        .in(ai.neargo.shop.merchant.entity.MchRole::getEntityNo,
                                roleGrants.roleOwners(merchantNo))
                        .eq(ai.neargo.shop.merchant.entity.MchRole::getRoleCode, role)
                        .last("limit 1 for update")));
        if (granted && definitions.isEmpty()) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }

        /*
         * **增量式：这一次只动这一个角色**（V18 起一人一店可多角色）。
         *
         * 原先是覆盖式（查出这家店那一行、改它的 role）。多角色下那是错的 ——
         * 老板想「再加一个配送员」，结果把「店员」冲掉了，而且不报错。
         * 撤销同理：只删这一个角色的那一行，不碰别的。
         */
        // 门店角色是授权表的 ROLE 行（原 mch_store_role，TDD-平台基础库换表 第 2 步 G）
        boolean held = roleGrants.has(mchAccountNo, storeNo, role);
        // 授权行上记谁动的（带前缀的操作人编号，与管理授权同一口径）
        String actor = SecurityUtils.currentUser()
                .map(u -> (u.subjectKind() == ai.neargo.auth.store.SubjectKind.USR ? "USER:" : "MCH:") + u.userNo())
                .orElse("SYSTEM");

        if (!granted) {
            // 撤销。**撤到一个不剩 = 从这家店移除他**
            if (held) {
                roleGrants.revoke(storeNo, mchAccountNo, role, actor);
                // 只有真撤了才记。撤销一个他本来就没有的角色是空操作
                log(merchantNo, mchAccountNo, StaffAuditLogger.ROLE_REVOKE, storeNo, role,
                        "撤销 " + storeNames(merchantNo).get(storeNo) + " 的 "
                                + roleName(merchantNo, role));
            }
            return single(merchantNo, a);
        }
        // 已经有了就什么都不做 —— 重复授予是幂等的；撤过的同一行重新生效，不长第二行（唯一键）
        if (!held) {
            var definition = definitions.getFirst();
            if ("@SYSTEM".equals(definition.getEntityNo())) {
                if (catalog == null || !definition.getRoleCode().equals(role)) {
                    throw BizException.of(ErrorCode.FORBIDDEN);
                }
                catalog.requireAssignable(storePolicy.forStore(storeNo), merchantNo, role);
            }
            roleGrants.grant(storeNo, mchAccountNo, role, actor);
            log(merchantNo, mchAccountNo, StaffAuditLogger.ROLE_GRANT, storeNo, role,
                    "授予 " + storeNames(merchantNo).get(storeNo) + " 的 "
                            + roleName(merchantNo, role));
        }
        return single(merchantNo, a);
    }

    @Override
    public List<ai.neargo.shop.merchant.dto.StaffLogVO> logs(String merchantNo,
                                                             String targetAccountNo) {
        /*
         * **必须显式按 entity_no 过滤** —— mch_staff_log 没有注册数据域
         * （理由见 V68 的注释：门店维度对员工表没有意义）。
         * 未注册的表不会被自动收窄，漏掉这个条件就是把别家商家的授权记录发出去，
         * 而且不报错。
         */
        // 记录在统一审计里，按主体一条流（StaffAuditLogger.target）：读的时候只取本主体，不会串到别家
        List<StaffAuditLogger.Entry> rows = audit.read(merchantNo, targetAccountNo);
        if (rows.isEmpty()) {
            return List.of();
        }

        /*
         * 账号号 → 脱敏手机号。老板认得出「尾号 3456 那个」，认不出 SF2026…
         *
         * **不能用 Collectors.toMap** ——「手机号为空」是真实存在的状态：
         * 老板的 mch_account 是入驻时建的，login_phone 一直是 NULL（他走消费者账号登录）。
         * 而 toMap 对 null 值直接抛 NPE，表现是整个接口 500。
         * 这一条单测与 mock 都没抓到：两边造的数据里每个人都有手机号。
         */
        Map<String, String> phones = new java.util.HashMap<>();
        for (MchAccount a : accounts(merchantNo)) {
            // **优先姓名** —— 审计是给三个月后的人看的，那时一串号码说明不了任何事；
            // 没填姓名才退到脱敏号（日志是长期留存的文本，那里不需要完整号码）
            String label = labelOf(a);
            phones.put(a.getMchAccountNo(), label);
            /*
             * **两种键都要能查到**。写日志时存的是当前登录身份的 `userNo`
             * （`StaffAuditLogger.write` 里的 `LoginUser::userNo`），而这张表的键是
             * `mchAccountNo` —— 两个键永远对不上，于是**每一条日志的操作人都是 null**。
             *
             * 而 VO 上写着「取不到当前身份时为空」，于是这个 null 被读成
             * 「当时没取到身份」，真相是键不匹配：B-11.10.3 要的「谁干的」
             * 从上线起就没有一条记下来过（实测 17 条，actor 非空 0 条）。
             *
             * 老板尤其明显：他的 `mch_account.user_no` 有值而 `login_phone` 是 NULL，
             * 而绝大多数授权操作都是他做的。
             */
            // 新日志的操作人是商家登录人号；迁移前的旧日志是会员号（成员行冻结的 user_no 仍可对上）
            if (a.getLoginNo() != null) phones.put(a.getLoginNo(), label);
            if (a.getUserNo() != null && !a.getUserNo().isBlank()) {
                phones.putIfAbsent(a.getUserNo(), label);
            }
        }
        Map<String, String> storeNames = storeNames(merchantNo);

        return rows.stream().map(r -> new ai.neargo.shop.merchant.dto.StaffLogVO(
                r.actor() == null ? null : phones.get(r.actor()),
                r.targetAccountNo() == null ? null : phones.get(r.targetAccountNo()),
                r.action(),
                r.storeNo() == null ? null
                        : storeNames.getOrDefault(r.storeNo(), r.storeNo()),
                r.role(), r.detail(), r.at())).toList();
    }

    // ------------------------------------------------------------------ 审计（B-11.10.3）

    /** 审计写入交给共享组件 —— 角色定义的变更也走它（V71），两处一套口径 */
    private void log(String merchantNo, String targetAccountNo, String action,
                     String storeNo, String role, String detail) {
        audit.staff(merchantNo, targetAccountNo, action, storeNo, role, detail);
    }


    // ------------------------------------------------------------ account self-service

    @Override
    public List<String> ownedEntityNos(String loginNo) {
        if (loginNo == null || loginNo.isBlank()) return List.of();
        return DataScopeContext.executeWithoutScope(() -> staffMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                        .eq(MchAccount::getLoginNo, loginNo).eq(MchAccount::getIsOwner, true)
                        .eq(MchAccount::getStatus, MchAccount.ACTIVE)))
                .stream().map(MchAccount::getEntityNo).distinct().toList();
    }

    @Override
    public List<String> ownedStoreNos(String loginNo) {
        List<String> entities = ownedEntityNos(loginNo);
        if (entities.isEmpty()) return List.of();
        return DataScopeContext.executeWithoutScope(() -> storeMapper.selectList(Wrappers.<MchStore>lambdaQuery()
                        .in(MchStore::getEntityNo, entities)))
                .stream().map(MchStore::getStoreNo).distinct().toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.PLATFORM_TX_MANAGER)
    public void retireOwner(String loginNo) {
        List<String> stores = ownedStoreNos(loginNo);
        List<MchAccount> rows = DataScopeContext.executeWithoutScope(() ->
                staffMapper.selectList(Wrappers.<MchAccount>lambdaQuery().eq(MchAccount::getLoginNo, loginNo)));
        for (MchAccount a : rows) {
            if (!MchAccount.ACTIVE.equals(a.getStatus())) continue;
            a.setStatus(MchAccount.DISABLED);
            DataScopeContext.executeWithoutScope(() -> staffMapper.updateById(a));
            kicked(a.getMchAccountNo());
        }
        if (!stores.isEmpty()) {
            DataScopeContext.executeWithoutScope(() -> storeMapper.update(null, Wrappers.<MchStore>lambdaUpdate()
                    .in(MchStore::getStoreNo, stores).eq(MchStore::getStatus, MchStore.ACTIVE)
                    .set(MchStore::getStatus, MchStore.DISABLED).setSql("version = version + 1")));
        }
    }

    // ------------------------------------------------------------------ 内部

    private List<MchAccount> accounts(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() ->
                staffMapper.selectList(Wrappers.<MchAccount>lambdaQuery()
                        .eq(MchAccount::getEntityNo, merchantNo)
                        // 老板排最前：列表第一眼要能看出谁是老板
                        .orderByDesc(MchAccount::getIsOwner)
                        .orderByAsc(MchAccount::getId)));
    }

    /** 账号号对不上主体一律 404，**不要 403** —— 403 等于确认这个号存在。 */
    private MchAccount require(String merchantNo, String mchAccountNo) {
        return accounts(merchantNo).stream()
                .filter(a -> a.getMchAccountNo().equals(mchAccountNo))
                .findFirst()
                .orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
    }

    /**
     * 角色码 → 显示名（「店长」而不是 {@code MANAGER}）。
     *
     * <p>审计这行字是<b>给老板看的</b>，而他从来没见过角色码 ——
     * 自定义角色更甚：那边的码是 {@code R-…} 一串生成的业务键，
     * 写进日志等于这条记录三个月后没人读得懂。
     *
     * <p>查不到就退回码本身：角色被删掉之后日志还得留着，
     * 留一个码总比留一句「授予了 的 」强。
     */
    private String roleName(String merchantNo, String role) {
        return DataScopeContext.executeWithoutScope(() ->
                        roleDefMapper.selectList(
                                Wrappers.<ai.neargo.shop.merchant.entity.MchRole>lambdaQuery()
                                        .in(ai.neargo.shop.merchant.entity.MchRole::getEntityNo,
                                                roleGrants.roleOwners(merchantNo))
                                        .eq(ai.neargo.shop.merchant.entity.MchRole::getRoleCode, role)
                                        .last("limit 1")))
                .stream().findFirst()
                .map(ai.neargo.shop.merchant.entity.MchRole::getName)
                .filter(n -> n != null && !n.isBlank())
                .orElse(role);
    }

    private Map<String, String> storeNames(String merchantNo) {
        return DataScopeContext.executeWithoutScope(() ->
                        storeMapper.selectList(Wrappers.<MchStore>lambdaQuery()
                                .eq(MchStore::getEntityNo, merchantNo)))
                .stream().collect(Collectors.toMap(MchStore::getStoreNo,
                        s -> s.getName() == null ? s.getStoreNo() : s.getName()));
    }

    private List<StoreRoleGrants.StoreRole> rolesOf(List<MchAccount> accounts) {
        return roleGrants.ofAccounts(accounts.stream().map(MchAccount::getMchAccountNo).toList());
    }

    private StaffVO single(String merchantNo, MchAccount a) {
        return toVO(a, rolesOf(List.of(a)).stream()
                        .collect(Collectors.groupingBy(StoreRoleGrants.StoreRole::accountNo)),
                storeNames(merchantNo), viewOf(a));
    }

    /**
     * 审计日志里怎么称呼一个人。**优先姓名** —— 审计是给三个月后的人看的，
     * 那时一串号码说明不了任何事；没填姓名才退到脱敏号
     * （日志长期留存，那里不需要完整号码）。
     *
     * <p><b>老板要单独兜底</b>：他的 `mch_account` 是入驻时建的，
     * `display_name` 与 `login_phone` <b>两列都是 NULL</b>（他走消费者账号登录），
     * 于是标签算出来是空字符串 —— 而绝大多数授权操作都是他做的，
     * 结果是整张日志表上「谁干的」全是空白。
     */
    private String labelOf(MchAccount a) {
        if (a.getDisplayName() != null && !a.getDisplayName().isBlank()) {
            return a.getDisplayName();
        }
        String masked = mask(viewOf(a).phone());
        if (masked != null && !masked.isBlank()) {
            return masked;
        }
        // 「店主」而不是账号号：老板认得出前者，SF2026… 谁也认不出
        return Boolean.TRUE.equals(a.getIsOwner()) ? "店主" : a.getMchAccountNo();
    }

    private StaffVO toVO(MchAccount a, Map<String, List<StoreRoleGrants.StoreRole>> byAccount,
                         Map<String, String> storeNames, MerchantLoginService.View login) {
        List<StaffVO.StoreRoleVO> roles = byAccount.getOrDefault(a.getMchAccountNo(), List.of())
                .stream()
                .map(r -> new StaffVO.StoreRoleVO(r.storeNo(),
                        storeNames.getOrDefault(r.storeNo(), r.storeNo()), r.role()))
                .toList();
        /*
         * **手机号不脱敏**（2026-08-12 拍板）。
         *
         * 之前脱敏的理由是「一份可导出的通讯录」，但那条理由在这里站不住：
         * 手机号<b>就是员工的登录用户名</b> —— 老板要核对「他是用哪个号登录的」、
         * 要在人换号时改，脱敏之后这两件事都做不了，而号码本来就是老板自己填进去的。
         *
         * 姓名（displayName）是另一件事：它是认人的，不是身份。两者都要。
         */
        // 登录资料取自商家登录人（老板是他的全局登录人）；accountKind 由有没有手机 / Email 推出
        String phone = login == null ? null : ai.neargo.shop.common.PhoneRegions.local(login.phone());
        String email = login == null ? null : login.email();
        boolean storeOnly = login != null && login.storeOnly() && !Boolean.TRUE.equals(a.getIsOwner());
        return new StaffVO(a.getMchAccountNo(), a.getDisplayName(), phone,
                Boolean.TRUE.equals(a.getIsOwner()), a.getStatus(), roles,
                email, a.getEmployeeCode(), login != null && login.emailVerified(),
                storeOnly ? MchAccount.KIND_STORE_ONLY : MchAccount.KIND_CONTACT,
                login != null && login.mustChangePassword());
    }

    /**
     * 手机号脱敏 —— <b>只用于审计文案</b>。
     *
     * <p>档案里的号码不脱敏（见 {@code toVO}：那是登录用户名，老板要能核对）；
     * 但日志是一行会被长期留存、可能被导出的文本，
     * 它要回答的是「谁把谁改成了什么」，不需要一个完整号码。
     */
    private String mask(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }
}
