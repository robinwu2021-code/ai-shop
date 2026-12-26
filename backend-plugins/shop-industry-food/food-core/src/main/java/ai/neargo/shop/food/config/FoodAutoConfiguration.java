package ai.neargo.shop.food.config;

import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import org.springframework.core.env.Environment;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.food.service.support.EmptyPrepayChecks;
import ai.neargo.shop.food.service.support.TableFees;
import ai.neargo.shop.food.mapper.FoodMappers.FeeSourceBindingMapper;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.impl.UnpaidPickupServiceImpl;
import ai.neargo.shop.food.service.support.ManualDiscounts;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.HandoverReports;
import ai.neargo.shop.food.service.support.WrittenOffKitchenStop;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.service.FoodPickupCallService;
import ai.neargo.shop.food.service.FoodStuckOrderService;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.impl.FoodStuckOrderServiceImpl;
import ai.neargo.shop.food.service.impl.OrderExceptionServiceImpl;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.DirectRefundEventConsumer;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.PaidCheckTables;
import ai.neargo.shop.food.service.support.PrepayBatchTables;
import ai.neargo.shop.food.service.support.PrepayTableTransfer;
import ai.neargo.shop.food.service.support.ReservationPreorderDispatch;
import ai.neargo.shop.food.service.support.ConfigReceipts;
import ai.neargo.shop.food.service.support.ReleasingIdempotency;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.service.support.PrepayTableOccupancy;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.food.service.support.TableRecords;
import ai.neargo.shop.food.service.support.UnfinishedDishes;
import ai.neargo.shop.food.service.support.OrderRecoveryLease;
import ai.neargo.shop.food.service.support.CarryRecheck;
import ai.neargo.shop.food.service.support.UnsettledOrders;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.food.service.CatalogCurrencyService;
import ai.neargo.shop.food.service.impl.CatalogCurrencyServiceImpl;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.service.StoreCalendarSourceService;
import ai.neargo.shop.food.service.impl.StoreCalendarSourceServiceImpl;
import ai.neargo.shop.food.service.MenuCatalogPriceService;
import ai.neargo.shop.food.service.impl.MenuCatalogPriceServiceImpl;
import ai.neargo.shop.food.port.LazyGoodsCatalogQueryPortImpl;
import ai.neargo.shop.food.port.LazyMaterialCatalogQueryPortImpl;
import ai.neargo.shop.food.port.LazyGoodsMetadataQueryPortImpl;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.port.OfflineTableBillPortImpl;
import ai.neargo.shop.food.port.PrepayTableCarts;
import ai.neargo.shop.food.service.support.GuestSessionRenewal;
import ai.neargo.shop.food.mapper.ReservationTableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeAdjustmentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.RecipeMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReservationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SeatMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ServiceCalendarMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableAreaMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOperationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableTokenMapper;
import ai.neargo.shop.food.policy.BundlePublicationSource;
import ai.neargo.shop.food.policy.RecipePublicationSource;
import ai.neargo.shop.food.policy.ReturnOrigins;
import ai.neargo.shop.food.service.BundleService;
import ai.neargo.shop.food.service.DiningBatchQueryService;
import ai.neargo.shop.food.service.DiningIdentityService;
import ai.neargo.shop.food.service.impl.DiningBatchQueryServiceImpl;
import ai.neargo.shop.food.mapper.DiningBatchQueryMapper;
import ai.neargo.shop.food.service.BusinessShareService;
import ai.neargo.shop.food.service.BusinessReturnApprovalService;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.impl.BusinessReturnServiceImpl;
import ai.neargo.shop.food.service.impl.BusinessShareServiceImpl;
import ai.neargo.shop.food.mapper.BusinessSharePlanMapper;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.DiningPricingService;
import ai.neargo.shop.food.service.impl.DiningPricingServiceImpl;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.OfflineTableBillPort;
import ai.neargo.shop.spi.trade.IndustryAfterSalePort;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService;
import ai.neargo.shop.food.service.impl.DiningTransactionRecoveryServiceImpl;
import ai.neargo.shop.food.service.impl.DiningCheckoutServiceImpl;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.service.impl.DiningTenderServiceImpl;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ChargeIntentMapper;
import ai.neargo.shop.food.service.DiningReturnService;
import ai.neargo.shop.food.service.impl.DiningReturnServiceImpl;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.food.service.impl.DiningOrderServiceImpl;
import ai.neargo.shop.food.service.impl.SalesQuotaClaimServiceImpl;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.food.service.impl.DiningPricingFactsServiceImpl;
import ai.neargo.shop.food.service.impl.CheckCartServiceImpl;
import ai.neargo.shop.food.service.impl.FoodTableViewServiceImpl;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartItemMapper;
import ai.neargo.shop.food.service.ConfigRevisionService;
import ai.neargo.shop.food.service.DiningSessionService;
import ai.neargo.shop.food.service.DishService;
import ai.neargo.shop.food.service.ModifierService;
import ai.neargo.shop.food.service.OptionGroupService;
import ai.neargo.shop.food.service.RecipeService;
import ai.neargo.shop.spi.media.MediaAssetQueryPort;
import ai.neargo.shop.food.service.CatalogService;
import ai.neargo.shop.food.service.impl.CatalogServiceImpl;
import ai.neargo.shop.spi.product.DishOfferQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.food.service.MenuChannelBindingService;
import ai.neargo.shop.food.service.impl.MenuChannelBindingServiceImpl;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.food.service.SalesRestrictionService;
import ai.neargo.shop.food.service.impl.StationServiceImpl;
import ai.neargo.shop.food.service.impl.SalesRestrictionServiceImpl;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.service.MenuService;
import ai.neargo.shop.food.service.impl.MenuServiceImpl;
import ai.neargo.shop.food.policy.MenuPublicationSource;
import ai.neargo.shop.food.policy.StationPublicationSource;
import ai.neargo.shop.food.policy.MenuWorkingDefinitionAccess;
import ai.neargo.shop.food.dto.MenuConfigResultVO;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.policy.MenuCompositionSource;
import ai.neargo.shop.food.mapper.FoodMappers.MenuChannelBindingMapper;
import ai.neargo.shop.food.spi.MenuChannelAuthorityPort;
import ai.neargo.shop.food.service.ReservationService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.TableService;
import ai.neargo.shop.food.service.impl.BundleServiceImpl;
import ai.neargo.shop.food.service.impl.CheckServiceImpl;
import ai.neargo.shop.food.service.impl.ConfigRevisionServiceImpl;
import ai.neargo.shop.food.service.impl.DiningSessionServiceImpl;
import ai.neargo.shop.food.service.impl.DishServiceImpl;
import ai.neargo.shop.food.service.impl.ModifierServiceImpl;
import ai.neargo.shop.food.service.impl.OptionGroupServiceImpl;
import ai.neargo.shop.food.service.impl.RecipeServiceImpl;
import ai.neargo.shop.food.service.impl.ReservationServiceImpl;
import ai.neargo.shop.food.service.impl.StoreOperationServiceImpl;
import ai.neargo.shop.food.service.impl.TableServiceImpl;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.inventory.MaterialCatalogQueryPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.product.SpecValueCatalogQueryPort;
import java.util.Optional;
import java.util.Locale;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 餐饮模块装配入口。 */
@AutoConfiguration(afterName = {"org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration",
        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration"})
@Import({ai.neargo.shop.food.port.FoodStoreRelinkFactsPortImpl.class, FoodPersistenceConfiguration.class,
        FoodWriteGuardConfiguration.class, FoodOperationsConfiguration.class, FoodProductPortConfiguration.class, FoodMaterialSourceConfiguration.class})
@ConditionalOnFoodEnabled
@EnableConfigurationProperties(FoodProperties.class)
public class FoodAutoConfiguration {
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(CatalogCurrencyService.class)
    CatalogCurrencyService catalogCurrencyService(ObjectProvider<GoodsCatalogQueryPort> goods,
            ObjectProvider<CatalogPriceSourcePort> markets,
            ObjectProvider<MarketPort> homeMarkets,
            @Value("${shop.merchant.default-market:CN}") String homeMarket,
            @Value("${shop.food.commerce.catalog-currency.enabled:false}") boolean enabled) {
        return new CatalogCurrencyServiceImpl(new LazyGoodsCatalogQueryPortImpl(goods), markets::getIfAvailable,
                enabled, Clock.systemUTC()).withLocalCurrency(() -> homeCurrency(homeMarkets.getIfAvailable(),
                        homeMarket.trim().toUpperCase(Locale.ROOT)));
    }

    private static String homeCurrency(MarketPort markets, String market) {
        if (markets == null && "CN".equals(market)) return "CNY";
        return Optional.ofNullable(markets).flatMap(port -> port.find(market))
                .map(MarketPort.MarketBrief::currency)
                .orElseThrow(() -> BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(StoreCalendarSourceService.class)
    StoreCalendarSourceService storeCalendarSourceService(
            StorePolicyMapper policies, ServiceCalendarMapper calendars,
            ObjectProvider<StoreCardQueryPort> stores, ObjectMapper json,
            @Qualifier("transactionManager") PlatformTransactionManager manager) {
        return new StoreCalendarSourceServiceImpl(
                policies, calendars, stores::getIfAvailable, json, manager, Clock.systemUTC());
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(MenuCatalogPriceService.class)
    MenuCatalogPriceService menuCatalogPriceService(ConfigRevisionService revisions,
            ObjectProvider<CatalogPriceSourcePort> prices, ObjectMapper json) {
        return new MenuCatalogPriceServiceImpl(revisions, prices::getIfAvailable, json, Clock.systemUTC());
    }

    private static GoodsCatalogQueryPort lazyGoods(ObjectProvider<GoodsCatalogQueryPort> provider) {
        return new LazyGoodsCatalogQueryPortImpl(provider);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    ConfigReceipts configReceipts(OperationReceiptMapper receipts,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new ConfigReceipts(receipts, manager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(ConfigRevisionService.class)
    ConfigRevisionService configRevisionService(ConfigRevisionMapper revisions, ProductPorts ports,
            ConfigReceipts actions, RequestIdempotencyPort idem,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher, ObjectMapper json,
            @Qualifier("transactionManager") PlatformTransactionManager manager,
            ObjectProvider<GoodsCatalogQueryPort> goods, ObjectProvider<SpecValueCatalogQueryPort> specs,
            @Value("${shop.food.bundle-publication-enabled:false}") boolean bundlePublicationEnabled,
            RecipeMapper recipeHeads, RecipeLineMapper recipeLines, RecipeAdjustmentMapper recipeAdjustments,
            ai.neargo.shop.food.spi.FoodMaterialSource materialCatalog,
            @Value("${shop.food.recipe-publication-enabled:false}") boolean recipePublicationEnabled,
            ObjectProvider<MenuWorkingDefinitionAccess> workingMenus, DishProfiles dishes,
            MenuChannelBindingMapper channelBindings, StationMapper stationHeads,
            ObjectProvider<MenuChannelAuthorityPort> channelAuthority,
            @Value("${shop.food.menu-publication-enabled:false}") boolean menuPublicationEnabled,
            @Value("${shop.food.station-publication-enabled:false}") boolean stationPublicationEnabled,
            CatalogCurrencyService currencies,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager productManager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager) {
        GoodsCatalogQueryPort catalog = new LazyGoodsCatalogQueryPortImpl(goods);
        return new ConfigRevisionServiceImpl(revisions, ports.modifiers(), ports.options(), actions, idem,
                publisher, json, manager, catalog, (entity, numbers) -> specs.getObject().getValues(entity, numbers),
                Clock.systemUTC(), new BundlePublicationSource(ports.bundles(), () -> bundlePublicationEnabled),
                new RecipePublicationSource(recipeHeads, recipeLines, recipeAdjustments, ports.options(),
                        () -> recipePublicationEnabled, json),
                materialCatalog.port(),
                menuPublicationEnabled ? new MenuPublicationSource(new MenuWorkingDefinitionAccess() {
                    @Override
                    public MenuConfigResultVO capture(String entity, String store, String menu, boolean lock) {
                        return workingMenus.getObject().capture(entity, store, menu, lock);
                    }
                    @Override public long currentVersion(String entity, String store, String menu, boolean lock) {
                        return workingMenus.getObject().currentVersion(entity, store, menu, lock);
                    }
                    @Override public void advance(String entity, String store, String menu, long version,
                            FnbConfigRevision revision) {
                        workingMenus.getObject().advance(entity, store, menu, version, revision);
                    }
                }, dishes, ports.options(), channelBindings, json) : null,
                stationPublicationEnabled
                        ? new StationPublicationSource(stationHeads, ports.routes(), () -> true) : null,
                channelAuthority::getIfAvailable, channelBindings, currencies).withStoreMenus(ports.menus())
                .withProductTransactions(productManager).withIndustryTransactions(industryManager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(CatalogService.class)
    CatalogService catalogService(ProductPorts ports, ServiceCalendarMapper calendars,
            GuestSessionMapper sessions, ConfigRevisionService revisions, StoreOperationService operation,
            SalesRestrictionService restrictions, ObjectProvider<StoreCardQueryPort> stores,
            ObjectProvider<GoodsCatalogQueryPort> goods, ObjectProvider<DishOfferQueryPort> offers, ObjectMapper json,
            @Qualifier("transactionManager") PlatformTransactionManager manager,
            @Value("${shop.food.prepay-composition-enabled:false}") boolean prepayComposition,
            @Value("${shop.inventory.stock-authority:PLATFORM}") String stockAuthority,
            ObjectProvider<InvManagedPort> managed) {
        GoodsCatalogQueryPort catalog = new LazyGoodsMetadataQueryPortImpl(goods);
        return new CatalogServiceImpl(ports.menus(), calendars, sessions, revisions, operation, restrictions,
                numbers -> stores.getObject().cards(numbers), catalog,
                (entity, store, numbers) -> offers.getObject().getOffers(entity, store, numbers),
                json, manager, Clock.systemUTC()).withPrepayComposition(prepayComposition)
                .withStockRules(stockAuthority, managed::getIfAvailable);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(StationService.class)
    StationService stationService(StationMapper stations, ProductPorts ports, ConfigReceipts actions,
            RequestIdempotencyPort idem, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager productManager,
            ObjectProvider<GoodsCatalogQueryPort> goods) {
        return new StationServiceImpl(stations, ports.routes(), actions, ReleasingIdempotency.wrap(idem), json,
                manager, productManager, lazyGoods(goods));
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(SalesRestrictionService.class)
    SalesRestrictionService salesRestrictionService(ProductPorts ports, StorePolicyMapper policies,
            ConfigReceipts actions, RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<GoodsCatalogQueryPort> goods,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher) {
        return new SalesRestrictionServiceImpl(ports.quotas(), policies, actions,
                ReleasingIdempotency.wrap(idem), json, manager, Clock.systemUTC(), lazyGoods(goods), publisher);
    }

    /** 收银机离线快照 · 餐饮菜单（TDD-手持收银机离线同步-第一批）；商品行由商品域的端口提供，没有就不注册。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnBean(ai.neargo.shop.spi.store.StoreGoodsSnapshotPort.class)
    ai.neargo.shop.food.port.DineMenuSnapshotSource dineMenuSnapshotSource(DishProfiles dishes,
            ProductPorts ports, ai.neargo.shop.spi.store.StoreGoodsSnapshotPort goods) {
        return new ai.neargo.shop.food.port.DineMenuSnapshotSource(dishes, ports.quotas(), goods, Clock.systemUTC());
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(MenuChannelBindingService.class)
    MenuChannelBindingService menuChannelBindingService(MenuChannelBindingMapper bindings, ProductPorts ports,
            ConfigReceipts actions, RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<MenuChannelAuthorityPort> authority, FoodSchemaReady schema) {
        return new MenuChannelBindingServiceImpl(bindings, ports.menus(), actions, ReleasingIdempotency.wrap(idem),
                json, manager, authority::getIfAvailable)
                .withTables(schema.has(FoodIndustryTables.CHANNEL_BINDINGS));
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(MenuService.class)
    MenuServiceImpl menuService(StorePolicyMapper policies, ProductPorts ports,
            ObjectProvider<GoodsCatalogQueryPort> goods, MenuChannelBindingMapper channels,
            ObjectProvider<MenuChannelAuthorityPort> channelAuthority,
            ConfigReceipts actions, RequestIdempotencyPort idem,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            CatalogCurrencyService currencies, FoodSchemaReady schema) {
        return new MenuServiceImpl(ports.menus(), policies, actions, ReleasingIdempotency.wrap(idem), publisher, json,
                manager, Clock.systemUTC(), new MenuCompositionSource(ports.menus(),
                        new LazyGoodsMetadataQueryPortImpl(goods), ports.options()), channels,
                channelAuthority::getIfAvailable, currencies)
                .withChannelTables(schema.has(FoodIndustryTables.CHANNEL_BINDINGS));
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(RecipeService.class)
    RecipeService recipeService(RecipeMapper heads, RecipeLineMapper lines, ConfigReceipts actions,
            RecipeAdjustmentMapper adjustments, ProductPorts ports,
            RequestIdempotencyPort idem, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager productManager,
            ObjectProvider<GoodsCatalogQueryPort> catalogs, ai.neargo.shop.food.spi.FoodMaterialSource materials,
            CatalogCurrencyService currencies) {
        GoodsCatalogQueryPort catalog = new LazyGoodsCatalogQueryPortImpl(catalogs);
        return new RecipeServiceImpl(heads, lines, actions, ReleasingIdempotency.wrap(idem), json, manager, catalog,
                materials.port(),
                adjustments, ports.options(), currencies).withProductTransactions(productManager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(BundleService.class)
    BundleService bundleService(ProductPorts ports, ConfigReceipts actions, RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<GoodsCatalogQueryPort> catalogs,
            CatalogCurrencyService currencies) {
        GoodsCatalogQueryPort catalog = new LazyGoodsCatalogQueryPortImpl(catalogs);
        return new BundleServiceImpl(ports.bundles(), actions, idem, json, manager, catalog, currencies);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(ModifierService.class)
    ModifierService modifierService(ProductPorts ports, ConfigReceipts actions, RequestIdempotencyPort idem,
            ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<GoodsCatalogQueryPort> catalogs,
            CatalogCurrencyService currencies) {
        GoodsCatalogQueryPort catalog = new LazyGoodsCatalogQueryPortImpl(catalogs);
        return new ModifierServiceImpl(ports.modifiers(), actions, idem, json, manager, catalog, currencies);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(OptionGroupService.class)
    OptionGroupService optionGroupService(ProductPorts ports, ConfigReceipts actions, RequestIdempotencyPort idem,
            ObjectMapper json, @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            DishProfiles dishes, ObjectProvider<GoodsCatalogQueryPort> catalogs,
            ObjectProvider<SpecValueCatalogQueryPort> specs,
            CatalogCurrencyService currencies) {
        GoodsCatalogQueryPort catalog = new LazyGoodsMetadataQueryPortImpl(catalogs);
        return new OptionGroupServiceImpl(ports.options(), actions, ReleasingIdempotency.wrap(idem), json, manager,
                dishes, ports.modifiers(), catalog,
                (entity, numbers) -> specs.getObject().getValues(entity, numbers), currencies);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DishService.class)
    DishService dishService(DishProfiles dishes, ConfigReceipts actions, RequestIdempotencyPort idem,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRODUCT_TX_MANAGER) PlatformTransactionManager manager,
            ObjectProvider<GoodsCatalogQueryPort> catalogs, ProductPorts ports,
            ObjectProvider<MediaAssetQueryPort> media,
            CatalogCurrencyService currencies) {
        // Resolve on invocation so optional food-off/remote-client assembly never substitutes catalog facts.
        GoodsCatalogQueryPort catalog = new LazyGoodsMetadataQueryPortImpl(catalogs);
        return new DishServiceImpl(dishes, actions, ReleasingIdempotency.wrap(idem), publisher, json, manager,
                catalog, ports.options(),
                (entity, store, keys) -> media.getObject().getAssets(entity, store, keys), currencies);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(StoreOperationService.class)
    StoreOperationService storeOperationService(StorePolicyMapper policies, OperationReceiptMapper actions,
            ServiceCalendarMapper calendars,
            RequestIdempotencyPort idempotency, @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            ObjectMapper json, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new StoreOperationServiceImpl(policies, actions, calendars, idempotency, publisher, json, manager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(TableService.class)
    TableService tableService(TableAreaMapper areas, TableMapper tables, OperationReceiptMapper actions,
            RequestIdempotencyPort idem, ReservationTableMapper reservationTables,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new TableServiceImpl(areas, tables, actions, idem, manager, reservationTables);
    }

    /** 整桌操作记录：只读。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    TableRecords tableRecords(CheckMapper checks, TableMapper tables, TableOccupancyMapper occupancies,
            TableOperationMapper operations, OperationReceiptMapper receipts, OrderBatchMapper batches,
            OrderLineMapper lines, CoreOrderBindingMapper bindings, CheckCartMapper carts, GuestSessionMapper sessions,
            KitchenTaskMapper tasks, KitchenEventMapper events, ReturnMapper returns, ReturnItemMapper returnItems,
            ReturnActionMapper returnActions, FoodReturnAmendmentMapper approvals, SettlementMapper settlements,
            TableOccupancyOperations tableOps, ObjectMapper json, ObjectProvider<IndustryStoreOrderPort> storeOrders) {
        return new TableRecords(new TableRecords.Orders(checks, tables, occupancies, operations, receipts, batches,
                lines, bindings, carts, sessions), new TableRecords.Followups(tasks, events, returns, returnItems,
                returnActions, approvals, settlements), tableOps, json).withStoreOrders(storeOrders::getIfAvailable);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    GuestSessionRenewal guestSessionRenewal(GuestSessionMapper sessions, TableTokenMapper tokens) {
        return new GuestSessionRenewal(sessions, tokens, Clock.systemUTC());
    }

    /** 清台、放台、先付到时后关桌车。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    PrepayTableCarts prepayTableCarts(CheckCartService carts) {
        return carts::closeTableCarts;
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningSessionService.class)
    DiningSessionService diningSessionService(TableAreaMapper areas, TableMapper tables,
            TableTokenMapper tokens,
            GuestSessionMapper sessions, OperationReceiptMapper actions,
            RequestIdempotencyPort idem, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new DiningSessionServiceImpl(
                areas,tables,tokens,sessions,actions,ReleasingIdempotency.wrap(idem),manager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningTransactionRecoveryService.class)
    DiningTransactionRecoveryService diningTransactionRecoveryService(OrderBatchMapper batches,
            SettlementMapper settlements, ReturnMapper returns, DiningOrderService orders,
            DiningCheckoutService checkout, DiningReturnService afterSales, SettlementItemMapper items,
            CoreOrderBindingMapper bindings,
            ObjectProvider<CheckCartService> carts, ObjectProvider<SalesQuotaClaimService> quotas,
            ObjectProvider<KitchenTaskService> kitchen, OrderExceptionService exceptions,
            WrittenOffKitchenStop writtenOff, HandoverReports handovers,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new DiningTransactionRecoveryServiceImpl(batches, settlements, returns, orders, checkout,
                afterSales, Clock.systemUTC(), manager, orderManager).withPaidLookup(items)
                .withCartSettlement(carts.getIfAvailable()).withQuotaSettlement(quotas.getIfAvailable())
                .withKitchenDispatch(kitchen.getIfAvailable()).withPrepayExpiry(bindings)
                .withOrderExceptions(exceptions).withWrittenOffStops(writtenOff)
                .withHandoverReports(handovers);
    }

    /** 要店员处理的点单异常：厨房受理与缺货退菜都看它的处理结果。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    OrderExceptionRecords orderExceptionRecords(OrderExceptionMapper exceptions, OrderBatchMapper batches,
            TableOccupancyMapper occupancies,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new OrderExceptionRecords(exceptions, batches, publisher, json, Clock.systemUTC(), manager)
                .withOccupancies(occupancies);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(OrderExceptionService.class)
    OrderExceptionService orderExceptionService(OrderExceptionMapper exceptions, OrderBatchMapper batches,
            OrderLineMapper lines, CoreOrderBindingMapper bindings, SettlementMapper settlements,
            SettlementItemMapper settlementItems, OrderExceptionRecords records, ObjectProvider<KitchenTaskService> kitchen,
            ObjectProvider<BusinessReturnService> returns, ObjectProvider<ReservationPreorderDispatch> preorders,
            ObjectProvider<BusinessReturnApprovalService> approvals, ObjectProvider<IndustryStoreOrderPort> storeOrders) {
        return new OrderExceptionServiceImpl(exceptions, batches, lines, bindings, settlements, settlementItems,
                records, kitchen::getObject, returns::getObject, Clock.systemUTC())
                .withPreorders(preorders::getIfAvailable)
                .withRefundedStops(approvals::getObject, storeOrders::getIfUnique);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DirectRefundEventConsumer.class)
    DirectRefundEventConsumer directRefundEventConsumer(ObjectProvider<OrderExceptionService> exceptions,
            @Qualifier(ModuleDataSources.COMMON_TX_MANAGER) ObjectProvider<PlatformTransactionManager> outboxManager,
            ObjectMapper json) {
        return new DirectRefundEventConsumer(exceptions, outboxManager, json);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(FoodStuckOrderService.class)
    FoodStuckOrderService foodStuckOrderService(OrderBatchMapper batches, SettlementMapper settlements,
            ReturnMapper returns, DiningOrderService orders, DiningCheckoutService checkout,
            DiningReturnService afterSales, OrderExceptionService exceptions) {
        return new FoodStuckOrderServiceImpl(batches, settlements, returns, orders, checkout, afterSales, exceptions,
                Clock.systemUTC());
    }

    /** 已付事件立刻受理结账；轮询任务仍是兜底（R1，见餐饮-复用商品订单基座-优化清单）。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(ai.neargo.shop.food.service.support.DiningPaidEventConsumer.class)
    ai.neargo.shop.food.service.support.DiningPaidEventConsumer diningPaidEventConsumer(
            ObjectProvider<DiningTransactionRecoveryService> recovery, ObjectMapper json) {
        return new ai.neargo.shop.food.service.support.DiningPaidEventConsumer(recovery, json);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningCheckoutService.class)
    DiningCheckoutService diningCheckoutService(CheckCartService carts, OrderBatchMapper batches,
            CoreOrderBindingMapper bindings, SettlementMapper settlements, SettlementItemMapper items,
            ChargeIntentMapper intents, SalesQuotaClaimService quotas, ObjectProvider<IndustryCheckoutPort> core,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager, DiningPostpayCheckout postpay,
            ObjectProvider<PrepayTableOccupancy> prepayTables,
            @Value("${shop.food.h5.return-origins:}") String returnOrigins) {
        var service = new DiningCheckoutServiceImpl(carts, batches, bindings, settlements, items, intents, quotas,
                core::getIfUnique, publisher, json, Clock.systemUTC(), manager, orderManager);
        service.setPostpay(postpay);
        service.setPrepayTables(prepayTables::getIfAvailable);
        service.setReturnOrigins(ReturnOrigins.of(List.of(returnOrigins.split(","))));
        return service;
    }

    /** 一道菜分成的份：赠菜、按份拆 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    LinePortions linePortions(OrderLinePortionMapper portions, LineGiftMapper gifts, ReturnMapper returns,
            ObjectMapper json) {
        return new LinePortions(portions, gifts, returns, json);
    }

    /** 人工折扣：后付结帐与先付下单共用 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    ManualDiscounts manualDiscounts(OperationReceiptMapper receipts, ObjectProvider<ManagerGrantPort> grants,
            ObjectMapper json) {
        return new ManualDiscounts(grants::getIfUnique, receipts, json, Clock.systemUTC());
    }

    /** 订单改造 V2：后付一桌结帐建一张门店订单 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    DiningPostpayCheckout diningPostpayCheckout(OrderBatchMapper batches, OrderLineMapper lines,
            CoreOrderBindingMapper bindings, CheckMapper checks, SettlementMapper settlements,
            SettlementItemMapper items, ObjectProvider<IndustryOrderPort> roots,
            ObjectProvider<IndustryStoreOrderPort> storeOrders, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager,
            @Qualifier("foodOutboxPublisher") ObjectProvider<OutboxPublisher> publisher,
            OrderComponentMapper components, ReturnMapper returns, ReturnItemMapper returnItems,
            PickupReceipts pickups, ManualDiscounts discounts,
            ObjectProvider<CashSteps> cashSteps, LinePortions portions, FeeSourceBindingMapper feeSources,
            ObjectProvider<IndustryTableFeePort> tableFees, Environment environment) {
        var steps = cashSteps.getIfAvailable();
        return new DiningPostpayCheckout(batches, lines, bindings, checks, settlements, items,
                roots::getIfUnique, storeOrders::getIfUnique, json, Clock.systemUTC(), manager)
                .withOrderManager(orderManager).withEvents(publisher.getIfAvailable())
                .withReturns(components, returns, returnItems)
                .withCashStep(steps == null ? currency -> 1 : steps::of)
                .withPickups(pickups)
                .withPortions(portions)
                .withTableFees(FoodFeatures.of(environment).fees()
                        ? new TableFees(feeSources, checks, tableFees::getIfUnique) : null)
                .withManualDiscounts(discounts);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    PickupReceipts pickupReceipts(OrderBatchMapper batches, OperationReceiptMapper receipts, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new PickupReceipts(batches, receipts, json, Clock.systemUTC(), orderManager);
    }

    /** 店员后付外带里没收到钱的 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    UnpaidPickupServiceImpl unpaidPickupService(OrderBatchMapper batches, PickupReceipts receipts,
            DiningPostpayCheckout checkout, ObjectProvider<FoodPickupCallService> calls,
            WrittenOffKitchenStop stops) {
        return new UnpaidPickupServiceImpl(batches, receipts, checkout).withCalls(calls::getIfAvailable)
                .withKitchenStop(() -> stops);
    }

    /** 上菜、交给骑手后报给零售，没报成的补报 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    HandoverReports handoverReports(OrderBatchMapper batches, OrderLineMapper lines, ReturnItemMapper returns,
            OperationReceiptMapper receipts, ObjectMapper json, ObjectProvider<IndustryFulfillmentPort> retail,
            ObjectProvider<KitchenTaskService> kitchen) {
        return new HandoverReports(batches, lines, returns, receipts, json, retail::getIfUnique, kitchen::getObject,
                Clock.systemUTC());
    }

    /** 作废的外带把没开始做的菜停掉 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    WrittenOffKitchenStop writtenOffKitchenStop(PickupReceipts receipts, DiningPostpayCheckout checkout,
            ObjectProvider<BusinessReturnService> returns, ObjectProvider<BusinessReturnApprovalService> approvals) {
        return new WrittenOffKitchenStop(receipts, checkout, returns::getObject, approvals::getObject);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    OfflineTableBillPort offlineTableBillPort(TableMapper tables,
            TableOccupancyMapper occupancies, CheckMapper checks, DiningPostpayCheckout postpay) {
        return new OfflineTableBillPortImpl(tables, occupancies, checks, postpay);
    }

    /** 一桌后付的帐单（只读）；收款走结帐建的门店订单（订单改造 V2） */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningTenderService.class)
    DiningTenderService diningTenderService(DiningPostpayCheckout postpay) {
        return new DiningTenderServiceImpl(postpay);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningReturnService.class)
    DiningReturnService diningReturnService(CheckCartService carts, OrderBatchMapper batches,
            CoreOrderBindingMapper bindings, OrderLineMapper lines, CoreLineAllocationMapper allocations,
            ReturnMapper returns, ReturnItemMapper items, ObjectProvider<IndustryAfterSalePort> core,
            ObjectMapper json, @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new DiningReturnServiceImpl(carts, batches, bindings, lines, allocations, returns, items,
                core::getIfUnique, json, Clock.systemUTC(), manager, orderManager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(SalesQuotaClaimService.class)
    SalesQuotaClaimService salesQuotaClaimService(ProductPorts ports, StorePolicyMapper policies,
            OrderBatchMapper batches) {
        return new SalesQuotaClaimServiceImpl(ports.quotas(), policies, batches, Clock.systemUTC());
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningOrderService.class)
    DiningOrderService diningOrderService(CheckCartService carts, DiningPricingFactsService facts,
            StoreOperationService policies, SalesQuotaClaimService quotas, CheckCartMapper cartRows,
            StorePolicyMapper policyRows, OrderBatchMapper batches, CoreOrderBindingMapper bindings,
            OrderLineMapper lines, CoreLineAllocationMapper allocations, OrderComponentMapper components,
            OperationReceiptMapper actions,
            ObjectProvider<IndustryOrderPort> orders,
            ObjectProvider<PricingCheckoutPort> pricing, ObjectMapper json, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            KitchenTaskService kitchen, @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            ObjectProvider<DiningCheckoutService> checkout, ObjectProvider<DiningIdentityService> identities,
            ObjectProvider<TableOccupancyOperations> tableOps, ObjectProvider<PrepayTableOccupancy> prepayTables,
            ObjectProvider<BusinessReturnService> returns, DiningPostpayCheckout postpay, ManualDiscounts discounts,
            @Value("${shop.food.takeaway-postpay-enabled:false}") boolean takeawayPostpay,
            @Value("${shop.food.prepay-composition-enabled:false}") boolean prepayComposition) {
        return new DiningOrderServiceImpl(carts, facts, policies, quotas, cartRows, policyRows, batches,
                bindings, lines, allocations, orders::getIfUnique, pricing::getIfUnique, json, Clock.systemUTC(), manager,
                kitchen, publisher, components, actions).withSettlements(checkout::getIfAvailable)
                .withIdentities(identities::getIfAvailable).withTables(tableOps::getIfAvailable)
                .withPrepayTables(prepayTables::getIfAvailable).withReturns(returns::getIfAvailable)
                .withTakeawayPostpay(postpay, takeawayPostpay).withPrepayComposition(prepayComposition)
                .withManualDiscounts(discounts);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningPricingService.class)
    DiningPricingService diningPricingService(CheckCartService carts, ObjectProvider<PricingCheckoutPort> pricing) {
        return new DiningPricingServiceImpl(carts, pricing::getIfUnique);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningPricingFactsService.class)
    DiningPricingFactsService diningPricingFactsService(CheckCartService carts, CatalogService catalog,
            ConfigRevisionService revisions, SalesRestrictionService restrictions,
            ObjectProvider<DishOfferQueryPort> offers, ObjectProvider<StoreCardQueryPort> stores, ObjectMapper json) {
        return new DiningPricingFactsServiceImpl(carts, catalog, revisions,
                (entity, store, numbers) -> offers.getObject().getOffers(entity, store, numbers), restrictions,
                numbers -> stores.getObject().cards(numbers), json);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(CheckCartService.class)
    CheckCartService checkCartService(CheckCartMapper carts, CheckCartItemMapper items, CheckMapper checks,
            GuestSessionMapper sessions, SeatMapper seats, TableOccupancyMapper occupancies,
            TableAreaMapper areas, TableMapper tables, OperationReceiptMapper actions, RequestIdempotencyPort idem,
            CatalogService catalog,
            ObjectProvider<StoreCardQueryPort> stores, ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new CheckCartServiceImpl(carts,items,checks,sessions,seats,occupancies,areas,tables,actions,
                ReleasingIdempotency.wrap(idem),
                catalog,numbers -> stores.getObject().cards(numbers),json,manager,Clock.systemUTC());
    }

    /** 桌面同步（TDD-餐饮点餐事件与旁路 P3）；会话核验借本进程的购物车服务，换成别的实现就不装。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(FoodTableViewService.class)
    FoodTableViewService foodTableViewService(CheckCartService carts, CheckMapper checks, TableMapper tables,
            GuestSessionMapper sessions, CheckCartMapper cartRows, OrderBatchMapper batches, OrderLineMapper lines,
            SettlementMapper settlements, ObjectProvider<StoreOperationService> policies,
            ObjectProvider<TableOccupancyOperations> tableOps, ObjectProvider<DiningPostpayCheckout> postpay,
            ObjectProvider<ai.neargo.shop.spi.product.GoodsCatalogQueryPort> goods) {
        if (!(carts instanceof CheckCartServiceImpl local))
            throw new IllegalStateException("Table view requires the local cart service");
        return new FoodTableViewServiceImpl(local, checks, tables, sessions, cartRows, batches, lines, settlements,
                Clock.systemUTC()).withPolicies(policies.getIfAvailable()).withOccupancies(tableOps::getIfAvailable)
                .withBill(postpay::getIfAvailable, goods::getIfAvailable);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(CheckService.class)
    CheckService checkService(
            CheckMapper checks,TableAreaMapper areas,TableMapper tables,
            TableOccupancyMapper occupancy,
            SeatMapper seats,
            TableOperationMapper operations,
            GuestSessionMapper sessions,OperationReceiptMapper actions,
            StoreOperationService policies,RequestIdempotencyPort idem,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,ObjectMapper json,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager, ReservationTableMapper reservationTables,
            ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager) {
        return new CheckServiceImpl(checks,areas,tables,occupancy,seats,operations,
                sessions,actions,policies,ReleasingIdempotency.wrap(idem),publisher,json,manager,reservationTables,industry,industryManager);
    }

    /** 预点单服务以外动桌台的入口（放台、先付占用、清台确认）；规则与预点单服务用的是同一份。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(TableOccupancyOperations.class)
    TableOccupancyOperations tableOccupancyOperations(TableAreaMapper areas, TableMapper tables,
            TableOccupancyMapper occupancy, TableOperationMapper operations, ReservationTableMapper reservationTables,
            FoodIndustryOperationsMapper industry, ObjectMapper json, ObjectProvider<DiningSessionService> sessions,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager industryManager) {
        return new TableOccupancyOperations(areas, tables, occupancy, operations, reservationTables, industry,
                industryManager, json, (entity, store, table, actor) ->
                        sessions.getObject().revokeUnseatedSessions(entity, store, table, actor));
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(PrepayTableOccupancy.class)
    PrepayTableOccupancy prepayTableOccupancy(OrderBatchMapper batches, StoreOperationService policies,
            TableOccupancyOperations tables, ObjectProvider<PrepayTableCarts> carts,
            ObjectProvider<PrepayTableTransfer> transfers, ObjectProvider<CheckService> checks) {
        return new PrepayTableOccupancy(new PrepayDiningBatches(batches, policies, Clock.systemUTC())
                .withOccupancies(() -> tables), tables, carts::getIfAvailable)
                .withTransfers(transfers::getIfAvailable)
                .withChecks(() -> checks.getIfAvailable() instanceof EmptyPrepayChecks local ? local : null);
    }

    /** 这桌的菜厨房做完了没有：放台、取消开台、付清后转待清共用。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    UnfinishedDishes unfinishedDishes(CheckMapper checks, FoodIndustryOperationsMapper industry,
            ReturnItemMapper returns, LinePortions portions, OrderExceptionRecords exceptions) {
        return new UnfinishedDishes(checks, industry, returns, portions, exceptions);
    }

    /** 桌上还不知道送成没有的点菜：取消开桌前补查，帐单列表标出来。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    UnsettledOrders unsettledOrders(OrderBatchMapper batches, ObjectProvider<DiningOrderService> orders,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new UnsettledOrders(batches, new CarryRecheck(batches, new OrderRecoveryLease(batches, manager),
                orders::getObject, Clock.systemUTC()));
    }

    /** 付清后桌子等菜上完再转待清（TDD-餐饮付清后等菜上完再清台）。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    PaidCheckTables paidCheckTables(CheckMapper checks, OrderLineMapper lines, UnfinishedDishes unfinished,
            TableOccupancyOperations tables) {
        return new PaidCheckTables(checks, lines, unfinished, tables);
    }

    /** 先付桌换到空桌（TDD-餐饮先付换桌与完成 §2）。 */
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    PrepayTableTransfer prepayTableTransfer(TableOccupancyOperations tables,
            ObjectProvider<DiningSessionService> sessions, ObjectProvider<CheckCartService> carts,
            OrderBatchMapper batches, OrderExceptionMapper exceptions, StoreOperationService policies,
            @Qualifier("foodOutboxPublisher") OutboxPublisher publisher,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new PrepayTableTransfer(tables, sessions::getObject, carts::getObject,
                new PrepayDiningBatches(batches, policies, Clock.systemUTC()).withOccupancies(() -> tables),
                new PrepayBatchTables(batches, exceptions, publisher, manager));
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(ReservationService.class)
    ReservationService reservationService(ReservationMapper mapper, ReservationTableMapper reservationTables,
            TableAreaMapper areas, TableMapper tables, TableOccupancyMapper occupancy, OperationReceiptMapper actions,
            CheckService checks, StoreOperationService policies, RequestIdempotencyPort idem, ObjectMapper json,
            ObjectProvider<StoreCardQueryPort> stores, @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager tradeManager) {
        return new ReservationServiceImpl(mapper, reservationTables, areas, tables, occupancy, actions,
                checks, policies, ReleasingIdempotency.wrap(idem), json, numbers -> stores.getObject().cards(numbers), manager, tradeManager,
                Clock.systemUTC());
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(DiningBatchQueryService.class)
    DiningBatchQueryService diningBatchQueryService(DiningBatchQueryMapper mapper,
            ObjectProvider<StoreCardQueryPort> stores, ObjectProvider<IndustryOrderPort> orders,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager manager) {
        return new DiningBatchQueryServiceImpl(mapper, numbers -> stores.getObject().cards(numbers), manager)
                .withOrders(orders::getIfUnique);
    }
    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(BusinessReturnService.class)
    BusinessReturnService businessReturnService(OrderBatchMapper batches, CoreOrderBindingMapper bindings,
            OrderLineMapper lines, CoreLineAllocationMapper allocations, OrderComponentMapper components,
            ReturnMapper returns, ReturnItemMapper items, ReturnActionMapper actions,
            ObjectProvider<IndustryOrderPort> orders, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new BusinessReturnServiceImpl(batches, bindings, lines, allocations, components, returns, items,
                actions, orders::getIfAvailable, json, Clock.systemUTC(), manager, orderManager);
    }

    @Bean
    @Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
    @ConditionalOnMissingBean(BusinessShareService.class)
    BusinessShareService businessShareService(BusinessSharePlanMapper plans, CheckMapper checks,
            OrderBatchMapper batches, OrderLineMapper lines, CoreOrderBindingMapper bindings,
            CoreLineAllocationMapper allocations, RequestIdempotencyPort idem, ObjectMapper json,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager orderManager) {
        return new BusinessShareServiceImpl(plans, checks, batches, lines, bindings, allocations,
                ReleasingIdempotency.wrap(idem), json, manager, orderManager);
    }

    @Bean
    @ConditionalOnProperty(prefix = "shop.food.migration", name = "mode", havingValue = "off")
    FoodSchemaReady foodSchemaOff() { return FoodSchemaReady.off(); }

}
