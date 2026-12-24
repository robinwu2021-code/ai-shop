package ai.neargo.shop.invbridge;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryHostApi.Item;
import ai.neargo.inventory.client.InventoryHostApi.OwnerOpened;
import ai.neargo.inventory.client.InventoryHostApi.StockAtRow;
import ai.neargo.inventory.client.InventoryReservationClient;
import ai.neargo.inventory.client.InventoryStockApi.OnHand;
import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.invbridge.port.NewSkuStock;
import ai.neargo.shop.invbridge.port.StoreLocations;
import ai.neargo.shop.spi.product.InventoryProductPort;
import ai.neargo.shop.spi.product.InventoryProductPort.GoodsFact;
import ai.neargo.shop.spi.product.InventoryProductPort.SkuFact;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantQueryPort.MerchantBrief;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 新商家自动开库存账、补投漏掉的商品（TDD-新商家库存开账与商品补投 §2.2、§2.3） */
class InventoryLedgerOpeningTest {

    private static final InventoryException NO_LEDGER = InventoryException.of(InventoryError.NOT_FOUND, "owner");

    private final InventoryClient client = mock(InventoryClient.class);
    private final InventoryClient.Session session = mock(InventoryClient.Session.class);
    private final InventoryProductPort products = mock(InventoryProductPort.class);
    private final MerchantQueryPort merchants = mock(MerchantQueryPort.class);
    private final InventoryLedgers ledgers = new InventoryLedgers(client, products, merchants);
    private final ServiceItemProjectionConsumer consumer =
            new ServiceItemProjectionConsumer(client, ledgers, JsonMapper.builder().build(),
                    new StaticListableBeanFactory(Map.of("stock", new NewSkuStock(client, mock(StoreLocations.class))))
                            .getBeanProvider(NewSkuStock.class));

    @BeforeEach
    void setUp() {
        when(client.owner(anyString(), any(), anyString())).thenReturn(session);
        when(merchants.find("M1")).thenReturn(Optional.of(
                new MerchantBrief("M1", "新店", true, true, null, 0, 0, true, 0, false)));
        when(products.managedGoods("M1")).thenReturn(List.of(goods("G1"), goods("G2")));
        when(products.skusOfGoods(List.of("G1", "G2"))).thenReturn(List.of(sku("S1", "G1"), sku("S2", "G2")));
    }

    @Test
    @DisplayName("★★★ 没有账本：开账、补投没有物料的商品，再把这一条做完")
    void opensTheLedgerThenFinishesTheEvent() {
        doThrow(NO_LEDGER).doReturn("ITM1").when(session).upsertItem(anyString(), anyString(), any());
        when(client.openOwner("M1", "新店", "SYSTEM")).thenReturn(new OwnerOpened("O1", true));

        consumer.consume(upserted("S1"));

        verify(session, times(2)).upsertItem(eq("sku-upsert:E-S1"), eq("S1"), any());
        verify(products).publishModeChanged("M1", "G1", true);
        verify(products).publishModeChanged("M1", "G2", true);
    }

    @Test
    @DisplayName("★★★ 建商品填的初始库存：物料建好才设；没填、不记库存、已有库存往来的不设；没设成要重投")
    void initialStockFollowsTheItem() {
        var reservations = mock(InventoryReservationClient.class);
        when(client.reservations()).thenReturn(reservations);
        when(session.stockAt("ST1", List.of("S1"))).thenReturn(List.of(new StockAtRow("S1", 0, 0, 0, 0, 0)));

        consumer.consume(upserted("S1"));
        consumer.consume(created("S1", 0, true));
        consumer.consume(created("S1", 30, false));
        verifyNoInteractions(reservations);

        consumer.consume(created("S1", 30, true));
        var order = inOrder(session, reservations);
        order.verify(session, times(3)).upsertItem(eq("sku-upsert:E-S1"), eq("S1"), any());
        order.verify(reservations).setOnHand("M1", "SYSTEM:goods",
                new OnHand(null, "S1", null, "ST1", 30, "OTHER", "GOODS_PAGE"));

        doThrow(InventoryException.of(InventoryError.UNAVAILABLE))
                .when(reservations).setOnHand(anyString(), anyString(), any());
        assertThatThrownBy(() -> consumer.consume(created("S1", 30, true))).isInstanceOf(InventoryException.class);

        when(session.stockAt("ST1", List.of("S1"))).thenReturn(List.of(new StockAtRow("S1", 0, 0, 0, 0, 2)));
        consumer.consume(created("S1", 30, true));
        verify(reservations, times(2)).setOnHand(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("★★ 别的事件先开好了：只重做自己这一条，不重复补投")
    void someoneElseOpenedItFirst() {
        doThrow(NO_LEDGER).doReturn("ITM1").when(session).upsertItem(anyString(), anyString(), any());
        when(client.openOwner("M1", "新店", "SYSTEM")).thenReturn(new OwnerOpened("O1", false));

        consumer.consume(upserted("S1"));

        verify(session, times(2)).upsertItem(anyString(), anyString(), any());
        verify(products, never()).publishModeChanged(anyString(), anyString(), anyBoolean());
    }

    @Test
    @DisplayName("★★★ 开账时服务不通：抛出，由发件箱重投")
    void openingFailureIsRetried() {
        doThrow(NO_LEDGER).when(session).upsertItem(anyString(), anyString(), any());
        when(client.openOwner(anyString(), anyString(), anyString()))
                .thenThrow(InventoryException.of(InventoryError.UNAVAILABLE));

        assertThatThrownBy(() -> consumer.consume(upserted("S1"))).isInstanceOfSatisfying(InventoryException.class,
                e -> assertThat(e.error()).isEqualTo(InventoryError.UNAVAILABLE));
    }

    @Test
    @DisplayName("★★ 物料不存在、商城没有这个商家：都不开账")
    void doesNotOpenForOtherMissingThings() {
        doThrow(InventoryException.of(InventoryError.NOT_FOUND, "itemRef:S1"))
                .when(session).upsertItem(anyString(), anyString(), any());
        consumer.consume(upserted("S1"));

        doThrow(NO_LEDGER).when(session).upsertItem(anyString(), anyString(), any());
        when(merchants.find("M1")).thenReturn(Optional.empty());
        consumer.consume(upserted("S1"));

        verify(client, never()).openOwner(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("★★★ 补漏任务：只补没有物料的商品；都补齐后再跑没有新事件；一个商家失败不挡别的")
    void repairIsIdempotentAndIsolatesFailures() {
        var job = new InventoryLedgerRepairJob(ledgers, products);
        when(products.entitiesWithGoods()).thenReturn(List.of("M0", "M1"));
        when(merchants.find("M0")).thenThrow(new IllegalStateException("db"));
        when(client.openOwner("M1", "新店", "SYSTEM")).thenReturn(new OwnerOpened("O1", true),
                new OwnerOpened("O1", false));
        when(session.items()).thenReturn(List.of(item("S1")), List.of(item("S1"), item("S2")));

        var first = job.run(null);
        assertThat(first.status()).isEqualTo(JobStatus.FAILED);
        assertThat(first.detail()).isEqualTo("entities=2 opened=1 goods=1 failed=1");
        verify(products).publishModeChanged("M1", "G2", true);

        assertThat(job.run(null).detail()).isEqualTo("entities=2 opened=0 goods=0 failed=1");
        verify(products, times(1)).publishModeChanged(anyString(), anyString(), anyBoolean());
    }

    private static SysOutbox upserted(String sku) {
        var event = new SysOutbox();
        event.setEventNo("E-" + sku);
        event.setEventType("SKU_UPSERTED");
        event.setPayload("""
                {"entityNo":"M1","skuNo":"%s","title":"茶"}""".formatted(sku));
        return event;
    }

    private static SysOutbox created(String sku, int stock, boolean managed) {
        var event = upserted(sku);
        event.setPayload("""
                {"entityNo":"M1","skuNo":"%s","title":"茶","invManaged":%s,"initialStock":%d,"initialStoreNo":"ST1"}"""
                .formatted(sku, managed, stock));
        return event;
    }

    private static GoodsFact goods(String no) {
        return new GoodsFact(1L, no, "M1", null, null, "茶", InventoryProductPort.INV_ON, true, null);
    }

    private static SkuFact sku(String no, String goodsNo) {
        return new SkuFact(1L, no, goodsNo, "M1", "", "PCS", 0);
    }

    private static Item item(String ref) {
        return new Item("I-" + ref, ref, "茶", "ACTIVE");
    }
}
