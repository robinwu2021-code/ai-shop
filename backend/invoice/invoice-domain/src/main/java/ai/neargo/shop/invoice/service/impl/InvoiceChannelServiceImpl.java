package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.ActivateCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.gateway.AccountCapability;
import ai.neargo.shop.invoice.gateway.CredentialField;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import ai.neargo.shop.invoice.gateway.InvoiceGateways;
import ai.neargo.shop.invoice.gateway.ProviderException;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.RegimeProfileMapper;
import ai.neargo.shop.invoice.regime.InvoiceRegimes;
import ai.neargo.shop.invoice.regime.tw.TwQrCipher;
import ai.neargo.shop.invoice.service.ChannelAccountStatus;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 开票通道：通道账户与当前路由，全部在发票库（平台服务库）。
 *
 * <p>商家直接开通，不设申请与审核（TDD-B端接口新分库10500修复 D3，用户 2026-12-04）：
 * {@link #createAccount} 建 {@code PENDING} 账户 → {@link #submitCredentials} 向厂商核验凭据，
 * 通过后在一个发票库事务里启用并设为当前。原来写主库的申请三张表、账户历史版、路由事件都不再读写 ——
 * 新分库的主库没有它们；谁在何时开通 / 切换，等统一审计接上后记在那里。
 */
@Service
public class InvoiceChannelServiceImpl implements InvoiceChannelService {

    /** 核验过凭据的账户（版本号从 1 起）：开票、上传、历史发票只认它们。 */
    private static final String ACCOUNT_SNAPSHOT = """
            SELECT * FROM ivc_channel_account
             WHERE tenant_no=? AND entity_no=? AND environment=? AND current_revision>0
            """;

    /** 本主体在本环境的全部账户，含还没提交凭据的 {@code PENDING}。 */
    private static final String ACCOUNT_ROWS = """
            SELECT * FROM ivc_channel_account WHERE tenant_no=? AND entity_no=? AND environment=?
            """;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate invoiceTx;
    private final RegimeProfileMapper profiles;
    private final InvoiceGatewayPolicy gatewayPolicy;
    private final InvoiceGateways gateways;
    private final InvoiceRegimes regimes;
    private final InvoiceProviderAccounts credentials;
    private final ObjectProvider<SecretVault> vault;
    private final String environment;

    /** 发票资格拦截（台湾发票 P1 S8）；没装配时不拦（单测手工装配） */
    @Autowired(required = false)
    private InvoiceEligibilityGuard eligibility;

    public InvoiceChannelServiceImpl(@Qualifier(ModuleDataSources.INVOICE_DATA_SOURCE) DataSource dataSource,
            @Qualifier(ModuleDataSources.INVOICE_TX_MANAGER) PlatformTransactionManager invoiceTransactions,
            RegimeProfileMapper profiles, InvoiceGatewayPolicy gatewayPolicy,
            InvoiceGateways gateways, InvoiceRegimes regimes, InvoiceProviderAccounts credentials,
            ObjectProvider<SecretVault> vault,
            @Value("${shop.invoice.channel.environment:}") String environment) {
        // 账户、路由是手写 SQL，必须和发票的 Mapper 落在同一个库、同一个事务里
        this.jdbc = new JdbcTemplate(dataSource);
        this.invoiceTx = new TransactionTemplate(invoiceTransactions);
        this.profiles = profiles;
        this.gatewayPolicy = gatewayPolicy;
        this.gateways = gateways;
        this.regimes = regimes;
        this.credentials = credentials;
        this.vault = vault;
        this.environment = environment;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public AccountView createAccount(Scope scope, CreateAccountCommand command) {
        requireEnvironment();
        requireEligible(scope);
        gatewayPolicy.requireSelectable(command.regimeCode(), command.channelCode());
        var profile = profile(scope.tenantNo(), scope.entityNo(), command.regimeCode(), true);
        String accountCode = accountCode(command.channelCode(), profile.getSellerTaxId(), command.accountCode());
        var existing = first(jdbc.query(ACCOUNT_ROWS + " AND regime_code=? AND channel_code=? FOR UPDATE", ACCOUNT,
                scope.tenantNo(), scope.entityNo(), environment, command.regimeCode(), command.channelCode()));
        if (existing.isPresent()) {
            if (!accountCode.equals(existing.get().profile().getProviderAccountCode())) throw conflict();
            return existing.get().view();
        }
        String accountNo = number("ICB");
        try {
            jdbc.update("""
                    INSERT INTO ivc_channel_account
                      (tenant_no,entity_no,account_no,regime_code,channel_code,environment,seller_tax_id,
                       provider_account_code,current_revision,status,created_by,created_at)
                    VALUES (?,?,?,?,?,?,?,?,0,?,?,?)
                    """, scope.tenantNo(), scope.entityNo(), accountNo, command.regimeCode(), command.channelCode(),
                    environment, profile.getSellerTaxId(), accountCode, ChannelAccountStatus.PENDING.name(),
                    scope.actorNo(), now());
        } catch (DuplicateKeyException taken) {
            // 厂商账号已被别的主体或别的税制占用（唯一键：租户 + 厂商 + 环境 + 厂商账号）
            throw conflict();
        }
        return account(scope, accountNo, ACCOUNT_ROWS, false).view();
    }

    /**
     * 先读账户、向厂商核验（不持锁）；通过后在发票库一个事务里锁账户与税制行、确认未被并发改过，
     * 换上凭据、启用、设为当前。核验失败账户保持原状态。
     */
    @Override
    public RouteView submitCredentials(Scope scope, String accountNo, CredentialsCommand command) {
        requireEnvironment();
        var staged = account(scope, accountNo, ACCOUNT_ROWS, false);
        var replay = replayedRoute(scope, staged.view(), accountNo, command.expectedRouteVersion());
        if (replay.isPresent()) return replay.get();
        requireEligible(scope);
        gatewayPolicy.requireSelectable(staged.view().regimeCode(), staged.view().channelCode());
        var capability = gateways.capability(staged.view().channelCode(), AccountCapability.class)
                .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED, "verify_account"));
        var merchant = new ProviderAccount(staged.profile().getProviderAccountCode(), command.user(),
                command.password());
        AccountCapability.ProviderOffice office;
        try {
            office = capability.verify(merchant);
        } catch (ProviderException ex) {
            throw BizException.of(ErrorCode.INVOICE_PROVIDER_REJECTED, ex.kind().name());
        }
        if (!staged.view().sellerTaxId().equals(office.taxId()))
            throw BizException.of(ErrorCode.INVOICE_PROVIDER_REJECTED, "tax_id_mismatch");

        return invoiceTx.execute(tx -> {
            var locked = account(scope, accountNo, ACCOUNT_ROWS, true);
            var again = replayedRoute(scope, locked.view(), accountNo, command.expectedRouteVersion());
            if (again.isPresent()) return again.get();
            if (locked.view().currentRevision() != staged.view().currentRevision()) throw conflict();
            var profile = profile(scope.tenantNo(), scope.entityNo(), locked.view().regimeCode(), true);
            if (!profile.getSellerTaxId().equals(locked.view().sellerTaxId())) throw state();
            long id = jdbc.queryForObject("SELECT id FROM ivc_channel_account WHERE tenant_no=? AND account_no=?",
                    Long.class, scope.tenantNo(), accountNo);
            byte[] qr = TwQrCipher.parseKey(office.qrKey());
            if (qr == null) qr = TwQrCipher.parseKey(command.qrAesKeyHex());
            Long qrRef = null;
            if (qr != null) {
                var storage = vault.getIfAvailable();
                if (storage == null) throw BizException.of(ErrorCode.INVOICE_KEY_UNAVAILABLE);
                qrRef = storage.seal(new KeyOwner(SecretNamespace.PLATFORM, "INVOICE_CHANNEL_QR", id), qr).blobId();
            }
            long secretRef = credentials.sealChannel(id, command.user(), command.password());
            jdbc.update("""
                    UPDATE ivc_channel_account
                       SET current_revision=current_revision+1, sec_key_id=?, qr_sec_key_id=?, status=?,
                           updated_by=?, updated_at=?
                     WHERE id=?
                    """, String.valueOf(secretRef), qrRef == null ? null : String.valueOf(qrRef),
                    ChannelAccountStatus.ACTIVE.name(), scope.actorNo(), now(), id);
            return setCurrent(scope, profile, accountNo, command.rangeNo(), command.expectedRouteVersion());
        });
    }

    /** 当前路由已是这个账户、版本恰好是期望值 + 1：同一请求的重放，原样返回。 */
    private Optional<RouteView> replayedRoute(Scope scope, AccountView account, String accountNo,
            long expectedRouteVersion) {
        if (!ChannelAccountStatus.ACTIVE.name().equals(account.status())) return Optional.empty();
        var profile = profile(scope.tenantNo(), scope.entityNo(), account.regimeCode(), false);
        return route(profile).filter(r -> r.activeAccountNo().equals(accountNo)
                && r.routeVersion() == expectedRouteVersion + 1);
    }

    /** 厂商侧商家代号：厂商按卖方税号派生的，取税制行的税号；其余按厂商声明的格式校验。 */
    private String accountCode(String channelCode, String sellerTaxId, String given) {
        var field = gateways.find(channelCode).orElseThrow().profile()
                .credential(CredentialField.Slot.ACCOUNT_CODE);
        String code = given;
        if (field != null && field.derivedFrom() == CredentialField.Derived.SELLER_TAX_ID) {
            if (code != null && !sellerTaxId.equals(code))
                throw BizException.of(ErrorCode.INVOICE_PROVIDER_ACCOUNT_INVALID, field.labelKey());
            code = sellerTaxId;
        }
        if (code == null || code.isBlank()
                || (field != null && field.pattern() != null && !code.matches(field.pattern())))
            throw BizException.of(ErrorCode.INVOICE_PROVIDER_ACCOUNT_INVALID, "accountCode");
        return code;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public RouteView activate(Scope scope, ActivateCommand command) {
        requireEnvironment();
        var snapshot = account(scope, command.accountNo());
        var profile = profile(scope.tenantNo(), scope.entityNo(), snapshot.view().regimeCode(), true);
        var replay = route(profile).filter(r -> r.activeAccountNo().equals(command.accountNo())
                && r.routeVersion() == command.expectedRouteVersion() + 1);
        if (replay.isPresent()) return replay.get();
        requireEligible(scope);
        if (!ChannelAccountStatus.ACTIVE.name().equals(snapshot.view().status())) throw state();
        if (!profile.getSellerTaxId().equals(snapshot.view().sellerTaxId())) throw state();
        return setCurrent(scope, profile, command.accountNo(), command.rangeNo(), command.expectedRouteVersion());
    }

    /** 设为当前：校验并绑号段、路由版本 + 1。调用方已锁税制行、在发票库事务里。 */
    private RouteView setCurrent(Scope scope, IvcRegimeProfile profile, String accountNo, String rangeNo,
            long expectedRouteVersion) {
        long current = route(profile).map(RouteView::routeVersion).orElse(0L);
        if (current != expectedRouteVersion) throw conflict();
        String currentPeriod = regimes.require(profile.getRegimeCode()).periodOf(Instant.now());
        var range = first(jdbc.query("""
                SELECT channel_account_no, start_no, next_no, allocation_owner FROM ivc_number_range
                 WHERE tenant_no=? AND entity_no=? AND regime_code=? AND range_no=?
                   AND period_code=? AND status='ACTIVE' AND next_no <= end_no FOR UPDATE
                """, (rs, i) -> new AccountRange(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getString(4)),
                scope.tenantNo(), scope.entityNo(), profile.getRegimeCode(), rangeNo, currentPeriod))
                .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_RANGE_INVALID));
        String other = range.accountNo();
        boolean unused = range.start() == range.next();
        // 手动登记、没用过的号段可以改绑到新账户：登记时自动归给了当时使用中的账户（台湾发票 P1 S13），
        // 换账户时先登记新号段再切换，这一段还没开过票，跟旧账户没有关系。服务商配的号段仍只属于领号的那个账户。
        boolean rebindable = unused && !"PROVIDER".equals(range.allocationOwner());
        if ((other == null && !unused) || (other != null && !other.equals(accountNo) && !rebindable))
            throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        var now = now();
        if (!accountNo.equals(other)) {
            jdbc.update("""
                    UPDATE ivc_number_range SET channel_account_no=?, updated_at=?
                     WHERE tenant_no=? AND entity_no=? AND regime_code=? AND range_no=? AND next_no=start_no
                       AND (channel_account_no IS NULL OR channel_account_no=?)
                    """, accountNo, now, scope.tenantNo(), scope.entityNo(), profile.getRegimeCode(), rangeNo, other);
        }
        long next = current + 1;
        profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", profile.getId())
                .set("active_account_no", accountNo).set("route_version", next)
                .set("environment", environment).set("updated_by", scope.actorNo()).set("updated_at", now));
        return new RouteView(scope.entityNo(), profile.getRegimeCode(), environment, accountNo, next, now);
    }

    /** 开通类写操作的资格拦截；已完成操作的重放不拦（幂等） */
    private void requireEligible(Scope scope) {
        if (eligibility != null) eligibility.require(scope);
    }

    @Override
    public Optional<BoundAccount> activeForIssue(Scope scope, String regimeCode) {
        var profile = profile(scope.tenantNo(), scope.entityNo(), regimeCode, true);
        var route = route(profile);
        // 主体一旦用了托管路由，本环境没有路由就必须失败，不能退回主体级的旧配置
        if (route.isEmpty() && profile.getActiveAccountNo() != null) throw state();
        return route.map(row -> {
            var snapshot = account(scope, row.activeAccountNo(), true);
            if (!profile.getSellerTaxId().equals(snapshot.view().sellerTaxId())) throw state();
            var effective = snapshot.profile();
            effective.setSellerName(profile.getSellerName());
            effective.setMemberCarrierType(profile.getMemberCarrierType());
            return snapshot.bound(row.routeVersion());
        });
    }

    @Override
    public Optional<BoundAccount> historical(String tenantNo, String entityNo, String accountNo) {
        if (environment.isBlank()) return Optional.empty();
        return first(jdbc.query(ACCOUNT_SNAPSHOT + " AND account_no=?", ACCOUNT, tenantNo, entityNo,
                environment, accountNo)).map(row -> {
                    var owner = profiles.selectOne(new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", tenantNo)
                            .eq("entity_no", entityNo).eq("regime_code", row.view().regimeCode()));
                    if (owner != null) row.profile().setSellerName(owner.getSellerName());
                    return row.bound(0L);
                });
    }

    @Override
    public List<AccountView> accounts(Scope scope) {
        return jdbc.query(ACCOUNT_ROWS + " ORDER BY id DESC LIMIT 100", ACCOUNT,
                scope.tenantNo(), scope.entityNo(), environment).stream().map(AccountSnapshot::view).toList();
    }

    @Override
    public List<RouteView> routes(Scope scope) {
        return profiles.selectList(new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("environment", environment).isNotNull("active_account_no")
                .orderByAsc("regime_code")).stream().map(this::route).flatMap(Optional::stream).toList();
    }

    private IvcRegimeProfile profile(String tenant, String entity, String regime, boolean locked) {
        var query = new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", tenant).eq("entity_no", entity)
                .eq("regime_code", regime).eq("status", "ACTIVE");
        if (locked) query.last("FOR UPDATE");
        var profile = profiles.selectOne(query);
        if (profile == null) throw BizException.of(ErrorCode.INVOICE_REGIME_NOT_ENABLED);
        return profile;
    }

    /** 路由并在税制行上；只有路由的环境就是本进程的环境时才算有路由。 */
    private Optional<RouteView> route(IvcRegimeProfile profile) {
        if (profile.getActiveAccountNo() == null || !environment.equals(profile.getEnvironment())) {
            return Optional.empty();
        }
        return Optional.of(new RouteView(profile.getEntityNo(), profile.getRegimeCode(), profile.getEnvironment(),
                profile.getActiveAccountNo(), profile.getRouteVersion(), profile.getUpdatedAt()));
    }

    private AccountSnapshot account(Scope scope, String no) {
        return account(scope, no, false);
    }

    private AccountSnapshot account(Scope scope, String no, boolean locked) {
        return account(scope, no, ACCOUNT_SNAPSHOT, locked);
    }

    private AccountSnapshot account(Scope scope, String no, String base, boolean locked) {
        String query = base + " AND account_no=?" + (locked ? " FOR UPDATE" : "");
        return first(jdbc.query(query, ACCOUNT, scope.tenantNo(), scope.entityNo(), environment, no))
                .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_NOT_FOUND));
    }

    private void requireEnvironment() {
        if (!"TEST".equals(environment) && !"PRODUCTION".equals(environment)) throw state();
    }

    private static BizException state() { return BizException.of(ErrorCode.INVOICE_STATE_INVALID); }

    private static BizException conflict() { return BizException.of(ErrorCode.CONFLICT); }

    /** 编号列是 32 位：三位前缀加 29 位随机十六进制。 */
    private static String number(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 29);
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }

    private static <T> Optional<T> first(List<T> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private record AccountRange(String accountNo, long start, long next, String allocationOwner) {}

    private record AccountSnapshot(AccountView view, IvcRegimeProfile profile) {
        BoundAccount bound(long routeVersion) {
            return new BoundAccount(view.accountNo(), view.channelCode(), view.environment(), view.currentRevision(),
                    routeVersion, profile);
        }
    }

    /** 账户只留当前版：核验时间就是账户最近一次更新的时间；卖方名称由调用方从税制行补上。 */
    private static final RowMapper<AccountSnapshot> ACCOUNT = (rs, i) -> {
        var view = new AccountView(rs.getString("account_no"), rs.getString("entity_no"), rs.getString("regime_code"),
                rs.getString("channel_code"), rs.getString("environment"), rs.getString("seller_tax_id"),
                rs.getLong("current_revision"), rs.getString("status"), time(rs, "updated_at"));
        var profile = new IvcRegimeProfile();
        profile.setTenantNo(rs.getString("tenant_no"));
        profile.setEntityNo(view.entityNo());
        profile.setRegimeCode(view.regimeCode());
        profile.setGatewayCode(view.channelCode());
        profile.setSellerTaxId(view.sellerTaxId());
        profile.setProviderAccountCode(rs.getString("provider_account_code"));
        profile.setProviderSecretRef(reference(rs.getString("sec_key_id")));
        profile.setQrKeyRef(reference(rs.getString("qr_sec_key_id")));
        profile.setStatus("ACTIVE");
        return new AccountSnapshot(view, profile);
    };

    private static Long reference(String key) {
        return key == null ? null : Long.valueOf(key);
    }

    private static LocalDateTime time(ResultSet rs, String key) throws SQLException {
        return rs.getObject(key, LocalDateTime.class);
    }
}
