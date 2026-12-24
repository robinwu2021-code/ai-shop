package ai.neargo.shop.scenario;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.OwnerOpened;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.invbridge.InventoryLedgers;
import ai.neargo.shop.invbridge.ServiceItemProjectionConsumer;
import ai.neargo.shop.invbridge.port.NewSkuStock;
import ai.neargo.shop.invbridge.port.PresaleArrivals;
import ai.neargo.shop.invbridge.port.RemoteInventoryStockPort;
import ai.neargo.shop.invbridge.port.ServiceInventoryReservationPort;
import ai.neargo.shop.invbridge.port.StoreLocations;
import ai.neargo.shop.product.service.PresaleStockService;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Line;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Scope;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.State;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.InventoryProductPort.GoodsFact;
import ai.neargo.shop.spi.product.InventoryProductPort.SkuFact;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort.MerchantBrief;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 刚开店的商家连着真库存服务：没有人给它开过账，前两件商品的事件已经被放过，第三件触发开账并把前两件补上；
 * 再在没用过库存的门店改库存、三件一起下单占货。只起库存服务，不起商城
 */
class NewMerchantInventoryNativeIT {

    private static final String MERCHANT = "M-BRAND-NEW";
    private static final String STORE = "ST-BRAND-NEW";
    private static final List<String> SKUS = List.of("NEW-1", "NEW-2", "NEW-3");

    @Test
    @DisplayName("★★★ 没开过账的商家建商品：自动开账，之前漏掉的商品一起补上，填的初始库存进得去、重投不重设，新门店改库存真的生效，三件一起占得到货")
    void aMerchantNobodyOnboardedCanSell() {
        InventoryClient client = client();
        var consumer = new ServiceItemProjectionConsumer[1];
        InventoryProductPort products = products(goodsNo -> consumer[0].consume(republished(goodsNo)));
        var locations = new StoreLocations(client.reservations());
        consumer[0] = new ServiceItemProjectionConsumer(client, new InventoryLedgers(client, products, merchants()),
                JsonMapper.builder().build(),
                new StaticListableBeanFactory(Map.of("stock", new NewSkuStock(client, locations)))
                        .getBeanProvider(NewSkuStock.class));

        consumer[0].consume(created(SKUS.get(2)));

        assertThat(SKUS).allSatisfy(sku -> assertThat(FoodInventoryService.get().itemIdOfSku(sku)).isNotNull());
        assertThat(profilesOf(MERCHANT)).singleElement().asString().contains("RESERVATION", "PRODUCTION");

        StockPort stock = stockPort(client, products, locations);
        assertThat(SKUS).extracting(sku -> stock.sellable(sku, STORE)).containsExactly(0, 0, 30);
        stock.setOnHand(SKUS.get(2), STORE, 8, "OTHER");
        consumer[0].consume(created(SKUS.get(2)));
        var late = created(SKUS.get(2));
        late.setEventNo("EVT-LATE");
        consumer[0].consume(late);
        assertThat(stock.sellable(SKUS.get(2), STORE)).isEqualTo(8);
        SKUS.forEach(sku -> stock.setOnHand(sku, STORE, 5, "OTHER"));
        assertThat(SKUS).allSatisfy(sku -> assertThat(stock.sellable(sku, STORE)).isEqualTo(5));

        var reservations = new ServiceInventoryReservationPort(client.reservations(), locations);
        var held = reservations.reserve(new Scope("MAIN", MERCHANT, "ORD-NEW-1"),
                SKUS.stream().map(sku -> new Line(sku, STORE, 2, "F-NEW-1")).toList(), 600, 1);
        assertThat(held.state()).isEqualTo(State.HELD);
        assertThat(held.originalLines()).extracting(InventoryReservationPort.ReservedLine::skuNo)
                .containsExactlyInAnyOrderElementsOf(SKUS);
        assertThat(SKUS).allSatisfy(sku -> assertThat(stock.sellable(sku, STORE)).isEqualTo(3));
    }

    @Test
    @DisplayName("★★★ 同一商家同时开账八次：数据库里只有一本账、一份档案")
    void concurrentOpeningsShareOneLedger() throws Exception {
        InventoryClient client = client();
        String merchant = "M-CONCURRENT";
        try (var pool = Executors.newFixedThreadPool(8)) {
            Callable<OwnerOpened> open = () -> client.openOwner(merchant, "新店", "SYSTEM");
            int created = 0;
            for (var each : pool.invokeAll(Collections.nCopies(8, open))) {
                created += each.get().created() ? 1 : 0;
            }
            assertThat(created).isEqualTo(1);
        }
        assertThat(profilesOf(merchant)).hasSize(1);
    }

    /** 有两本账时 {@code ownerIdOf} 会直接报错 */
    private static List<String> profilesOf(String merchant) {
        var service = FoodInventoryService.get();
        return service.sql().queryForList("SELECT body FROM inv_business_profile WHERE owner_id = ?", String.class,
                service.ownerIdOf(merchant));
    }

    private static InventoryClient client() {
        Map<String, Supplier<Object>> settings = new HashMap<>();
        FoodInventoryService.bind(settings::put);
        return InventoryClient.create(() -> Optional.of(setting(settings, "base-url")),
                setting(settings, "app-key"), setting(settings, "app-secret"), Duration.ofSeconds(2),
                Duration.ofSeconds(10), 5, Duration.ofSeconds(10), "shop.inventory.service");
    }

    private static MerchantQueryPort merchants() {
        var merchants = mock(MerchantQueryPort.class);
        when(merchants.find(MERCHANT)).thenReturn(Optional.of(
                new MerchantBrief(MERCHANT, "刚开的店", true, true, null, 0, 0, true, 0, false)));
        return merchants;
    }

    private static String setting(Map<String, Supplier<Object>> settings, String name) {
        return String.valueOf(settings.get("shop.inventory.service." + name).get());
    }

    /** 统一发件箱投递的样子：有事件号，没有行 id */
    private static SysOutbox created(String sku) {
        var event = new SysOutbox();
        event.setEventNo("EVT-" + sku);
        event.setEventType("SKU_UPSERTED");
        event.setPayload("""
                {"entityNo":"%s","skuNo":"%s","title":"菜 %s","saleUnit":"PCS",
                 "initialStock":30,"initialStoreNo":"%s"}"""
                .formatted(MERCHANT, sku, sku, STORE));
        return event;
    }

    private static SysOutbox republished(String goodsNo) {
        String sku = goodsNo.substring("G-".length());
        var event = new SysOutbox();
        event.setEventNo("EVT-AGAIN-" + sku);
        event.setEventType("SKU_INV_MODE_CHANGED");
        event.setPayload("""
                {"entityNo":"%s","skuNo":"%s","title":"菜 %s","saleUnit":"PCS","managed":true}"""
                .formatted(MERCHANT, sku, sku));
        return event;
    }

    /** 商城这边的商品：三件都记库存；补投的事件直接交给 {@code republish} */
    private static InventoryProductPort products(Consumer<String> republish) {
        var products = mock(InventoryProductPort.class);
        when(products.entityOfSkus(anyCollection())).thenAnswer(call -> {
            Map<String, String> owners = new HashMap<>();
            call.<Iterable<String>>getArgument(0).forEach(sku -> owners.put(sku, MERCHANT));
            return owners;
        });
        when(products.skus(anyString(), anyCollection())).thenReturn(
                List.of(new SkuFact(1L, "NEW", "G-NEW", MERCHANT, "", "PCS", 0)));
        when(products.isManaged(MERCHANT, "G-NEW")).thenReturn(true);
        when(products.managedGoods(MERCHANT)).thenReturn(SKUS.stream().map(sku -> new GoodsFact(1L, "G-" + sku,
                MERCHANT, null, null, "菜 " + sku, InventoryProductPort.INV_ON, true, null)).toList());
        when(products.skusOfGoods(anyCollection())).thenReturn(SKUS.stream()
                .map(sku -> new SkuFact(1L, sku, "G-" + sku, MERCHANT, "", "PCS", 0)).toList());
        doAnswer(call -> {
            republish.accept(call.getArgument(1));
            return null;
        }).when(products).publishModeChanged(eq(MERCHANT), anyString(), eq(true));
        return products;
    }

    @SuppressWarnings("unchecked")
    private static StockPort stockPort(InventoryClient client, InventoryProductPort products,
                                       StoreLocations locations) {
        return new RemoteInventoryStockPort(client, products, mock(AfterSaleMapper.class), null,
                mock(OutboxEventBus.class), mock(ObjectProvider.class), mock(StockPort.class),
                mock(ObjectProvider.class), mock(PresaleStockService.class), mock(PresaleArrivals.class), locations);
    }
}
