package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.product.port.SaleRestrictionBook;
import ai.neargo.shop.product.service.SaleRestrictionService;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Line;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Sale;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Unsellable;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 下单登记停售与限量的判断（TDD-限量与临时停售 AC1–AC3、AC5–AC7）。真 SQL 跑在内存库上；并发在 SaleRestrictionMysqlTest。 */
class SaleRestrictionBookTest {

    private SaleRestrictionTestDb db;
    private SaleRestrictionBook book;
    private SaleRestrictionService settings;

    @BeforeEach
    void wire() throws Exception {
        db = new SaleRestrictionTestDb();
        book = new SaleRestrictionBook(db.rules, db.claims);
        var goods = mock(GoodsQueryPort.class);
        when(goods.snapshot(anyList(), anyMap())).thenAnswer(a -> {
            var out = new java.util.HashMap<String, SkuSnapshot>();
            for (String sku : a.<List<String>>getArgument(0)) {
                out.put(sku, new SkuSnapshot(sku, "G-" + sku, "E1", "名-" + sku, null, null, "NORMAL", null, 100, 9, true,
                        List.of(), null, null, null, null, null, a.<Map<String, String>>getArgument(1).get("E1")));
            }
            return out;
        });
        settings = new SaleRestrictionServiceImpl(db.rules, goods);
    }

    private static Line line(String sku, int qty) {
        return new Line(sku, "名-" + sku, qty);
    }

    private void sell(String order, Line... lines) {
        book.sell(Sale.enforced("E1", "S1", order, List.of(lines)));
    }

    private static Unsellable paused(String sku) {
        return new Unsellable(sku, "名-" + sku, ErrorCode.GOODS_SALE_PAUSED, null);
    }

    private static Unsellable tooFew(String sku, int left) {
        return new Unsellable(sku, "名-" + sku, ErrorCode.GOODS_SALE_LIMIT_SHORT, left);
    }

    /** 错误码、文案参数与旧字段都说第一件，{@code unsellable} 列全 */
    private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, Unsellable first,
                                Unsellable... others) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizDetailedException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(first.reason());
            var details = new java.util.HashMap<String, Object>(Map.of("skuNo", first.skuNo(), "title", first.title(),
                    SaleRestrictionPort.UNSELLABLE, java.util.stream.Stream.concat(java.util.stream.Stream.of(first),
                            java.util.Arrays.stream(others)).toList()));
            if (first.left() != null) details.put("left", first.left());
            assertThat(e.details()).isEqualTo(details);
            assertThat(e.args()).isEqualTo(first.left() == null ? new Object[] {first.title()}
                    : new Object[] {first.title(), first.left()});
        });
    }

    @Test
    @DisplayName("★★ 停售的拒绝并带商品名；别的门店、别的商品照卖；解除后能卖")
    void pausedSkuIsRefusedOnlyInThisStore() {
        settings.pause("E1", "S1", "A", null, null);
        refused(() -> sell("O1", line("B", 1), line("A", 1)), paused("A"));
        assertThatCode(() -> sell("O2", line("B", 1))).doesNotThrowAnyException();
        assertThatCode(() -> book.sell(Sale.enforced("E1", "S2", "O3", List.of(line("A", 1))))).doesNotThrowAnyException();
        settings.resume("E1", "S1", "A");
        assertThatCode(() -> sell("O4", line("A", 1))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("★★ 到期时刻一过就能卖，不用任何任务去改状态")
    void pauseExpiresByReadingTheClock() {
        Instant until = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        settings.pause("E1", "S1", "A", until, null);
        refused(() -> book.sell(new Sale("E1", "S1", "O1", until.minusMillis(1), List.of(line("A", 1)))),
                paused("A"));
        assertThatCode(() -> book.sell(new Sale("E1", "S1", "O2", until, List.of(line("A", 1)))))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("★★ 限量不够的拒绝并带剩余数，刚好够的成功；同一商品分几行合起来算")
    void limitRefusesWithTheRemainder() {
        settings.limit("E1", "S1", "A", 10, null, null);
        sell("O1", line("A", 5), line("A", 3));
        refused(() -> sell("O2", line("A", 2), line("A", 1)), tooFew("A", 2));
        sell("O3", line("A", 2));
        assertThat(book.states("S1", List.of("A")).get("A").left()).isZero();
        assertThat(db.count("prd_stock_lock")).as("一单一行占用").isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 占用行不带锁单号与门店订单号：库存按这两列找自己的行，带了会被当成库存扣和放")
    void claimsAreInvisibleToStock() {
        settings.limit("E1", "S1", "A", 10, null, null);
        sell("O1", line("A", 1));
        assertThat(db.jdbc.queryForMap("SELECT lock_no, fulfillment_ref, lock_type, batch_no, status, qty FROM prd_stock_lock"))
                .containsEntry("lock_no", null).containsEntry("fulfillment_ref", null).containsEntry("lock_type", "QUOTA")
                .containsEntry("batch_no", "O1").containsEntry("status", "CONFIRMED").containsEntry("qty", 1);
    }

    @Test
    @DisplayName("★★ 取消的单还回占用，重复取消不重复还，没占过的单不出错")
    void cancelledOrderGivesBackOnce() {
        settings.limit("E1", "S1", "A", 3, null, null);
        sell("O1", line("A", 2));
        sell("O2", line("A", 1));
        book.release("O1");
        book.release("O1");
        book.release("NOBODY");
        assertThat(db.sold("A")).isEqualTo(1);
        assertThat(book.states("S1", List.of("A")).get("A").left()).isEqualTo(2);
    }

    @Test
    @DisplayName("★★ 已成交的（离线、平台单）停售也收、可以超限量，按成交时刻那天计数")
    void countedSalesNeverRefuse() {
        settings.limit("E1", "S1", "A", 1, null, null);
        settings.pause("E1", "S1", "A", null, null);
        book.sell(Sale.counted("E1", "S1", "O1", Instant.now(), List.of(line("A", 3))));
        assertThat(db.sold("A")).isEqualTo(3);
        assertThat(book.states("S1", List.of("A")).get("A").left()).as("卖超了显示 0").isZero();
        book.sell(Sale.counted("E1", "S1", "O2", Instant.now().minus(2, ChronoUnit.DAYS), List.of(line("A", 1))));
        assertThat(db.sold("A")).as("前天卖的不算进今天").isEqualTo(3);
    }

    @Test
    @DisplayName("★★ 一张单里分行：只计数的那行停售、超量都收，拦的那行照样拒")
    void eachLineDecidesWhetherItCanStillBeRefused() {
        settings.pause("E1", "S1", "CUT", null, null);
        settings.limit("E1", "S1", "CUT", 1, null, null);
        settings.limit("E1", "S1", "CREAM", 2, null, null);
        var served = new Line("CUT", "名-CUT", 3, false);
        refused(() -> sell("O1", served, line("CREAM", 3)), tooFew("CREAM", 2));
        sell("O2", served, line("CREAM", 2));
        assertThat(db.sold("CUT")).isEqualTo(3);
        assertThat(db.sold("CREAM")).isEqualTo(2);
        settings.pause("E1", "S1", "CREAM", null, null);
        refused(() -> sell("O3", served, line("CREAM", 1)), paused("CREAM"));
    }

    @Test
    @DisplayName("★ 明天的限量今天不拦也不计")
    void tomorrowsLimitWaits() {
        LocalDate tomorrow = BusinessCalendar.current().today().plusDays(1);
        settings.limit("E1", "S1", "A", 1, tomorrow, null);
        sell("O1", line("A", 5));
        assertThat(db.sold("A")).isZero();
        Instant noon = BusinessCalendar.current().startOf(tomorrow).plus(12, ChronoUnit.HOURS);
        refused(() -> book.sell(new Sale("E1", "S1", "O2", noon, List.of(line("A", 2)))),
                tooFew("A", 1));
    }

    @Test
    @DisplayName("★ 只读检查用同一套判断，但不占限量")
    void readOnlyCheckTakesNothing() {
        settings.limit("E1", "S1", "A", 2, null, null);
        book.requireSellable("S1", List.of(line("A", 2)));
        refused(() -> book.requireSellable("S1", List.of(line("A", 2), line("A", 1))), tooFew("A", 2));
        settings.pause("E1", "S1", "A", null, null);
        refused(() -> book.requireSellable("S1", List.of(line("A", 1))), paused("A"));
        assertThat(db.sold("A")).isZero();
        assertThat(db.count("prd_stock_lock")).isZero();
    }

    @Test
    @DisplayName("★★ 几件都卖不了时一次列全，停售在前；试算问的与建单问的答案相同，都不占限量")
    void everyUnsellableItemIsListedTheSameWayForQuoteAndOrder() {
        settings.limit("E1", "S1", "A", 2, null, null);
        settings.limit("E1", "S1", "B", 5, null, null);
        settings.limit("E1", "S1", "C", 1, null, null);
        settings.pause("E1", "S1", "C", null, null);
        settings.pause("E1", "S1", "D", null, null);
        sell("O0", line("A", 2));
        Line[] cart = {line("A", 1), line("B", 3), line("C", 9), line("B", 3), line("D", 1), line("E", 1)};
        for (org.assertj.core.api.ThrowableAssert.ThrowingCallable ask : List.<org.assertj.core.api.ThrowableAssert.ThrowingCallable>of(
                () -> book.requireSellable("S1", List.of(cart)), () -> sell("O1", cart))) {
            refused(ask, paused("C"), paused("D"), tooFew("A", 0), tooFew("B", 5));
        }
        Line[] noPaused = {line("A", 1), line("B", 6)};
        refused(() -> book.requireSellable("S1", List.of(noPaused)), tooFew("A", 0), tooFew("B", 5));
        refused(() -> sell("O2", noPaused), tooFew("A", 0), tooFew("B", 5));
        assertThat(db.sold("B")).isZero();
        assertThat(db.count("prd_stock_lock")).as("只有 O0 那一行").isEqualTo(1);
    }

    @Test
    @DisplayName("★ 只计数的行不进清单：服务已经做完，停售也收")
    void countedLinesAreNeverListed() {
        settings.pause("E1", "S1", "CUT", null, null);
        settings.pause("E1", "S1", "CREAM", null, null);
        refused(() -> sell("O1", new Line("CUT", "名-CUT", 1, false), line("CREAM", 1)), paused("CREAM"));
    }

    @Test
    @DisplayName("★ 端上看到的 data：旧字段不动，清单里停售的不带 left，原因是错误码的名字")
    void refusalAsJson() {
        settings.pause("E1", "S1", "A", null, null);
        settings.limit("E1", "S1", "B", 2, null, null);
        assertThatThrownBy(() -> book.requireSellable("S1", List.of(line("A", 1), line("B", 3))))
                .isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    var json = tools.jackson.databind.json.JsonMapper.builder().build();
                    assertThat(json.readTree(json.writeValueAsString(e.details()))).isEqualTo(json.readTree("""
                            {"skuNo":"A","title":"名-A","unsellable":[
                              {"skuNo":"A","title":"名-A","reason":"GOODS_SALE_PAUSED"},
                              {"skuNo":"B","title":"名-B","reason":"GOODS_SALE_LIMIT_SHORT","left":2}]}"""));
                });
    }

    @Test
    @DisplayName("★ 没落到门店、手输行没有货号的不受限")
    void linesWithoutStoreOrSkuPass() {
        settings.pause("E1", "S1", "A", null, null);
        assertThatCode(() -> book.sell(Sale.enforced("E1", null, "O1", List.of(line("A", 1))))).doesNotThrowAnyException();
        assertThatCode(() -> sell("O2", new Line("", "手输", 1), new Line(null, "手输", 1))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("读端：停售与限量并存都带出来，没设的不出现")
    void statesForReaders() {
        Instant until = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        settings.pause("E1", "S1", "A", until, null);
        settings.limit("E1", "S1", "A", 4, null, null);
        settings.limit("E1", "S1", "B", 5, null, null);
        var states = book.states("S1", List.of("A", "B", "C"));
        assertThat(states).containsOnlyKeys("A", "B");
        assertThat(states.get("A").paused()).isTrue();
        assertThat(states.get("A").pausedUntil()).isEqualTo(until);
        assertThat(states.get("A").left()).isEqualTo(4);
        assertThat(states.get("B").paused()).isFalse();
    }
}
