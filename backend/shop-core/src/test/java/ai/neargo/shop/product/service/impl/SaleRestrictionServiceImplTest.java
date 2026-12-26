package ai.neargo.shop.product.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.time.BusinessCalendar;
import ai.neargo.shop.product.port.SaleRestrictionBook;
import ai.neargo.shop.product.service.SaleRestrictionService.RestrictionVO;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Line;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Sale;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 设停售、设限量（TDD-限量与临时停售 AC2、AC7、§2.2）。 */
class SaleRestrictionServiceImplTest {

    private SaleRestrictionTestDb db;
    private SaleRestrictionServiceImpl settings;
    private SaleRestrictionBook book;

    @BeforeEach
    void wire() throws Exception {
        db = new SaleRestrictionTestDb();
        var goods = mock(GoodsQueryPort.class);
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("A", sku("A", "E1", "S1"),
                "OTHER_STORE", sku("OTHER_STORE", "E1", "S2"), "OTHER_ENTITY", sku("OTHER_ENTITY", "E2", null)));
        settings = new SaleRestrictionServiceImpl(db.rules, goods);
        book = new SaleRestrictionBook(db.rules, db.claims);
    }

    private static SkuSnapshot sku(String no, String entity, String store) {
        return new SkuSnapshot(no, "G", entity, "拿铁", null, "大杯", "NORMAL", null, 100, 9, true, List.of(), null, null,
                null, null, null, store);
    }

    private void sell(String order, int qty) {
        book.sell(Sale.enforced("E1", "S1", order, List.of(new Line("A", "拿铁", qty))));
    }

    @Test
    @DisplayName("★★ 改数量保留已卖的；改到低于已卖，剩余显示 0，不报错")
    void changingTheLimitKeepsWhatWasSold() {
        settings.limit("E1", "S1", "A", 10, null, null);
        sell("O1", 4);
        settings.limit("E1", "S1", "A", 6, null, "只够六份");
        assertThat(settings.list("E1", "S1")).singleElement().satisfies(r -> {
            assertThat(r).extracting(RestrictionVO::limitQty, RestrictionVO::soldQty, RestrictionVO::leftQty,
                    RestrictionVO::reason, RestrictionVO::title, RestrictionVO::spec, RestrictionVO::goodsNo)
                    .containsExactly(6, 4, 2, "只够六份", "拿铁", "大杯", "G");
            assertThat(r.businessDate()).isEqualTo(BusinessCalendar.current().today());
        });
        settings.limit("E1", "S1", "A", 3, null, null);
        assertThat(settings.list("E1", "S1").getFirst().leftQty()).isZero();
    }

    @Test
    @DisplayName("★★ 解除后再设是新的一条，从 0 数；同一天至多一条生效")
    void clearedLimitStartsOver() {
        settings.limit("E1", "S1", "A", 2, null, null);
        sell("O1", 2);
        settings.unlimit("E1", "S1", "A", null);
        assertThat(settings.list("E1", "S1")).isEmpty();
        settings.limit("E1", "S1", "A", 2, null, null);
        assertThat(settings.list("E1", "S1").getFirst().soldQty()).isZero();
        assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM prd_sales_quota WHERE active_key IS NOT NULL",
                Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("★ 今天和明天的限量各是各的，停售与限量可以并存")
    void rulesAreListedTogether() {
        LocalDate today = BusinessCalendar.current().today();
        settings.limit("E1", "S1", "A", 5, null, null);
        settings.limit("E1", "S1", "A", 8, today.plusDays(1), null);
        settings.pause("E1", "S1", "A", null, null);
        assertThat(settings.list("E1", "S1"))
                .extracting(RestrictionVO::mode, RestrictionVO::businessDate, RestrictionVO::limitQty, RestrictionVO::expiresAt)
                .containsExactlyInAnyOrder(tuple("SOLD_OUT", null, null, null),
                        tuple("QUOTA", today, 5, BusinessCalendar.current().startOf(today.plusDays(1))),
                        tuple("QUOTA", today.plusDays(1), 8, BusinessCalendar.current().startOf(today.plusDays(2))));
        assertThat(settings.list("E1", "S2")).isEmpty();
    }

    @Test
    @DisplayName("★★ 停售过期后不再列出；再设一次重新生效，还是同一行")
    void expiredPauseCanBeSetAgain() {
        settings.pause("E1", "S1", "A", Instant.now().plus(1, ChronoUnit.HOURS), "缺牛奶");
        db.jdbc.update("UPDATE prd_sales_quota SET starts_at = TIMESTAMP '2020-01-01 00:00:00',"
                + " expires_at = TIMESTAMP '2020-01-02 00:00:00'");
        assertThat(settings.list("E1", "S1")).isEmpty();
        settings.pause("E1", "S1", "A", null, null);
        assertThat(settings.list("E1", "S1")).singleElement().satisfies(r -> {
            assertThat(r.expiresAt()).as("清掉上次的到期时刻").isNull();
            assertThat(r.reason()).isEmpty();
        });
        assertThat(db.count("prd_sales_quota")).isEqualTo(1);
    }

    @Test
    @DisplayName("★★ 别店、别家的商品设不了，过去的日期设不了")
    void refusesForeignGoodsAndPastDays() {
        for (String sku : List.of("OTHER_STORE", "OTHER_ENTITY", "MISSING")) {
            assertThatThrownBy(() -> settings.pause("E1", "S1", sku, null, null))
                    .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThatThrownBy(() -> settings.limit("E1", "S1", sku, 1, null, null)).isInstanceOf(BizException.class);
        }
        assertThatThrownBy(() -> settings.limit("E1", "S1", "A", 1, BusinessCalendar.current().today().minusDays(1), null))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThat(db.count("prd_sales_quota")).isZero();
    }

    @Test
    @DisplayName("本来没设的，解除也成功")
    void clearingNothingSucceeds() {
        settings.resume("E1", "S1", "A");
        settings.unlimit("E1", "S1", "A", null);
        assertThat(db.count("prd_sales_quota")).isZero();
    }

    private void channelRule(String no, String mode, LocalDate day, String source, String fulfillment) {
        db.jdbc.update("INSERT INTO prd_sales_quota (tenant_no, entity_no, restriction_no, store_no, sku_no, mode,"
                + " business_date, starts_at, quota_qty, reserved_qty, consumed_qty, order_source, fulfillment, status,"
                + " reason, version, deleted, created_at, updated_at) VALUES ('MAIN', 'E1', ?, 'S1', 'A', ?, ?,"
                + " TIMESTAMP '2020-01-01 00:00:00', 9, 0, 0, ?, ?, 'ACTIVE', '渠道规则', 0, 0, NOW(), NOW())",
                no, mode, day, source, fulfillment);
    }

    @Test
    @DisplayName("★★ 只对某渠道或某履约生效的规则不归这里管：不改、不解除、不列出")
    void rulesScopedToAChannelAreLeftAlone() {
        LocalDate today = BusinessCalendar.current().today();
        channelRule("FSRS1", "SOLD_OUT", null, "QR", null);
        channelRule("FSRS2", "SOLD_OUT", null, null, "DELIVERY");
        channelRule("FSRS3", "QUOTA", today, "QR", "DELIVERY");
        var before = db.jdbc.queryForList("SELECT * FROM prd_sales_quota ORDER BY restriction_no");

        assertThat(settings.list("E1", "S1")).isEmpty();
        settings.pause("E1", "S1", "A", null, "缺牛奶");
        settings.limit("E1", "S1", "A", 3, null, null);
        assertThat(settings.list("E1", "S1")).extracting(RestrictionVO::mode, RestrictionVO::reason)
                .containsExactlyInAnyOrder(tuple("SOLD_OUT", "缺牛奶"), tuple("QUOTA", ""));
        settings.resume("E1", "S1", "A");
        settings.unlimit("E1", "S1", "A", null);

        assertThat(settings.list("E1", "S1")).isEmpty();
        assertThat(db.jdbc.queryForList("SELECT * FROM prd_sales_quota WHERE restriction_no LIKE 'FSRS%'"
                + " ORDER BY restriction_no")).isEqualTo(before);
    }
}
