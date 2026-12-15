package ai.neargo.shop.portal.biz;

import org.springframework.beans.factory.annotation.Autowired;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.invoice.InvoiceEligibilityPort;
import ai.neargo.shop.spi.user.StoreState;
import ai.neargo.shop.spi.dict.DictionaryPort.IndustryRow;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.platform.port.GeoRouter;
import ai.neargo.shop.merchant.dto.StoreVO;
import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import java.util.Optional;
import java.util.Locale;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade;
import ai.neargo.commerce.api.foundation.FoundationQueryFacade.*;
import ai.neargo.shop.commercebridge.ShopCommerceActorAdapter;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Profile("api")
@ConditionalOnProperty(name = "commerce.enabled", havingValue = "true")
public class BizFoundationController {
    private final FoundationQueryFacade queries;
    private final ObjectProvider<MarketPort> markets;
    private final String defaultMarket;

    public BizFoundationController(
            FoundationQueryFacade queries,
            ObjectProvider<MarketPort> markets,
            @Value("${shop.merchant.default-market:CN}") String defaultMarket) {
        this.queries = queries;
        this.markets = markets;
        this.defaultMarket = defaultMarket.trim().toUpperCase(Locale.ROOT);
    }

    public record StoreSetupSubIndustry(String subIndustryCode, String displayName, String businessTypeCode,
                                        String businessTypeDisplayName, long catalogVersion) {}

    public record StoreSetupIndustry(String industryCode, String displayName,
                                     List<StoreSetupSubIndustry> subIndustries) {}

    /**
     * @param mapProvider   建店资料页「地图选点」用哪家地图（TDD-双地图提供方与门店选点 AC1/AC2）：按地区
     *                      （缺省 CN→{@code AMAP}，TW/AE→{@code GOOGLE}，{@code shop.geo.provider-by-market} 可改），
     *                      且<b>该家服务端搜索可用、端上 JS key 也配了</b>才给；否则 null，端上只给手动地址
     * @param mapJsKey      端上画地图用的浏览器 JS key（限定包名 / 域名，本来就要下发）；mapProvider 为 null 时为 null
     * @param mapJsSecurity 高德 JS 安全密钥（{@code AMAP} 才有）；其余为 null
     */
    public record StoreSetupMarket(String market, String displayName, String currency, int currencyScale,
                                   String timeZone, List<StoreSetupIndustry> industries, String mapProvider,
                                   String mapJsKey, String mapJsSecurity) {}

    /**
     * @param otherBusinessTypeCode 顶层行业选「其他」时用的经营类型（{@code shop.merchant.other-business-type}）；
     *                              未配置或该类型未发布时为 null，端上不提供顶层「其他」
     */
    public record StoreSetup(List<StoreSetupMarket> markets, String otherBusinessTypeCode) {}

    /** 行业与子业态的「其他」都用这个码；对应的经营类型见 {@link StoreSetup#otherBusinessTypeCode} */
    public static final String OTHER = StoreVO.OTHER;

    /**
     * 首店可选的经营市场（TDD-注册地区与三步建店 AC5）：<b>只有账号的地区</b>，注册时定下，App 里不再切换。
     * 市场未启用则返回空列表，不补造。行业映射为默认的一对一：每个已发布经营类型 T → 行业 T → 子业态 T → 经营类型 T；
     * 两级都可选「其他」（{@link #OTHER}），由端上追加，不在列表里。
     */
    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/merchant/store-setup")
    public StoreSetup storeSetup() {
        var port = markets.getIfAvailable();
        String accountMarket = accountMarketOf(SecurityUtils.requireUser(),
                auth == null ? null : auth.getIfAvailable(), defaultMarket);
        var market = port == null
                ? Optional.<MarketPort.MarketBrief>empty()
                : port.find(accountMarket).filter(MarketPort.MarketBrief::enabled);
        if (market.isEmpty()) return new StoreSetup(List.of(), null);
        var router = geo == null ? null : geo.getIfAvailable();
        var map = router == null ? null : router.clientMapFor(market.get().market()).orElse(null);
        var dictionaryPort = dictionary == null ? null : dictionary.getIfAvailable();
        return storeSetup(market.get(), queries.businessTypes(ShopCommerceActorAdapter.current()),
                map, otherBusinessType, dictionaryPort == null ? List.of() : dictionaryPort.storeIndustries(),
                org.springframework.context.i18n.LocaleContextHolder.getLocale());
    }

    /**
     * 当前会话的帐号地区（老板的商家登录人 {@code mch_login.market}）。员工会话按部署默认 ——
     * 店员不建首店，这里只是不让他读到别的地区。
     */
    static String accountMarketOf(LoginUser user, MerchantLoginService logins, String defaultMarket) {
        if (logins == null || user.realm() != Realm.MERCHANT || user.subjectKind() != SubjectKind.USR)
            return defaultMarket;
        String market = ai.neargo.common.data.scope.DataScopeContext.executeWithoutScope(() -> logins.marketOf(user.userNo()));
        return market == null ? defaultMarket : market.trim().toUpperCase(Locale.ROOT);
    }

    /** Default one-to-one industry mapping from the actually published business types. */
    static StoreSetup storeSetup(MarketPort.MarketBrief m, List<BusinessType> types) {
        return storeSetup(m, types, null, null);
    }

    /** @param map 该市场的端上地图（{@link GeoRouter#clientMapFor}）；null = 没有地图选点 */
    static StoreSetup storeSetup(MarketPort.MarketBrief m, List<BusinessType> types, GeoRouter.ClientMap map,
                                 String otherBusinessType) {
        return storeSetup(m, types, map, otherBusinessType, List.of(), null);
    }

    /**
     * 行业表（TDD-子行业与能力端验收 B1–B3）：两级树，每个子行业带它的经营类型；只列经营类型已发布且启用的子行业，
     * 行业下没有可用子行业就不列。行业表为空时回落一对一默认映射（B2），与改动前完全一样。
     */
    static StoreSetup storeSetup(MarketPort.MarketBrief m, List<BusinessType> types, GeoRouter.ClientMap map,
                                 String otherBusinessType, List<IndustryRow> rows,
                                 Locale locale) {
        List<StoreSetupIndustry> industries = rows == null || rows.isEmpty() ? defaultIndustries(types)
                : catalogIndustries(types, rows, locale);
        String other = otherBusinessType == null || otherBusinessType.isBlank() ? null
                : types.stream().map(BusinessType::businessTypeCode)
                        .filter(otherBusinessType.trim()::equals).findFirst().orElse(null);
        return new StoreSetup(List.of(new StoreSetupMarket(
                m.market(), m.name(), m.currency(), m.currencyScale(), m.timeZone(), industries,
                map == null ? null : map.provider(), map == null ? null : map.jsKey(),
                map == null ? null : map.jsSecurity())),
                other);
    }

    private static List<StoreSetupIndustry> catalogIndustries(List<BusinessType> types,
                                                               List<IndustryRow> rows,
                                                               Locale locale) {
        var published = new java.util.LinkedHashMap<String, BusinessType>();
        types.forEach(t -> published.put(t.businessTypeCode(), t));
        var out = new java.util.ArrayList<StoreSetupIndustry>();
        rows.stream().filter(r -> r.enabled() && r.subIndustryCode() == null)
                .sorted(java.util.Comparator.comparingInt(IndustryRow::sort))
                .forEach(industry -> {
                    var subs = rows.stream()
                            .filter(r -> r.enabled() && industry.industryCode().equals(r.industryCode())
                                    && r.subIndustryCode() != null && published.containsKey(r.businessTypeCode()))
                            .sorted(java.util.Comparator.comparingInt(IndustryRow::sort))
                            .map(r -> {
                                var type = published.get(r.businessTypeCode());
                                return new StoreSetupSubIndustry(r.subIndustryCode(), r.displayName(locale),
                                        type.businessTypeCode(), type.displayName(), type.catalogVersion());
                            })
                            .toList();
                    if (!subs.isEmpty()) {
                        out.add(new StoreSetupIndustry(industry.industryCode(), industry.displayName(locale), subs));
                    }
                });
        return List.copyOf(out);
    }

    private static List<StoreSetupIndustry> defaultIndustries(List<BusinessType> types) {
        return types.stream()
                .map(t -> new StoreSetupIndustry(t.businessTypeCode(), t.displayName(), List.of(
                        new StoreSetupSubIndustry(t.businessTypeCode(), t.displayName(), t.businessTypeCode(),
                                t.displayName(), t.catalogVersion()))))
                .toList();
    }

    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/business-types")
    public List<BusinessType> types() {
        return queries.businessTypes(ShopCommerceActorAdapter.current());
    }

    @PreAuthorize("@perm.merchantAccount()")
    @GetMapping("/biz/business-types/{typeCode}/plans")
    public PlanCatalog plans(@PathVariable String typeCode) {
        return queries.plans(ShopCommerceActorAdapter.current(), typeCode);
    }

    /** 门店上下文；门店号走查询串，不传 = 所选门店（X-Store-No，09-API设计 §0.6）。 */
    @PreAuthorize("@perm.memberOfSelectedStore(#storeNo?:#selected)")
    @GetMapping("/biz/store/context")
    public HostStoreContext context(@RequestParam(required = false) String storeNo,
                                    @RequestHeader(value = "X-Store-No", required = false) String selected) {
        return storeContext(storeNo == null ? selected : storeNo);
    }

    /**
     * 旧路径，pocket/ai-shop-bapp 切换后删除（10-pocket接口对照表）。
     * @deprecated 用 {@code GET /biz/store/context}
     */
    @Deprecated
    @PreAuthorize("@perm.memberOfSelectedStore(#storeNo)")
    @GetMapping("/biz/stores/{storeNo}/context")
    public HostStoreContext legacyContext(@PathVariable String storeNo) {
        return storeContext(storeNo);
    }

    private HostStoreContext storeContext(String storeNo) {
        var actor = ShopCommerceActorAdapter.current();
        var context = queries.store(actor, new StoreRef(actor.tenantNo(), storeNo));
        // 宿主字段（TDD-B端建店默认经营市场 AC6）：门店名/地址/主体市场与市场元数据，取不到为空
        var port = merchants == null ? null : merchants.getIfAvailable();
        var profile = port == null ? Optional.<MerchantQueryPort.StoreProfile>empty()
                : port.storeProfileOf(context.storeNo());
        var marketPort = markets.getIfAvailable();
        var market = marketPort == null ? Optional.<MarketPort.MarketBrief>empty()
                : profile.map(MerchantQueryPort.StoreProfile::market)
                        .flatMap(marketPort::find);
        var directory = storeDirectory == null ? null : storeDirectory.getIfAvailable();
        var state = directory == null ? Optional.<StoreState>empty()
                : directory.state(context.storeNo());
        return HostStoreContext.of(context, profile, market, state, invoiceCapabilities(actor.tenantNo(), context.entityNo()));
    }

    /** 能力位加上本门店主体的发票资格（台湾发票 P1 S8）；判断与发票模块的拦截相同（{@code Eligibility#permits}）。 */
    private HostStoreContext.Capabilities invoiceCapabilities(String tenantNo, String entityNo) {
        var port = invoiceEligibility == null ? null : invoiceEligibility.getIfAvailable();
        if (entityNo == null || port == null)
            return capabilities.withInvoice(null, !invoiceEnforce);
        var e = port.of(tenantNo, entityNo);
        return capabilities.withInvoice(e.invoiceUsage(), e.permits(invoiceEnforce));
    }

    private ObjectProvider<StoreDirectoryPort> storeDirectory;
    private ObjectProvider<InvoiceEligibilityPort> invoiceEligibility;
    private boolean invoiceEnforce;
    private HostStoreContext.Capabilities capabilities = HostStoreContext.Capabilities.NONE;

    @Autowired
    void setInvoiceEligibility(ObjectProvider<InvoiceEligibilityPort> invoiceEligibility,
                               @Value("${shop.invoice.eligibility.enforce:false}") boolean enforce) {
        this.invoiceEligibility = invoiceEligibility;
        this.invoiceEnforce = enforce;
    }

    /** 能力位（台湾 P0 第十节）：本期按部署配置，默认全关 */
    @Autowired
    void setCapabilities(@Value("${shop.capabilities.onboarding-v2:false}") boolean onboardingV2,
                         @Value("${shop.capabilities.plan-confirmation:false}") boolean planConfirmation) {
        this.capabilities = new HostStoreContext.Capabilities(onboardingV2, planConfirmation);
    }

    @Autowired
    void setStoreDirectory(ObjectProvider<StoreDirectoryPort> storeDirectory) {
        this.storeDirectory = storeDirectory;
    }

    private ObjectProvider<MerchantQueryPort> merchants;
    private ObjectProvider<MerchantLoginService> auth;
    private ObjectProvider<GeoRouter> geo;
    private String otherBusinessType = "";

    /** 账号地区与地图能力用 setter 注入：构造参数是测试按位置传的，见 BizStoreSetupTest */
    @Autowired
    void setAccountMarketSources(ObjectProvider<MerchantLoginService> auth, ObjectProvider<GeoRouter> geo) {
        this.auth = auth;
        this.geo = geo;
    }

    @Value("${shop.merchant.other-business-type:}")
    void setOtherBusinessType(String code) {
        this.otherBusinessType = code == null ? "" : code.trim();
    }

    @Autowired
    void setMerchants(ObjectProvider<MerchantQueryPort> merchants) {
        this.merchants = merchants;
    }

    private ObjectProvider<DictionaryPort> dictionary;

    @Autowired
    void setDictionary(ObjectProvider<DictionaryPort> dictionary) {
        this.dictionary = dictionary;
    }

    @PreAuthorize("@perm.memberOfSelectedStore(#storeNo)")
    @GetMapping("/biz/stores/{storeNo}/subscription")
    public Subscription subscription(@PathVariable String storeNo) {
        var actor = ShopCommerceActorAdapter.current();
        return queries.subscription(actor, new StoreRef(actor.tenantNo(), storeNo));
    }

    private ObjectProvider<ai.neargo.shop.merchant.service.MerchantStaffService> staff;

    @Autowired
    void setStaff(ObjectProvider<ai.neargo.shop.merchant.service.MerchantStaffService> staff) {
        this.staff = staff;
    }

    /** 手持收银机的门店方案状态。没有额度配置，quota 不回，端上按档位默认值（TDD-手持收银机离线同步-第一批 AC1）。 */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    public record PlanStatus(String storeNo, String tier, String planName, Long expiresAt, Usage usage, long serverNow) {}

    public record Usage(int staff) {}

    @PreAuthorize("@perm.memberOfSelectedStore(#store)")
    @GetMapping("/biz/store/plan-status")
    public PlanStatus planStatus(@RequestHeader(ai.neargo.shop.auth.BizContextFilter.STORE_HEADER) String store,
                                 @RequestParam(required = false) String storeNo) {
        if (storeNo != null && !storeNo.equals(store)) {
            throw ai.neargo.shop.common.BizException.of(ai.neargo.shop.common.ErrorCode.FORBIDDEN);
        }
        var actor = ShopCommerceActorAdapter.current();
        var sub = queries.subscription(actor, new StoreRef(actor.tenantNo(), store));
        var plan = sub.currentPlan();
        String tier = plan == null || plan.tier() == null || "FREE".equals(plan.tier()) ? "BASE" : plan.tier();
        var service = staff == null ? null : staff.getIfAvailable();
        int used = service == null ? 0 : (int) service.list(ai.neargo.shop.auth.BizContext.requireMerchantNo()).stream()
                .filter(s -> !s.isOwner() && "ACTIVE".equals(s.status()) && s.roles() != null
                        && s.roles().stream().anyMatch(r -> store.equals(r.storeNo())))
                .count();
        return new PlanStatus(store, tier, plan == null ? null : plan.displayName(),
                plan == null ? null : plan.planEndsAt(), new Usage(used), sub.serverNow());
    }

    @PreAuthorize("@perm.memberOfSelectedStore(#storeNo)")
    @GetMapping("/biz/stores/{storeNo}/entitlements")
    public Entitlements entitlements(@PathVariable String storeNo) {
        var actor = ShopCommerceActorAdapter.current();
        return queries.entitlements(actor, new StoreRef(actor.tenantNo(), storeNo));
    }
}
