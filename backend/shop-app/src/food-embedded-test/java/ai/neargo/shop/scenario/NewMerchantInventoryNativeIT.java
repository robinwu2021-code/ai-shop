package ai.neargo.shop.scenario;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.invbridge.ServiceItemProjectionConsumer;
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
import ai.neargo.shop.spi.product.InventoryProductPort.SkuFact;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.trade.mapper.TradeMappers.AfterSaleMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 刚开店的商家连着真库存服务：连建三个新商品、在没用过库存的门店改库存、三件一起下单占货。只起库存服务，不起商城 */
class NewMerchantInventoryNativeIT {

    private static final String MERCHANT = "M0001";
    private static final String STORE = "ST-BRAND-NEW";
    private static final List<String> SKUS = List.of("NEW-1", "NEW-2", "NEW-3");

    @Test
    @DisplayName("★★★ 连建三个新商品：物料都建得成，新门店改库存真的生效，三件一起占得到货")
    void threeNewProductsAreSellableInANewStore() {
        Map<String, Supplier<Object>> settings = new HashMap<>();
        FoodInventoryService.bind(settings::put);
        var client = InventoryClient.create(() -> Optional.of(setting(settings, "base-url")),
                setting(settings, "app-key"), setting(settings, "app-secret"), Duration.ofSeconds(2),
                Duration.ofSeconds(10), 5, Duration.ofSeconds(10), "shop.inventory.service");

        var projection = new ServiceItemProjectionConsumer(client, JsonMapper.builder().build());
        SKUS.forEach(sku -> projection.consume(created(sku)));
        assertThat(SKUS).allSatisfy(sku -> assertThat(FoodInventoryService.get().itemIdOfSku(sku)).isNotNull());

        var locations = new StoreLocations(client.reservations());
        StockPort stock = stockPort(client, locations);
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

    private static String setting(Map<String, Supplier<Object>> settings, String name) {
        return String.valueOf(settings.get("shop.inventory.service." + name).get());
    }

    /** 统一发件箱投递的样子：有事件号，没有行 id */
    private static SysOutbox created(String sku) {
        var event = new SysOutbox();
        event.setEventNo("EVT-" + sku);
        event.setEventType("SKU_UPSERTED");
        event.setPayload("""
                {"entityNo":"%s","skuNo":"%s","title":"菜 %s","saleUnit":"PCS"}""".formatted(MERCHANT, sku, sku));
        return event;
    }

    @SuppressWarnings("unchecked")
    private static StockPort stockPort(InventoryClient client, StoreLocations locations) {
        var products = mock(InventoryProductPort.class);
        when(products.entityOfSkus(anyCollection())).thenAnswer(call -> {
            Map<String, String> owners = new HashMap<>();
            call.<Iterable<String>>getArgument(0).forEach(sku -> owners.put(sku, MERCHANT));
            return owners;
        });
        when(products.skus(anyString(), anyCollection())).thenReturn(
                List.of(new SkuFact(1L, "NEW", "G-NEW", MERCHANT, "", "PCS", 0)));
        when(products.isManaged(MERCHANT, "G-NEW")).thenReturn(true);
        return new RemoteInventoryStockPort(client, products, mock(AfterSaleMapper.class), null,
                mock(OutboxEventBus.class), mock(ObjectProvider.class), mock(StockPort.class),
                mock(ObjectProvider.class), mock(PresaleStockService.class), mock(PresaleArrivals.class), locations);
    }
}
