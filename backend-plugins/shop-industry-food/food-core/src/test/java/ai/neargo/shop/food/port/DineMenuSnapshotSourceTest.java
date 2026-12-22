package ai.neargo.shop.food.port;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import ai.neargo.shop.food.policy.DishProfiles;
import ai.neargo.shop.spi.product.industry.IndustryGoodsPort;
import ai.neargo.shop.food.entity.FnbSalesRestriction;
import ai.neargo.shop.food.mapper.FoodMappers.SalesRestrictionMapper;
import ai.neargo.shop.spi.store.StoreGoodsSnapshotPort;
import ai.neargo.shop.spi.store.StoreSnapshotSource;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TDD-手持收银机离线同步-第一批 AC9：售罄的菜带出限制单号与版本，撤销售罄要用。 */
class DineMenuSnapshotSourceTest {
    private static final Instant NOW = Instant.parse("2026-12-02T08:00:00Z");
    private static final StoreSnapshotSource.Scope SCOPE = new StoreSnapshotSource.Scope("MAIN", "E1", "S1");

    @Test
    void sold_out_dish_carries_restriction_ref() {
        var dishes = mock(IndustryGoodsPort.class);
        var restrictions = mock(SalesRestrictionMapper.class);
        var goods = mock(StoreGoodsSnapshotPort.class);
        var changed = LocalDateTime.of(2026, 12, 1, 10, 0);
        when(dishes.profiledGoodsNos("E1", "FNB", false)).thenReturn(List.of("G1", "G2"));
        when(goods.rows(eq(SCOPE), eq(List.of("G1", "G2")), eq(false), eq(null), eq(51))).thenReturn(List.of(
                new StoreGoodsSnapshotPort.GoodsRow("K1", "G1", "牛肉麵", 18000, "C1", "麵食", false, changed),
                new StoreGoodsSnapshotPort.GoodsRow("K2", "G2", "滷肉飯", 6000, "C2", "飯類", false, changed)));
        var expired = restriction("K2", "FSRS-OLD", 3L, LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.ofInstant(NOW, ZoneOffset.UTC).minusMinutes(1));
        when(restrictions.selectList(any())).thenReturn(List.of(
                restriction("K1", "FSRS1", 4L, LocalDateTime.of(2026, 12, 2, 0, 0), null), expired));

        var source = new DineMenuSnapshotSource(new DishProfiles(dishes, new ObjectMapper()), restrictions, goods, Clock.fixed(NOW, ZoneOffset.UTC));
        var rows = source.page(SCOPE, new StoreSnapshotSource.Window(null, null, null), 51);

        assertEquals("dine-menu", source.kind());
        assertEquals(List.of("K1", "K2"), rows.stream().map(StoreSnapshotSource.Row::key).toList());
        var noodle = (DineMenuSnapshotSource.Item) rows.get(0).item();
        assertEquals("G1", noodle.dishNo());
        assertTrue(noodle.soldOut());
        assertEquals("FSRS1", noodle.soldOutRestrictionNo());
        assertEquals(4L, noodle.soldOutVersion());
        var rice = (DineMenuSnapshotSource.Item) rows.get(1).item();
        assertFalse(rice.soldOut(), "已过期的售罄不算");
        assertNull(rice.soldOutRestrictionNo());
        assertTrue(noodle.updatedAt().endsWith("Z"));
    }

    @Test
    void incremental_includes_deleted_dishes_as_tombstones() {
        var dishes = mock(IndustryGoodsPort.class);
        var goods = mock(StoreGoodsSnapshotPort.class);
        var restrictions = mock(SalesRestrictionMapper.class);
        when(dishes.profiledGoodsNos("E1", "FNB", true)).thenReturn(List.of("G9"));
        when(goods.rows(eq(SCOPE), eq(List.of("G9")), eq(true), eq("K0"), eq(10))).thenReturn(List.of(
                new StoreGoodsSnapshotPort.GoodsRow("K9", "G9", "下架菜", 100, null, null, true,
                        LocalDateTime.of(2026, 12, 1, 10, 0))));
        when(restrictions.selectList(any())).thenReturn(List.of(
                restriction("K9", "FSRS9", 0L, LocalDateTime.of(2026, 12, 1, 0, 0), null)));

        var rows = new DineMenuSnapshotSource(new DishProfiles(dishes, new ObjectMapper()), restrictions, goods, Clock.fixed(NOW, ZoneOffset.UTC))
                .page(SCOPE, new StoreSnapshotSource.Window(LocalDateTime.of(2026, 12, 1, 0, 0),
                        LocalDateTime.of(2000, 1, 1, 0, 0), "K0"), 10);

        var item = (DineMenuSnapshotSource.Item) rows.get(0).item();
        assertTrue(item.deleted());
        assertFalse(item.soldOut(), "已下架的菜不再报售罄");
    }

    private static FnbSalesRestriction restriction(String sku, String no, long version, LocalDateTime starts,
                                                   LocalDateTime expires) {
        var r = new FnbSalesRestriction();
        r.setSkuNo(sku);
        r.setRestrictionNo(no);
        r.setVersion(version);
        r.setStartsAt(starts);
        r.setExpiresAt(expires);
        r.setMode("SOLD_OUT");
        r.setStatus("ACTIVE");
        return r;
    }
}
