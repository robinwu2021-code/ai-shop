package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.print.api.PrintHashes;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceDtos.CredentialFieldVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.NumberRangeReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.NumberRangeVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderOptionVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderOptionsVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackUploadReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackUploadVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTrackVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderTracksVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.ProviderVerificationVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileReq;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileVO;
import ai.neargo.shop.invoice.entity.IvcInvoice;
import ai.neargo.shop.invoice.entity.IvcNumberRange;
import ai.neargo.shop.invoice.entity.IvcRegimeProfile;
import ai.neargo.shop.invoice.gateway.AccountCapability;
import ai.neargo.shop.invoice.gateway.BlankRangeCapability;
import ai.neargo.shop.invoice.gateway.CredentialField;
import ai.neargo.shop.invoice.gateway.InvoiceGateway;
import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import ai.neargo.shop.invoice.gateway.ProviderCapability;
import ai.neargo.shop.invoice.gateway.QrKeySource;
import ai.neargo.shop.invoice.gateway.RangeWindow;
import ai.neargo.shop.invoice.gateway.InvoiceGateways;
import ai.neargo.shop.invoice.gateway.ProviderException;
import ai.neargo.shop.invoice.gateway.RangeCapability;
import ai.neargo.shop.invoice.gateway.TrackCapability;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.InvoiceMapper;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.NumberRangeMapper;
import ai.neargo.shop.invoice.mapper.InvoiceMappers.RegimeProfileMapper;
import ai.neargo.shop.invoice.regime.InvoiceRegimes;
import ai.neargo.shop.invoice.regime.tw.TwQrCipher;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.invoice.service.InvoiceTransmissionService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ai.neargo.shop.invoice.regime.InvoiceRegime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 税制开通与号段登记。一个主体同一时刻只开通一种税制（首期只有台湾）；换税制即把原配置停用。
 *
 * <p>QR 加密密钥只进 secret 模块（命名空间 PLATFORM），业务表只存引用 —— 拿到库的人拿不到能伪造证明联的钥匙。
 * 加值中心账号同理：代号存业务表，账号密码封进密钥库（{@link InvoiceProviderAccounts}）。
 *
 * <p>加值中心的核验与取号要出网，方法本身不开事务：远程调用期间不占数据库连接与行锁，回来后单条写入。
 */
@Service
public class InvoiceSetupServiceImpl implements InvoiceSetupService {

    private static final Logger log = LoggerFactory.getLogger(InvoiceSetupServiceImpl.class);
    static final int DEFAULT_LOW_WATER = 50;
    static final String SYSTEM_ACTOR = "SYSTEM";

    private final RegimeProfileMapper profiles;
    private final NumberRangeMapper ranges;
    private final InvoiceRegimes regimes;
    private final InvoiceProviderAccounts accounts;
    private final InvoiceGateways gateways;
    private final InvoiceTransmissionService transmissions;
    private final InvoiceGatewayPolicy policy;
    private final InvoiceMapper invoices;
    private final InvoiceCommandRunner commands;
    @Autowired(required = false)
    private InvoiceChannelService channels;
    /** 门店归属（台湾发票 P1 S13）；没有实现时不校验（单测） */
    @Autowired(required = false)
    private ObjectProvider<ai.neargo.shop.spi.user.MerchantScopeFactsPort> storeFacts;
    /** 门店开票设定；店级号段告警键存在这里（台湾发票 P1 S13b） */
    @Autowired
    private ai.neargo.shop.invoice.mapper.InvoiceMappers.StoreSettingMapper storeSettings;
    private volatile boolean storeAlertColumnsMissingLogged;
    /** 发票资格拦截（台湾发票 P1 S8）；没装配时不拦（单测手工装配） */
    @Autowired(required = false)
    private InvoiceEligibilityGuard eligibility;

    public InvoiceSetupServiceImpl(RegimeProfileMapper profiles, NumberRangeMapper ranges, InvoiceRegimes regimes,
            InvoiceProviderAccounts accounts, InvoiceGateways gateways,
            InvoiceTransmissionService transmissions, InvoiceGatewayPolicy policy, InvoiceMapper invoices,
            InvoiceCommandRunner commands) {
        this.commands = commands;
        this.invoices = invoices;
        this.policy = policy;
        this.profiles = profiles;
        this.ranges = ranges;
        this.regimes = regimes;
        this.accounts = accounts;
        this.gateways = gateways;
        this.transmissions = transmissions;
    }

    @Override
    public Optional<RegimeProfileVO> profile(Scope scope) {
        return Optional.ofNullable(profiles.selectOne(new QueryWrapper<IvcRegimeProfile>()
                .eq("tenant_no", scope.tenantNo()).eq("entity_no", scope.entityNo()).eq("status", "ACTIVE")
                .last("LIMIT 1"))).map(p -> view(p, scope));
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public RegimeProfileVO saveProfile(Scope scope, RegimeProfileReq req) {
        if (eligibility != null) eligibility.require(scope);
        var regime = regimes.require(req.regimeCode() == null || req.regimeCode().isBlank()
                ? policy.defaultRegime() : req.regimeCode());
        var seller = seller(scope, req);
        regime.validateSeller(seller.taxId());
        String chosen = blankToNull(req.gatewayCode());
        if (chosen != null) policy.requireSelectable(regime.code(), chosen);
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var p = profiles.selectOne(new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("regime_code", regime.code()));
        boolean fresh = p == null;
        if (fresh) {
            p = new IvcRegimeProfile();
            p.setTenantNo(scope.tenantNo());
            p.setEntityNo(scope.entityNo());
            p.setRegimeCode(regime.code());
            p.setCreatedBy(scope.actorNo());
            p.setCreatedAt(now);
        }
        p.setSellerTaxId(seller.taxId());
        p.setSellerName(seller.name());
        p.setGatewayCode(chosen);
        p.setMemberCarrierType(req.memberCarrierType());
        p.setAutoIssue(Boolean.TRUE.equals(req.autoIssue()));
        p.setProviderAccountCode(accountCode(regime.code(), chosen, req));
        if (req.rangeLowWater() != null) p.setRangeLowWater(req.rangeLowWater());
        else if (fresh) p.setRangeLowWater(DEFAULT_LOW_WATER);
        if (req.autoFetchRanges() != null) p.setAutoFetchRanges(req.autoFetchRanges());
        else if (fresh) p.setAutoFetchRanges(false);
        p.setStatus("ACTIVE");
        p.setUpdatedBy(scope.actorNo());
        p.setUpdatedAt(now);
        if (fresh) profiles.insert(p);
        // 凭据封进密钥库，本行只存引用（TDD-发票凭据回到密钥库 §1.3）
        if (req.qrAesKeyHex() != null) {
            byte[] key = TwQrCipher.parseKey(req.qrAesKeyHex());
            if (key == null) throw BizException.of(ErrorCode.BAD_REQUEST, "qrAesKeyHex");
            p.setQrKeyRef(accounts.sealProfileQr(p.getId(), key));
        }
        if (req.providerUser() != null)
            p.setProviderSecretRef(accounts.sealProfileAccount(p.getId(), req.providerUser(), req.providerPassword()));
        profiles.updateById(p);
        // updateById 跳过 null 字段：清空会员载具类别号（不再提供会员载具）要显式写 null，否则旧值留着
        if (p.getMemberCarrierType() == null)
            profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", p.getId())
                    .set("member_carrier_type", null));
        if (p.getProviderAccountCode() == null)
            profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", p.getId())
                    .set("provider_account_code", null));
        if (p.getGatewayCode() == null)   // 改回跟随市场默认
            profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", p.getId()).set("gateway_code", null));
        // 一个主体同一时刻只开通一种税制
        var others = new IvcRegimeProfile();
        others.setStatus("SUSPENDED");
        profiles.update(others, new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).ne("regime_code", regime.code()));
        return view(p, scope);
    }

    /** 营业人统编与名称（台湾发票 P1 S15）。 */
    record Seller(String taxId, String name) {}

    static final String SELLER_MISMATCH = "SELLER_MISMATCH";
    static final String SELLER_TAX_ID_MISSING = "SELLER_TAX_ID_MISSING";

    /**
     * 统编、名称取自主体登记资料（{@code mch_entity.pay_registration_no}、{@code name}），商家不再自由填写。
     * 请求里带了统编且与主体资料不一致 → {@code 10400 / SELLER_MISMATCH}。
     * 主体资料里没有统编（个人、未核准、存量未补齐）：开了资格拦截就拒绝；没开时沿用请求里的值（兼容存量，补齐后打开拦截）。
     */
    Seller seller(Scope scope, RegimeProfileReq req) {
        var facts = eligibility == null ? null : eligibility.facts(scope).orElse(null);
        String requested = blankToNull(req.sellerTaxId());
        String entityTaxId = facts == null ? null : blankToNull(facts.sellerTaxId());
        if (entityTaxId != null) {
            if (requested != null && !requested.equals(entityTaxId))
                throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", SELLER_MISMATCH));
            String name = blankToNull(facts.sellerName());
            return new Seller(entityTaxId, name != null ? name : blankToNull(req.sellerName()));
        }
        if ((eligibility != null && eligibility.enforcing()) || requested == null || blankToNull(req.sellerName()) == null)
            throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", SELLER_TAX_ID_MISSING));
        return new Seller(requested, blankToNull(req.sellerName()));
    }

    static final String ALL_STORES = "ALL";
    static final String SHARED_STORE = "*";
    static final String RANGE_STORE_REQUIRED = "RANGE_STORE_REQUIRED";
    static final String RANGE_STORE_NOT_OWNED = "RANGE_STORE_NOT_OWNED";

    @Override
    public List<NumberRangeVO> ranges(Scope scope, String periodCode, String storeNo) {
        String store = blankToNull(storeNo);
        boolean all = store == null || ALL_STORES.equals(store);
        return ranges.selectList(new QueryWrapper<IvcNumberRange>().eq("tenant_no", scope.tenantNo())
                        .eq("entity_no", scope.entityNo()).eq(periodCode != null, "period_code", periodCode)
                        .in(!all, "store_no", store, SHARED_STORE)
                        .orderByDesc("period_code").orderByAsc("track", "start_no"))
                .stream().map(InvoiceSetupServiceImpl::view).toList();
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.INVOICE_TX_MANAGER)
    public NumberRangeVO assignRangeStore(Scope scope, String rangeNo, String storeNo) {
        String store = rangeStore(scope, storeNo);
        var r = ranges.selectOne(new QueryWrapper<IvcNumberRange>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("range_no", rangeNo).last("FOR UPDATE"));
        if (r == null) throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        if (store.equals(r.getStoreNo())) return view(r);
        // 只改派没用过的共用号段：用过的号已经以「各店共用」开出去，改派会让同一号段两种归属
        if (!SHARED_STORE.equals(r.getStoreNo()) || !Objects.equals(r.getNextNo(), r.getStartNo()))
            throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        if (ranges.update(null, new UpdateWrapper<IvcNumberRange>().eq("id", r.getId()).eq("store_no", SHARED_STORE)
                .apply("next_no = start_no").set("store_no", store).set("updated_by", scope.actorNo())
                .set("updated_at", LocalDateTime.now(ZoneOffset.UTC))) != 1)
            throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        r.setStoreNo(store);
        return view(r);
    }

    /**
     * 新号段的归属门店（台湾发票 P1 S13）：请求里的门店，缺省取作用域的门店（B 端当前门店）；
     * 不接受 {@code '*'}，门店必须属于该主体。
     */
    String rangeStore(Scope scope, String requested) {
        String store = blankToNull(requested);
        if (store == null && !SHARED_STORE.equals(scope.storeNo())) store = blankToNull(scope.storeNo());
        if (store == null || SHARED_STORE.equals(store) || ALL_STORES.equals(store))
            throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", RANGE_STORE_REQUIRED));
        var facts = storeFacts == null ? null : storeFacts.getIfAvailable();
        if (facts != null && !facts.storesOwned(scope.tenantNo(), scope.entityNo(), Set.of(store)))
            throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", RANGE_STORE_NOT_OWNED));
        return store;
    }

    /**
     * 新号段归当前使用中的通道账户（台湾发票 P1 S13 / 3.2）：有路由时取号只取绑定了该账户的号段，
     * 不写的话新登记、新领的号段开票时取不到。没有路由时为空（与原来一样）。
     */
    private String routeAccount(Scope scope, String regimeCode) {
        if (channels == null) return null;
        return channels.routes(new Scope(scope.tenantNo(), scope.entityNo(), SHARED_STORE, scope.actorNo())).stream()
                .filter(route -> regimeCode.equals(route.regimeCode())).map(route -> route.activeAccountNo())
                .findFirst().orElse(null);
    }

    /** 带幂等键时由执行器开发票事务（它的约定：调用方不再加 {@code @Transactional}）；不带键也由它开事务。 */
    @Override
    public NumberRangeVO addRange(Scope scope, NumberRangeReq req, String idempotencyKey) {
        String requestHash = PrintHashes.sha256(String.join("\n", "ADD_RANGE", req.regimeCode(), req.periodCode(),
                req.track(), String.valueOf(req.startNo()), String.valueOf(req.endNo()), String.valueOf(req.storeNo()),
                String.valueOf(req.accountNo())));
        return commands.once(scope, "invoice.range.ADD", idempotencyKey, requestHash, NumberRangeVO.class,
                () -> insertRange(scope, req));
    }

    private NumberRangeVO insertRange(Scope scope, NumberRangeReq req) {
        var regime = regimes.require(req.regimeCode());
        String store = rangeStore(scope, req.storeNo());
        regime.validateRange(req.periodCode(), req.track(), req.startNo(), req.endNo());
        if (ranges.countOverlap(scope.tenantNo(), scope.entityNo(), regime.code(), req.periodCode(), req.track(),
                req.startNo(), req.endNo()) > 0) throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var r = new IvcNumberRange();
        r.setRangeNo(BizKey.next(BizKey.INVOICE_RANGE));
        r.setTenantNo(scope.tenantNo());
        r.setEntityNo(scope.entityNo());
        r.setRegimeCode(regime.code());
        r.setStoreNo(store);
        r.setChannelAccountNo(req.accountNo() != null ? via(scope, req.accountNo()).accountNo()
                : routeAccount(scope, regime.code()));
        r.setPeriodCode(req.periodCode());
        r.setTrack(req.track());
        r.setStartNo(req.startNo());
        r.setEndNo(req.endNo());
        r.setNextNo(req.startNo());
        r.setStatus("ACTIVE");
        r.setAllocationOwner("MANUAL");
        r.setCreatedBy(scope.actorNo());
        r.setCreatedAt(now);
        r.setUpdatedAt(now);
        ranges.insert(r);
        return view(r);
    }

    /**
     * 厂商显示名称：词条 invoice.provider.&lt;代号&gt;，没有词条时用代号。键写成字面量，
     * 词条守卫（BackendI18nParityTest）按字面量的 {@code Messages.get} 认词条的引用方；加厂商在这里加一行。
     */
    static String providerName(String code) {
        String name = switch (code) {
            case "CETUSTEK" -> Messages.get("invoice.provider.CETUSTEK");
            case "UNIVERSALEC" -> Messages.get("invoice.provider.UNIVERSALEC");
            case "TURNKEY" -> Messages.get("invoice.provider.TURNKEY");
            case "STUB" -> Messages.get("invoice.provider.STUB");
            default -> null;
        };
        return name == null || name.isBlank() || name.startsWith("invoice.provider.") ? code : name;
    }

    @Override
    public ProviderOptionsVO providerOptions(String regimeCode) {
        var regime = regimes.require(regimeCode == null || regimeCode.isBlank() ? policy.defaultRegime() : regimeCode);
        String def = policy.defaultGateway(regime.code());
        var options = policy.selectable(regime.code()).stream().map(g -> {
            var caps = gateways.capabilities(g.code());
            var pf = g.profile();
            return new ProviderOptionVO(g.code(), pf.numbering().name(), pf.reporting().name(), pf.requiresAccount(),
                    caps.contains(ProviderCapability.VERIFY_ACCOUNT), caps.contains(ProviderCapability.ALLOCATE_RANGE),
                    caps.contains(ProviderCapability.QUERY_STATUS), g.code().equals(def),
                    caps.contains(ProviderCapability.MANAGE_TRACKS), policy.capabilityNames(g.code()),
                    pf.credentials().stream().map(f -> new CredentialFieldVO(f.slot().name(), f.labelKey(), f.secret(),
                            f.pattern(), f.derivedFrom().name())).toList(),
                    pf.qrKeySource().name(), pf.rangeWindows().stream().sorted().map(Enum::name).toList(),
                    pf.features().stream().sorted().map(Enum::name).toList(), providerName(g.code()));
        }).toList();
        return new ProviderOptionsVO(regime.code(), def, options);
    }

    @Override
    public ProviderVerificationVO verifyProvider(Scope scope) {
        var p = requireProfile(scope);
        var office = call(p, () -> capability(p, AccountCapability.class).verify(account(p)));
        if (!p.getSellerTaxId().equals(office.taxId()))
            throw BizException.of(ErrorCode.INVOICE_PROVIDER_REJECTED, "tax_id_mismatch");
        // 核验回传的金钥一律存（鲸跃 QRCode）；领号回传的只在声明 RANGE 时存，见 fetchProviderRange
        boolean stored = storeQrKey(p, office.qrKey(), scope.actorNo());
        // 账号已证明可用：解除因认证失败造成的上传暂停，积压的任务下一轮补发
        transmissions.releaseHeld(p.getTenantNo(), p.getEntityNo(), p.getRegimeCode());
        return new ProviderVerificationVO(office.taxId(), office.name(), stored);
    }

    @Override
    public NumberRangeVO fetchProviderRange(Scope scope, String periodCode, String storeNo, String accountNo) {
        return fetchRange(scope, periodCode, rangeStore(scope, storeNo), accountNo);
    }

    /**
     * 调厂商用谁的账号（发票设置优化 S2）：带通道账户时用它封存的凭据、它的厂商，号段归它；
     * 不带时用营业人设定的账号与厂商，号段归使用中账户。暂停（{@link #hold}）始终写真的营业人设定。
     */
    private record Via(IvcRegimeProfile owner, IvcRegimeProfile credentials, String gatewayCode, String accountNo) {}

    private Via via(Scope scope, String accountNo) {
        var owner = requireProfile(scope);
        if (accountNo == null)
            return new Via(owner, owner, policy.effective(owner).code(), routeAccount(scope, owner.getRegimeCode()));
        if (channels == null) throw BizException.of(ErrorCode.INVOICE_NOT_FOUND);
        var bound = channels.historical(scope.tenantNo(), scope.entityNo(), accountNo)
                .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_NOT_FOUND));
        return new Via(owner, bound.profile(), bound.channelCode(), bound.accountNo());
    }

    private <T> T capability(String gatewayCode, Class<T> type) {
        return gateways.capability(gatewayCode, type).orElseThrow(() -> BizException.of(ErrorCode.INVOICE_STATE_INVALID));
    }

    /**
     * @param store 号段归属门店；巡检逐店领号写该店（I-S13b），主体还没有门店时才写主体共用 {@code '*'}
     */
    private NumberRangeVO fetchRange(Scope scope, String periodCode, String store) {
        return fetchRange(scope, periodCode, store, null);
    }

    private NumberRangeVO fetchRange(Scope scope, String periodCode, String store, String accountNo) {
        // 领号与开票同一开关、同一判断（评审 CR-07）：不具开立资格的主体开不出票，不该再以门店名义领真实字轨
        if (eligibility != null) eligibility.require(scope);
        var via = via(scope, accountNo);
        var p = via.owner();
        var regime = regimes.require(p.getRegimeCode());
        String current = regime.periodOf(Instant.now());
        String period = periodCode != null ? periodCode : current;
        // 期别窗口（D6）：窗口外直接拒绝，不打服务商
        var gatewayCode = via.gatewayCode();
        var declared = gateways.find(gatewayCode).map(InvoiceGateway::profile).orElse(null);
        if (declared != null && !declared.allocatable(RangeWindow.ANY)) {
            var end = regime.periodEnd(current);
            var window = period.equals(current) ? RangeWindow.CURRENT
                    : end != null && period.equals(regime.periodOf(end)) ? RangeWindow.NEXT : null;
            if (window == null || !declared.allocatable(window))
                throw BizException.of(ErrorCode.INVOICE_PROVIDER_UNSUPPORTED, gatewayCode, "period_window");
        }
        var got = call(p, () -> capability(gatewayCode, RangeCapability.class).allocate(account(via.credentials()),
                period));
        // 领号回传的 QR 金钥只在供应商声明 RANGE 时存（语义未确认前不当金钥用，D5）；
        // 按通道账户领号时金钥随账户凭据提交，这里不写营业人设定
        if (accountNo == null && declared != null && declared.qrKeySource() == QrKeySource.RANGE && got.qrKey() != null)
            storeQrKey(p, got.qrKey(), scope.actorNo());
        var same = ranges.selectOne(new QueryWrapper<IvcNumberRange>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("regime_code", regime.code()).eq("period_code", period)
                .eq("track", got.track()).eq("start_no", got.startNo()).eq("end_no", got.endNo())
                .eq("store_no", store).last("LIMIT 1"));
        if (same != null) return view(same);
        regime.validateRange(period, got.track(), got.startNo(), got.endNo());
        if (ranges.countOverlap(scope.tenantNo(), scope.entityNo(), regime.code(), period, got.track(),
                got.startNo(), got.endNo()) > 0) throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var r = new IvcNumberRange();
        r.setRangeNo(BizKey.next(BizKey.INVOICE_RANGE));
        r.setTenantNo(scope.tenantNo());
        r.setEntityNo(scope.entityNo());
        r.setRegimeCode(regime.code());
        r.setStoreNo(store);
        r.setChannelAccountNo(via.accountNo());
        r.setPeriodCode(period);
        r.setTrack(got.track());
        r.setStartNo(got.startNo());
        r.setEndNo(got.endNo());
        r.setNextNo(got.startNo());
        r.setStatus("ACTIVE");
        r.setAllocationOwner("PROVIDER");
        r.setApplyId(got.applyId());
        r.setInvoiceType(got.invoiceType());
        r.setCreatedBy(scope.actorNo());
        r.setCreatedAt(now);
        r.setUpdatedAt(now);
        ranges.insert(r);
        return view(r);
    }

    @Override
    public ProviderTracksVO providerTracks(Scope scope, String periodCode, String accountNo) {
        var via = via(scope, accountNo);
        var p = via.owner();
        var regime = regimes.require(p.getRegimeCode());
        String period = periodCode != null && !periodCode.isBlank() ? periodCode : regime.periodOf(Instant.now());
        var track = capability(via.gatewayCode(), TrackCapability.class);
        var account = account(via.credentials());
        var mode = call(p, () -> track.allocationMode(account, period));
        var downloaded = call(p, () -> track.downloadedTracks(account, period));
        return new ProviderTracksVO(period, mode.name(), downloaded.stream()
                .map(t -> new ProviderTrackVO(t.invoiceType(), t.track(), t.startNo(), t.endNo())).toList());
    }

    /** 50 号一本；汎宇 Z32 一批不超过 9999 本。 */
    static final int BOOK = 50, MAX_BOOKS = 9999;

    @Override
    public ProviderTrackUploadVO uploadProviderTracks(Scope scope, ProviderTrackUploadReq req) {
        var p = requireProfile(scope);
        var regime = regimes.require(p.getRegimeCode());
        var end = regime.periodEnd(regime.periodOf(Instant.now()));
        String next = end == null ? null : regime.periodOf(end);
        // 服务商只收下一期要用的字轨；本期已在用、往期已结束
        if (!req.periodCode().equals(next)) throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        long numbers = 0;
        var spans = new ArrayList<TrackCapability.TrackRange>();
        for (var r : req.ranges()) {
            regime.validateRange(req.periodCode(), req.track(), r.startNo(), r.endNo());
            int count = r.endNo() - r.startNo() + 1;
            if (r.startNo() % BOOK != 0 || count % BOOK != 0) throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
            numbers += count;
            spans.add(new TrackCapability.TrackRange(req.invoiceType(), req.track(), r.startNo(), r.endNo()));
        }
        int books = (int) (numbers / BOOK);
        if (books > MAX_BOOKS) throw BizException.of(ErrorCode.INVOICE_RANGE_INVALID);
        var track = capability(p, TrackCapability.class);
        var account = account(p);
        call(p, () -> {
            track.uploadNextTracks(account, new TrackCapability.TrackUpload(req.periodCode(), req.invoiceType(),
                    req.track(), p.getSellerTaxId(), List.copyOf(spans)));
            return null;
        });
        log.info("INVOICE_TRACKS_UPLOADED tenant={} entity={} period={} track={} books={}", p.getTenantNo(),
                p.getEntityNo(), req.periodCode(), req.track(), books);
        return new ProviderTrackUploadVO(req.periodCode(), req.track(), books);
    }

    @Override
    public int reportBlankRanges(Instant now) {
        int reported = 0;
        for (var p : profiles.selectList(new QueryWrapper<IvcRegimeProfile>().eq("status", "ACTIVE"))) {
            var regime = regimes.require(p.getRegimeCode());
            String previous = previousPeriod(regime, now);
            if (previous == null) continue;
            var candidates = ranges.blankCandidates(p.getTenantNo(), p.getEntityNo(), p.getRegimeCode(), previous);
            var revoked = invoices.selectList(new QueryWrapper<IvcInvoice>().eq("tenant_no", p.getTenantNo())
                    .eq("entity_no", p.getEntityNo()).eq("regime_code", p.getRegimeCode()).eq("period_code", previous)
                    .eq("status", "REVOKED").isNull("revised_to_invoice_no").isNull("blank_reported_at"));
            var perAccount = new LinkedHashMap<String, Map<String, BlankGroup>>();
            for (var range : candidates) {
                perAccount.computeIfAbsent(range.getChannelAccountNo(), account -> new LinkedHashMap<>())
                        .computeIfAbsent(range.getTrack() + "|" + invoiceType(range),
                                group -> new BlankGroup(range.getTrack(), invoiceType(range))).add(range);
            }
            for (var invoice : revoked) {
                var range = ranges.selectOne(new QueryWrapper<IvcNumberRange>().eq("tenant_no", invoice.getTenantNo())
                        .eq("range_no", invoice.getRangeNo()).last("LIMIT 1"));
                String track = invoice.getFiscalNumber().substring(0, 2);
                String type = range == null ? "07" : invoiceType(range);
                perAccount.computeIfAbsent(invoice.getChannelAccountNo(), account -> new LinkedHashMap<>())
                        .computeIfAbsent(track + "|" + type, group -> new BlankGroup(track, type)).add(invoice);
            }
            for (var entry : perAccount.entrySet()) {
                String accountNo = entry.getKey();
                if (accountNo == null) {
                    if (!hasBoundRoute(p)) {
                        reported += reportBlankGroups(p, policy.effective(p).code(), previous, now, entry.getValue(), true);
                    }
                } else if (channels != null) {
                    var original = channels.historical(p.getTenantNo(), p.getEntityNo(), accountNo).orElse(null);
                    if (original != null) {
                        reported += reportBlankGroups(original.profile(), original.channelCode(), previous, now,
                                entry.getValue(), false);
                    }
                }
            }
        }
        return reported;
    }

    /** 一批空白上报：同字轨同发票类别的号段余号与已注销未重开的单号。 */
    private static final class BlankGroup {
        final String track, invoiceType;
        final List<TrackCapability.TrackRange> spans = new ArrayList<>();
        final List<Long> rangeIds = new ArrayList<>(), invoiceIds = new ArrayList<>();

        BlankGroup(String track, String invoiceType) {
            this.track = track;
            this.invoiceType = invoiceType;
        }

        void add(IvcNumberRange r) {
            spans.add(new TrackCapability.TrackRange(invoiceType, track, r.getNextNo(), r.getEndNo()));
            rangeIds.add(r.getId());
        }

        void add(IvcInvoice inv) {
            int n = Integer.parseInt(inv.getFiscalNumber().substring(2));
            spans.add(new TrackCapability.TrackRange(invoiceType, track, n, n));
            invoiceIds.add(inv.getId());
        }
    }

    /** 上一期：从 now 往回退到期别变化为止（期别长度由税制决定，这里不假设两个月）。 */
    private static String previousPeriod(InvoiceRegime regime, Instant now) {
        String current = regime.periodOf(now);
        if (current == null) return null;
        Instant t = now;
        for (int i = 0; i < 400; i++) {
            t = t.minus(Duration.ofDays(1));
            String p = regime.periodOf(t);
            if (!current.equals(p)) return p;
        }
        return null;
    }

    private int reportBlankGroups(IvcRegimeProfile profile, String gateway, String period, Instant now,
            Map<String, BlankGroup> groups, boolean legacy) {
        if (profile.getProviderHeldAt() != null) return 0;
        var capability = gateways.capability(gateway, BlankRangeCapability.class);
        if (capability.isEmpty()) return 0;
        var account = accounts.of(profile);
        if (account.isEmpty()) return 0;
        int reported = 0;
        var at = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        for (var group : groups.values()) {
            try {
                capability.get().reportBlank(account.get(), new BlankRangeCapability.BlankReport(period,
                        group.invoiceType, group.track, profile.getSellerTaxId(), List.copyOf(group.spans)));
                if (!group.rangeIds.isEmpty())
                    ranges.update(null, new UpdateWrapper<IvcNumberRange>().in("id", group.rangeIds)
                            .set("blank_reported_at", at).set("blank_report_error", null).set("updated_at", at));
                if (!group.invoiceIds.isEmpty())
                    invoices.update(null, new UpdateWrapper<IvcInvoice>().in("id", group.invoiceIds)
                            .set("blank_reported_at", at));
                log.info("INVOICE_BLANK_REPORTED tenant={} entity={} period={} track={} spans={}",
                        profile.getTenantNo(), profile.getEntityNo(), period, group.track, group.spans.size());
                reported++;
            } catch (ProviderException ex) {
                if (legacy && ex.kind() == ProviderException.Kind.ACCOUNT) hold(profile, ex.code());
                String reason = ex.code() == null ? "unknown" : ex.code().substring(0, Math.min(255, ex.code().length()));
                if (!group.rangeIds.isEmpty())
                    ranges.update(null, new UpdateWrapper<IvcNumberRange>().in("id", group.rangeIds)
                            .set("blank_report_error", reason).set("updated_at", at));
                log.warn("INVOICE_BLANK_REPORT_FAILED tenant={} entity={} period={} track={} code={}",
                        profile.getTenantNo(), profile.getEntityNo(), period, group.track, reason);
                alert("INVOICE_BLANK_REPORT_FAILED", profile.getEntityNo(), "period=" + period + " track=" + group.track, "code=" + reason);
            }
        }
        return reported;
    }

    @Autowired(required = false)
    private InvoiceOpsAlerts alerts;

    private void alert(String code, String entityNo, String subject, String detail) {
        if (alerts != null) alerts.raise(code, entityNo, subject, detail);
    }

    private boolean hasBoundRoute(IvcRegimeProfile profile) {
        return channels != null && channels.routes(
                new Scope(profile.getTenantNo(), profile.getEntityNo(), "*", SYSTEM_ACTOR))
                .stream().anyMatch(route -> profile.getRegimeCode().equals(route.regimeCode()));
    }

    private static String invoiceType(IvcNumberRange r) {
        return r.getInvoiceType() == null || r.getInvoiceType().isBlank() ? "07" : r.getInvoiceType();
    }

    /**
     * 按生效供应商的凭据声明（D3）定加值中心代号：声明为由卖方统编带出的，直接用统编（填了别的值拒绝）；有格式要求的校验格式。
     */
    private String accountCode(String regimeCode, String chosen, RegimeProfileReq req) {
        String input = blankToNull(req.providerAccountCode());
        var gateway = gateways.find(chosen != null ? chosen : policy.defaultGateway(regimeCode)).orElse(null);
        var field = gateway == null ? null : gateway.profile().credential(CredentialField.Slot.ACCOUNT_CODE);
        if (field == null) return input;
        if (field.derivedFrom() == CredentialField.Derived.SELLER_TAX_ID) {
            if (input != null && !input.equals(req.sellerTaxId()))
                throw BizException.of(ErrorCode.INVOICE_PROVIDER_ACCOUNT_INVALID, field.labelKey());
            return req.sellerTaxId();
        }
        if (input != null && field.pattern() != null && !input.matches(field.pattern()))
            throw BizException.of(ErrorCode.INVOICE_PROVIDER_ACCOUNT_INVALID, field.labelKey());
        return input;
    }

    private IvcRegimeProfile requireProfile(Scope scope) {
        var p = profiles.selectOne(new QueryWrapper<IvcRegimeProfile>().eq("tenant_no", scope.tenantNo())
                .eq("entity_no", scope.entityNo()).eq("status", "ACTIVE").last("LIMIT 1"));
        if (p == null) throw BizException.of(ErrorCode.INVOICE_REGIME_NOT_ENABLED);
        return p;
    }

    /** 主体配的供应商须有这项能力（核验账号 / 配号段）；STUB / Turnkey / 在线给号类没有，动作无意义。 */
    private <T> T capability(IvcRegimeProfile p, Class<T> type) {
        return gateways.capability(policy.effective(p).code(), type)
                .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_STATE_INVALID));
    }

    private ProviderAccount account(IvcRegimeProfile p) {
        return accounts.of(p).orElseThrow(
                () -> BizException.of(ErrorCode.INVOICE_PROVIDER_REJECTED, "account_not_configured"));
    }

    /**
     * 业务动作调服务商：失败按分类处置（TDD-发票-供应商能力定义完善 D4）—— 账号类失败与上传同样暂停该主体（核验通过自动解除）；
     * 服务商原文代码交给用户对照服务商文档排查（账号错 invalid、本期已申请 exist …），有原文说明时一并带上。
     */
    private <T> T call(IvcRegimeProfile p, Supplier<T> remote) {
        try {
            return remote.get();
        } catch (ProviderException e) {
            if (e.kind() == ProviderException.Kind.ACCOUNT) hold(p, e.code());
            throw e.detail() == null ? BizException.of(ErrorCode.INVOICE_PROVIDER_REJECTED, e.code())
                    : BizException.of(ErrorCode.INVOICE_PROVIDER_REJECTED, e.code(), e.detail());
        }
    }

    /** 账号类失败：暂停该主体的上传（与上传任务同一列、同一解除方式：核验通过即 releaseHeld）。只第一次告警。 */
    private void hold(IvcRegimeProfile p, String reason) {
        var now = LocalDateTime.now(ZoneOffset.UTC);
        String clipped = reason == null ? "account problem" : reason.length() > 256 ? reason.substring(0, 256) : reason;
        if (profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", p.getId()).isNull("provider_held_at")
                .set("provider_hold_reason", clipped).set("provider_held_at", now).set("updated_at", now)) == 1) {
            log.error("INVOICE_PROVIDER_HOLD tenant={} entity={} gateway={} reason={}", p.getTenantNo(), p.getEntityNo(),
                    policy.effective(p).code(), clipped);
            alert("INVOICE_PROVIDER_HOLD", p.getEntityNo(), "gateway=" + policy.effective(p).code(), "reason=" + clipped);
        }
    }

    /** 服务商回传的 QR 金钥（32 位十六进制）封进密钥库，本行换成新引用；格式不对不存。@return 是否存了 */
    private boolean storeQrKey(IvcRegimeProfile p, String raw, String actor) {
        byte[] key = TwQrCipher.parseKey(raw);
        if (key == null) return false;
        long ref = accounts.sealProfileQr(p.getId(), key);
        profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", p.getId())
                .set("qr_key_ref", ref)
                .set("updated_by", actor).set("updated_at", LocalDateTime.now(ZoneOffset.UTC)));
        return true;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private RegimeProfileVO view(IvcRegimeProfile p, Scope scope) {
        var regime = regimes.require(p.getRegimeCode());
        String current = regime.periodOf(Instant.now());
        var end = regime.periodEnd(current);
        String next = end == null ? null : regime.periodOf(end);
        var gateway = policy.effective(p);
        return new RegimeProfileVO(p.getRegimeCode(), p.getSellerTaxId(), p.getSellerName(), gateway.code(),
                gateway.source(),
                InvoiceProviderAccounts.qrKeyConfigured(p), p.getMemberCarrierType(), Boolean.TRUE.equals(p.getAutoIssue()), p.getStatus(),
                p.getProviderAccountCode(), InvoiceProviderAccounts.accountConfigured(p), p.getProviderHoldReason(),
                p.getProviderHeldAt(), lowWater(p), Boolean.TRUE.equals(p.getAutoFetchRanges()), current,
                remaining(p, current), next, next == null ? 0 : remaining(p, next),
                storeRemaining(p, current, scope), next == null ? 0 : storeRemaining(p, next, scope));
    }

    /** 本店可用（S10）：有使用中账户时只算绑它的号段；门店为 {@code '*'}（运营端）时是主体合计。 */
    private long storeRemaining(IvcRegimeProfile p, String period, Scope scope) {
        String store = scope.storeNo();
        if (store == null || SHARED_STORE.equals(store)) return remaining(p, period);
        String account = routeAccount(scope, p.getRegimeCode());
        return account == null ? remaining(p, period, store)
                : ranges.remainingForStoreAccount(p.getTenantNo(), p.getEntityNo(), p.getRegimeCode(), period, store,
                        account);
    }

    /**
     * 逐个巡检单位（门店 / 主体共用）巡检。<b>一个单位失败不连累其他单位</b>：记 ERROR 后继续，
     * 全部跑完再抛出（带失败个数与第一个异常），让 {@code JobSupport} 照常计连续失败、升级告警。
     * 以前一个单位抛错就中断整轮，排在后面的门店和同一任务里的空白号上报都跑不到（.81 12-08 起）。
     */
    @Override
    public int[] watchRanges(Instant now, Duration prefetchBefore) {
        int[] counts = {0, 0};   // 告警数、自动领号数
        RuntimeException first = null;
        int failed = 0;
        for (var p : profiles.selectList(new QueryWrapper<IvcRegimeProfile>().eq("status", "ACTIVE"))) {
            var regime = regimes.require(p.getRegimeCode());
            String current = regime.periodOf(now);
            if (current == null) continue;   // 无期别的地区没有号段
            var end = regime.periodEnd(current);
            String next = end == null || now.isBefore(end.minus(prefetchBefore)) ? null : regime.periodOf(end);
            boolean auto = autoFetchable(p);
            for (var bucket : rangeBuckets(p)) {
                try {
                    watch(p, bucket, current, next, end, auto, counts);
                } catch (RuntimeException e) {
                    failed++;
                    if (first == null) first = e;
                    log.error("INVOICE_RANGE_WATCH_FAILED tenant={} entity={} store={} period={} —— 跳过这一个，继续巡检其他门店",
                            p.getTenantNo(), p.getEntityNo(), bucket.storeNo(), current, e);
                }
            }
        }
        if (first != null)
            throw new IllegalStateException("号段巡检有 " + failed + " 个单位失败（alerts=" + counts[0]
                    + " fetched=" + counts[1] + "）", first);
        return counts;
    }

    /**
     * 一个巡检单位：一家店（本店专用 + 主体共用号段），或主体还没有任何门店时整个主体（{@code '*'}）。
     * 告警键店级存在 {@code ivc_store_setting}，主体级沿用 profile（台湾发票 P1 S13b）。
     */
    private record RangeBucket(String storeNo, String alertKey, String nextAlertKey) {
        boolean shared() {
            return SHARED_STORE.equals(storeNo);
        }
    }

    /**
     * 巡检哪些门店：登记过专用号段的店，加上有开票设定的店；不再归属该主体的店跳过。
     * 门店设定表还没加告警键两列（DBA 未执行 S13b 的 DDL）时退回按主体巡检，不让巡检整体失败。
     */
    private List<RangeBucket> rangeBuckets(IvcRegimeProfile p) {
        var shared = List.of(new RangeBucket(SHARED_STORE, p.getRangeAlertKey(), p.getNextRangeAlertKey()));
        Map<String, Map<String, Object>> keys = new LinkedHashMap<>();
        try {
            for (var row : storeSettings.rangeAlertKeys(p.getTenantNo(), p.getEntityNo()))
                keys.put(String.valueOf(row.get("storeNo")), row);
        } catch (org.springframework.dao.DataAccessException e) {
            if (!storeAlertColumnsMissingLogged) {
                storeAlertColumnsMissingLogged = true;
                log.error("INVOICE_RANGE_STORE_ALERT_UNAVAILABLE —— ivc_store_setting 缺 range_alert_key 列，号段巡检暂按主体：{}",
                        e.getMostSpecificCause().getMessage());
            }
            return shared;
        }
        var stores = new java.util.TreeSet<String>(ranges.rangeStores(p.getTenantNo(), p.getEntityNo(),
                p.getRegimeCode()));
        stores.addAll(keys.keySet());
        var facts = storeFacts == null ? null : storeFacts.getIfAvailable();
        List<RangeBucket> buckets = new ArrayList<>();
        for (String store : stores) {
            if (facts != null && !facts.storesOwned(p.getTenantNo(), p.getEntityNo(), Set.of(store))) continue;
            var row = keys.get(store);
            buckets.add(new RangeBucket(store, row == null ? null : (String) row.get("rangeAlertKey"),
                    row == null ? null : (String) row.get("nextRangeAlertKey")));
        }
        return buckets.isEmpty() ? shared : buckets;
    }

    private void watch(IvcRegimeProfile p, RangeBucket b, String current, String next, Instant end, boolean auto,
            int[] counts) {
        int low = lowWater(p);
        // ① 本期余量：第一次跌到某一级时（同期同级只一次）先试着自动领号，再按领号后的余量告警
        long remaining = remaining(p, current, b.storeNo());
        String level = rangeLevel(remaining, low);
        if (level != null && auto && !(current + ":" + level).equals(b.alertKey())
                && autoFetch(p, current, b.storeNo())) {
            counts[1]++;
            remaining = remaining(p, current, b.storeNo());
            level = rangeLevel(remaining, low);
        }
        String key = level == null ? null : current + ":" + level;
        if (key != null && !key.equals(b.alertKey())) {
            if ("EMPTY".equals(level))
                log.error("INVOICE_RANGE_EMPTY tenant={} entity={} store={} period={} —— 本期已无可用号码，开票会失败",
                        p.getTenantNo(), p.getEntityNo(), b.storeNo(), current);
            else
                log.warn("INVOICE_RANGE_LOW tenant={} entity={} store={} period={} remaining={} lowWater={}",
                        p.getTenantNo(), p.getEntityNo(), b.storeNo(), current, remaining, low);
            alert("EMPTY".equals(level) ? "INVOICE_RANGE_EMPTY" : "INVOICE_RANGE_LOW", p.getEntityNo(),
                    "store=" + b.storeNo() + " period=" + current, "remaining=" + remaining + " lowWater=" + low);
            counts[0]++;
        }
        if (!Objects.equals(key, b.alertKey())) saveAlertKey(p, b, key, false);

        // ② 期末前检查下期：下期还没有号段就领号或提醒（每个下期只提醒一次）
        if (next == null || remaining(p, next, b.storeNo()) > 0 || next.equals(b.nextAlertKey())) return;
        if (auto && autoFetch(p, next, b.storeNo())) {
            counts[1]++;
            if (remaining(p, next, b.storeNo()) > 0) return;
        }
        log.warn("INVOICE_RANGE_NEXT_PERIOD_MISSING tenant={} entity={} store={} next={} periodEnd={}",
                p.getTenantNo(), p.getEntityNo(), b.storeNo(), next, end);
        alert("INVOICE_RANGE_NEXT_PERIOD_MISSING", p.getEntityNo(), "store=" + b.storeNo() + " period=" + next, "periodEnd=" + end);
        counts[0]++;
        saveAlertKey(p, b, next, true);
    }

    private void saveAlertKey(IvcRegimeProfile p, RangeBucket b, String key, boolean nextPeriod) {
        String column = nextPeriod ? "next_range_alert_key" : "range_alert_key";
        if (b.shared())
            profiles.update(null, new UpdateWrapper<IvcRegimeProfile>().eq("id", p.getId()).set(column, key));
        else if (nextPeriod)
            storeSettings.saveNextRangeAlertKey(p.getTenantNo(), p.getEntityNo(), b.storeNo(), key);
        else
            storeSettings.saveRangeAlertKey(p.getTenantNo(), p.getEntityNo(), b.storeNo(), key);
    }

    /** 只有「服务商配号」的通道才能自动领号；账号暂停中（M1-2）不去打服务商。 */
    /**
     * 有使用中通道账户时按该账户的厂商判断（发票设置优化 S13：原来有路由就不自动领，领号改按账户后放开）；
     * 没有路由时按营业人设定的厂商。
     */
    private boolean autoFetchable(IvcRegimeProfile p) {
        if (!Boolean.TRUE.equals(p.getAutoFetchRanges()) || p.getProviderHeldAt() != null) return false;
        String gateway = policy.effective(p).code();
        String routed = routeAccount(systemScope(p), p.getRegimeCode());
        if (routed != null) {
            var bound = channels.historical(p.getTenantNo(), p.getEntityNo(), routed).orElse(null);
            if (bound == null) return false;
            gateway = bound.channelCode();
        }
        return gateways.capability(gateway, RangeCapability.class).isPresent();
    }

    private static Scope systemScope(IvcRegimeProfile p) {
        return new Scope(p.getTenantNo(), p.getEntityNo(), SHARED_STORE, SYSTEM_ACTOR);
    }

    /** 业务动作：自动领号失败（服务商拒绝、号段冲突）不中断巡检，转为提醒，由人处理。 */
    private boolean autoFetch(IvcRegimeProfile p, String period, String store) {
        try {
            // 有路由时用使用中账户的凭据领、号段绑该账户（S2 的按账户领号）
            fetchRange(new Scope(p.getTenantNo(), p.getEntityNo(), store, SYSTEM_ACTOR), period, store,
                    routeAccount(systemScope(p), p.getRegimeCode()));
            log.info("INVOICE_RANGE_AUTO_FETCHED tenant={} entity={} store={} period={}", p.getTenantNo(),
                    p.getEntityNo(), store, period);
            return true;
        } catch (BizException e) {
            log.warn("INVOICE_RANGE_AUTO_FETCH_FAILED tenant={} entity={} store={} period={} code={} args={}{}",
                    p.getTenantNo(), p.getEntityNo(), store, period, e.errorCode(), Arrays.toString(e.args()),
                    e instanceof BizDetailedException d ? " details=" + d.details() : "");
            alert("INVOICE_RANGE_AUTO_FETCH_FAILED", p.getEntityNo(), "store=" + store + " period=" + period, "code=" + e.errorCode());
            return false;
        }
    }

    /** 主体整体的余量（设定页概览用）。 */
    private long remaining(IvcRegimeProfile p, String period) {
        return ranges.remaining(p.getTenantNo(), p.getEntityNo(), p.getRegimeCode(), period);
    }

    /** 某店能用的余量；{@code '*'} 即主体整体。 */
    private long remaining(IvcRegimeProfile p, String period, String store) {
        return SHARED_STORE.equals(store) ? remaining(p, period)
                : ranges.remainingForStore(p.getTenantNo(), p.getEntityNo(), p.getRegimeCode(), period, store);
    }

    private static int lowWater(IvcRegimeProfile p) {
        return p.getRangeLowWater() == null ? DEFAULT_LOW_WATER : p.getRangeLowWater();
    }

    /** EMPTY = 一个号都没有；LOW = 低于提醒值；null = 充足。 */
    private static String rangeLevel(long remaining, int low) {
        return remaining <= 0 ? "EMPTY" : remaining < low ? "LOW" : null;
    }

    private static NumberRangeVO view(IvcNumberRange r) {
        return new NumberRangeVO(r.getRangeNo(), r.getRegimeCode(), r.getStoreNo(), r.getPeriodCode(), r.getTrack(),
                r.getStartNo(), r.getEndNo(), r.getNextNo(), Math.max(0, r.getEndNo() - r.getNextNo() + 1),
                r.getStatus(), r.getAllocationOwner() == null ? "MANUAL" : r.getAllocationOwner(),
                r.getChannelAccountNo());
    }
}
