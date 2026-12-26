package ai.neargo.shop.beauty.scenario;

import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.beauty.dto.PublicServiceBriefVO;
import ai.neargo.shop.beauty.service.ServiceCatalogQueryService;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.beauty.service.impl.TaipeiMarket;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.ServiceDefinitionPort;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Native SQL validates catalog projections; external facts are explicitly controlled contract fixtures. */
class PublicCatalogIT extends BeautyExecutionFixture {
    private String owner = "E";
    private String state = "ACTIVE";
    private String sku = "SKU";
    private int minutes = 60;
    private StoreSalesCatalogPort.Definition sales;
    private List<ServiceCatalogFactsPort.ServiceItem> items = List.of();

    @BeforeEach
    void database() throws Exception {
        required("service.impl.ServiceCatalogQueryServiceImpl");
        initialize("BtyStorePolicy", "BtyStorePolicyVersion");
        seed("ind_store_policy", "industry_code", "BEAUTY", "policy_no", "P", "store_no", "S", "current_policy_version_no", "P2",
                "status", "ACTIVE", "version", 2L);
        policy("P1", 1, T0, 30);
        policy("P2", 2, T0.plusYears(20), 99);
        definition(60, 5, 10, List.of("请提前到店"));
    }

    private void policy(String no, int revision, Object at, int ahead) {
        seed("ind_config_revision", "config_kind", "STORE_POLICY", "store_no", "S", "policy_version_no", no, "policy_no", "P", "revision_index", revision,
                "booking_ahead_days", ahead, "cancel_rule", "{\"freeCancelBeforeMinutes\":60,"
                        + "\"allowCustomerCancel\":true}", "allowed_modes", "[\"PREPAID_SINGLE\"]",
                "effective_at", at, "schema_version", 1, "snapshot_hash", "b".repeat(64));
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private ApplicationContextRunner catalog() {
        Class port = requiredPort();
        Object facts = Proxy.newProxyInstance(port.getClassLoader(), new Class<?>[]{port}, (proxy, method, args) -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            Class<?> storeType = Class.forName(port.getName() + "$Store");
            Object store = storeType.getConstructors()[0].newInstance(owner, "S", "门店", "logo", state,
                    "09:00-18:00", "地址", new StoreSalesCatalogPort.Snapshot(
                            owner, "S", null, 0, sales == null ? null : "CV", 0, null, sales != null, sales, null),
                    "02-2345-6789");
            if (method.getName().equals("store")) { return store; }
            if (method.getName().equals("services")) {
                return new ServiceCatalogFactsPort.StoreServices((ServiceCatalogFactsPort.Store) store, items);
            }
            return Class.forName(port.getName() + "$Service").getConstructor(storeType, String.class, String.class,
                    String.class, String.class, long.class, int.class)
                    .newInstance(store, sku, "G", "护理", "cover", 9900L, minutes);
        });
        return runner().withUserConfiguration(required("config.BeautyCatalogConfiguration"))
                .withBean(ObjectMapper.class, ObjectMapper::new).withBean(StorePrices.class, TaipeiMarket::prices)
                .withBean(port, () -> facts);
    }

    private Class<?> requiredPort() {
        return assertDoesNotThrow(() ->
                Class.forName("ai.neargo.shop.spi.product.ServiceCatalogFactsPort"));
    }

    private Object invoke(ApplicationContext context, String method, Object... args) {
        Object service = context.getBean(required("service.ServiceCatalogQueryService"));
        var target = Arrays.stream(service.getClass().getMethods())
                .filter(m -> m.getName().equals(method) && m.getParameterCount() == args.length)
                .findFirst().orElseThrow();
        try { return target.invoke(service, args); }
        catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof RuntimeException cause) { throw cause; }
            throw new AssertionError(ex.getCause());
        } catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    private Object query(String store) {
        try { return required("dto.ServiceDetailQuery").getConstructors()[0].newInstance(store); }
        catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
    }

    @Test
    void publicStoreSelectsEffectivePolicyAndExcludesInternalEvidence() {
        catalog().run(context -> {
            String response = new ObjectMapper().writeValueAsString(invoke(context, "getPublicStore", "S"));
            assertThat(response).contains("P1", "30", "门店", "09:00-18:00", "\"currency\":\"TWD\"",
                            "\"timezone\":\"Asia/Taipei\"")
                    .doesNotContain("P2", "snapshotHash", "entityNo", "createdBy", "revisionIndex");
        });
    }

    @Test
    void publicServiceCombinesLiveQuoteAndPublishedDefinitionWithoutPrivateRequirements() {
        catalog().run(context -> {
            String response = new ObjectMapper().writeValueAsString(
                    invoke(context, "getPublicService", "SKU", query("S")));
            assertThat(response).contains("9900", "护理", "\"definitionVersionNo\":\"1\"", "请提前到店", "bufferBeforeMin")
                    .doesNotContain("requirements", "skillGoodsNo", "snapshotHash", "entityNo");
        });
    }

    @Test
    void publicServiceRejectsForeignSkuAndStaleProductDuration() {
        catalog().run(context -> {
            sku = "FOREIGN";
            assertThatThrownBy(() -> invoke(context, "getPublicService", "SKU", query("S")))
                    .isInstanceOf(BizException.class);
            sku = "SKU";
            minutes = 90;
            assertThatThrownBy(() -> invoke(context, "getPublicService", "SKU", query("S")))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test
    void inactiveFutureAndForeignOwnedLocalFactsAreNotPublic() {
        catalog().run(context -> {
            sql.update("UPDATE ind_config_revision SET effective_at=?", T0.plusYears(20));
            assertThatThrownBy(() -> invoke(context, "getPublicStore", "S")).isInstanceOf(BizException.class);
            sql.update("UPDATE ind_config_revision SET effective_at=? WHERE policy_version_no='P1'", T0);
            owner = "OTHER";
            assertThatThrownBy(() -> invoke(context, "getPublicService", "SKU", query("S")))
                    .isInstanceOf(BizException.class);
            owner = "E";
            sql.update("UPDATE prd_service_definition SET status='INACTIVE'");
            assertThatThrownBy(() -> invoke(context, "getPublicService", "SKU", query("S")))
                    .isInstanceOf(BizException.class);
        });
    }

    private static ServiceCatalogFactsPort.ServiceItem item(String goods, String sku, long price) {
        return new ServiceCatalogFactsPort.ServiceItem(sku, goods, "护理" + goods, "规格" + sku, "cover", price);
    }

    private static StoreSalesCatalogPort.Entry entry(String sku, String group, int position,
            List<StoreSalesCatalogPort.Window> windows) {
        return new StoreSalesCatalogPort.Entry(sku, group, position, true, windows.isEmpty()
                ? StoreSalesCatalogPort.SalesMode.UNRESTRICTED : StoreSalesCatalogPort.SalesMode.WINDOWED, windows);
    }

    /** 没有售卖目录：照商品域给的顺序；没发布定义、定义停用的不列；门店自带币种与时区。 */
    @Test
    void listedServicesNeedAPublishedDefinition() {
        definitionOf("G2", 90);
        definitionOf("G3", 30);
        sql.update("UPDATE prd_service_definition SET status='INACTIVE' WHERE goods_no='G3'");
        items = List.of(item("G2", "SKU2", 12000), item("G", "SKU", 9900), item("G3", "SKU3", 1), item("G4", "SKU4", 1));
        catalog().run(context -> {
            var found = context.getBean(ServiceCatalogQueryService.class).listPublicServices("S");
            assertThat(found.store().currency()).isEqualTo("TWD");
            assertThat(found.store().phone()).isEqualTo("02-2345-6789");
            assertThat(found.store().timezone()).isEqualTo("Asia/Taipei");
            assertThat(found.services()).containsExactly(
                    new PublicServiceBriefVO("SKU2", "G2", "护理G2", "规格SKU2", "cover", 12000, 90, null, List.of()),
                    new PublicServiceBriefVO("SKU", "G", "护理G", "规格SKU", "cover", 9900, 60, null, List.of()));
        });
    }

    /** 5.56：标价 0 元的约不了，不列。 */
    @Test
    void zeroPricedServicesAreNotListed() {
        items = List.of(item("G", "SKU", 0), item("G", "PAID", 1));
        catalog().run(context -> assertThat(context.getBean(ServiceCatalogQueryService.class)
                .listPublicServices("S").services()).extracting(PublicServiceBriefVO::skuNo).containsExactly("PAID"));
    }

    /** 同一件商品的规格各有各的时长：有自己那一行用自己的，没有用商品默认的。 */
    @Test
    void eachVariantShowsItsOwnDuration() {
        new TestServiceDefinitionPort(sql).publish(new ServiceDefinitionPort.Publish("E", "S", "LONG", true, 1,
                new ServiceDefinitionPort.Timing(120, 0, 0), null, null, null, null, "SEED"));
        items = List.of(item("G", "SKU", 9900), item("G", "LONG", 19900));
        catalog().run(context -> assertThat(context.getBean(ServiceCatalogQueryService.class)
                .listPublicServices("S").services()).extracting(PublicServiceBriefVO::durationMin)
                .containsExactly(60, 120));
    }

    /** 有售卖目录：先按分组、再按组内顺序，没分组的在最后（藏起来的由商品域滤掉）；有售卖时段的照列，时段原样带出。 */
    @Test
    void salesCatalogDecidesOrderAndCarriesSaleHours() {
        for (String goods : List.of("G2", "G3")) definitionOf(goods, 30);
        var weekdays = new StoreSalesCatalogPort.Window("1111100", 600, 720);
        sales = new StoreSalesCatalogPort.Definition("UTC", List.of(
                new StoreSalesCatalogPort.Group("LATER", "身体", 2, true),
                new StoreSalesCatalogPort.Group("FIRST", "脸部", 1, true),
                new StoreSalesCatalogPort.Group("HIDDEN", "员工", 0, false)), List.of(
                entry("SKU", null, 0, List.of()), entry("SKU2", "LATER", 1, List.of()),
                entry("SKU3", "FIRST", 9, List.of(weekdays))));
        items = List.of(item("G", "SKU", 1), item("G2", "SKU2", 1), item("G3", "SKU3", 1));
        catalog().run(context -> {
            var found = context.getBean(ServiceCatalogQueryService.class).listPublicServices("S");
            assertThat(found.services()).extracting(PublicServiceBriefVO::skuNo).containsExactly("SKU3", "SKU2", "SKU");
            assertThat(found.services()).extracting(PublicServiceBriefVO::groupKey)
                    .containsExactly("FIRST", "LATER", null);
            assertThat(found.services()).extracting(PublicServiceBriefVO::windows)
                    .containsExactly(List.of(weekdays), List.of(), List.of());
            assertThat(found.store().catalog().groups()).extracting(StoreSalesCatalogPort.Group::key)
                    .containsExactly("FIRST", "LATER");
        });
    }

    /** 只读、没有生效策略的门店约不了，一律当作没开放。 */
    @Test
    void storesThatCannotBeBookedHaveNoList() {
        items = List.of(item("G", "SKU", 9900));
        catalog().run(context -> {
            var service = context.getBean(ServiceCatalogQueryService.class);
            state = "READONLY";
            assertThatThrownBy(() -> service.listPublicServices("S")).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            state = "ACTIVE";
            sql.update("UPDATE ind_store_policy SET status='INACTIVE'");
            assertThatThrownBy(() -> service.listPublicServices("S")).isInstanceOfSatisfying(BizException.class,
                    failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        });
    }

    private void definitionOf(String goods, int duration) {
        TestServiceDefinitionPort.seed(sql, "E", "S", goods, duration, 0, 0, List.of(), List.of(),
                T0.minusYears(1).toInstant(ZoneOffset.UTC));
    }

    @Test
    void merchantCannotExpandStoreAndRemoteLookupCannotRunInsideCallerTransaction() {
        catalog().run(context -> {
            assertThatThrownBy(() -> invoke(context, "getService", "E", "S", "ACTOR", "SKU", query("OTHER")))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> tx(context, () -> invoke(context, "getPublicStore", "S")))
                    .isInstanceOf(IllegalStateException.class);
        });
    }
}
