package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ai.neargo.shop.trade.dto.OrderVO;
import ai.neargo.shop.trade.policy.OnlinePricing;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/** 线上建单落的报价：真的映射器写进内存库，再从三张表里对账（TDD-试算与报价统一 §4.1、§6.8）。 */
class OnlineSaleQuoteTest {
    private final QuotedSaleTables tables = new QuotedSaleTables();

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    /** 真的下一单，把交给落报价的东西接下来，订单与行先写进库，再真的落 */
    @SuppressWarnings("unchecked")
    private OnlineSaleQuote quoted(OnlineCheckout c, OnlineSale sale) {
        var received = mock(OnlineSaleQuote.class);
        ReflectionTestUtils.setField(c.orders, "saleQuotes", received);
        c.pricing(OnlinePricing.UNIFIED).placed(sale.cart.apply(c));
        ArgumentCaptor<List<OnlineSaleQuote.Placed>> placed = ArgumentCaptor.forClass(List.class);
        var result = ArgumentCaptor.forClass(ai.neargo.shop.spi.marketing.OrderBenefitPort.CheckoutResult.class);
        ArgumentCaptor<List<List<ai.neargo.shop.spi.marketing.OrderBenefitPort.Occupied>>> used = ArgumentCaptor.forClass(List.class);
        verify(received).record(placed.capture(), result.capture(), used.capture(), any());
        placed.getValue().forEach(p -> {
            p.order().setTenantNo("MAIN");
            tables.orders.insert(p.order());
            p.lines().forEach(line -> {
                line.setId(null);
                line.setTenantNo("MAIN");
                tables.items.insert(line);
            });
        });
        var quotes = new OnlineSaleQuote(tables.facts, c.steps);
        quotes.record(placed.getValue(), result.getValue(), used.getValue(), "d".repeat(64));
        return quotes;
    }

    @ParameterizedTest
    @EnumSource
    void headLinesAndAllocationsAddUp(OnlineSale sale) {
        var c = new OnlineCheckout("TWD");
        quoted(c, sale);
        assertThat(count("ord_price_quote")).isEqualTo(c.subs.size());
        for (var sub : c.subs) {
            var head = tables.sql.queryForMap("SELECT q.* FROM ord_price_quote q JOIN ord_store_order s ON s.quote_no=q.quote_no"
                    + " WHERE s.store_order_no=?", sub.getStoreOrderNo());
            String quoteNo = (String) head.get("quote_no");
            assertThat(head).containsEntry("engine_spec_version", "ONLINE_SALE").containsEntry("status", "CONSUMED")
                    .containsEntry("retained_ref", sub.getPayGroupNo()).containsEntry("economics_hash", "d".repeat(64))
                    .containsEntry("goods_minor", sub.getGoodsAmount()).containsEntry("fee_minor", sub.getFreightAmount())
                    .containsEntry("receivable_minor", sub.getPayAmount());
            long activity = sum("ord_price_quote_allocation", "amount_minor", quoteNo, " AND allocation_kind='ACTIVITY'");
            long coupon = sum("ord_price_quote_allocation", "amount_minor", quoteNo, " AND allocation_kind='COUPON'");
            assertThat(activity + coupon).isEqualTo(sub.getDiscountAmount());
            assertThat(sum("ord_price_quote_allocation", "amount_minor", quoteNo, " AND owner='PLATFORM'"))
                    .isEqualTo(sub.getDiscountPlatform());
            assertThat(head).containsEntry("activity_discount_minor", activity).containsEntry("coupon_discount_minor", coupon);
            assertThat(sum("ord_price_quote_line", "goods_minor", quoteNo, "")).isEqualTo(sub.getGoodsAmount());
            assertThat(sum("ord_price_quote_line", "activity_discount_minor", quoteNo, "")).isEqualTo(activity);
            assertThat(sum("ord_price_quote_line", "coupon_discount_minor", quoteNo, "")).isEqualTo(coupon);
            assertThat(sum("ord_price_quote_line", "receivable_minor", quoteNo, "")).isEqualTo(sub.getPayAmount());
        }
        // 每个付钱的行都指得到自己的报价行
        assertThat(tables.sql.queryForObject("SELECT COUNT(*) FROM ord_item i JOIN ord_price_quote_line l"
                + " ON l.source_line_no=i.line_no AND l.receivable_minor=i.paid_share_minor", Integer.class))
                .isEqualTo(count("ord_item"));
    }

    /** 平台与商家各出一部分的活动记成两条 */
    @Test
    void sharedFundingIsTwoAllocations() {
        quoted(new OnlineCheckout("CNY"), OnlineSale.PLATFORM_ACTIVITY);
        assertThat(tables.sql.queryForList("SELECT owner,amount_minor,basis_minor,benefit_ref FROM ord_price_quote_allocation"
                + " ORDER BY step_order").stream().map(Map::toString)).containsExactly(
                "{owner=PLATFORM, amount_minor=399, basis_minor=5980, benefit_ref=PLATFORM}",
                "{owner=MERCHANT, amount_minor=600, basis_minor=5980, benefit_ref=PLATFORM}");
    }

    /** 会员价单独记一种；订单详情从分摊里取得回名称与金额，付清时它没有状态要改 */
    @Test
    void theMemberPriceIsReadBackFromTheAllocations() {
        var c = new OnlineCheckout("CNY");
        c.gold("E1", 9000);
        var quotes = quoted(c, OnlineSale.SINGLE_STORE);
        var sub = c.subs.getFirst();
        assertThat(quotes.memberPrice(sub)).isEqualTo(new OrderVO.DiscountLine("MEMBER_PRICE", "金卡", 1053, "MERCHANT"));
        assertThat(sub.getDiscountAmount()).isEqualTo(1053);
        quotes.paid(sub);
        assertThat(statuses(sub.getStoreOrderNo())).containsOnlyNulls();
        assertThat(tables.sql.queryForObject("SELECT activity_discount_minor FROM ord_price_quote", Long.class)).isEqualTo(1053);
    }

    @Test
    void ordersWithoutAMemberPriceSayNothing() {
        var c = new OnlineCheckout("CNY");
        assertThat(quoted(c, OnlineSale.CUT).memberPrice(c.subs.getFirst())).isNull();
    }

    /** 付清核销、取消作废，定了就不再变；别的单不动 */
    @Test
    void allocationsAreDecidedOnce() {
        var c = new OnlineCheckout("CNY");
        var quotes = quoted(c, OnlineSale.EVERYTHING);
        var paid = c.subs.getFirst();
        quotes.paid(paid);
        quotes.cancelled(paid);
        assertThat(statuses(paid.getStoreOrderNo())).containsOnly("COMMITTED");
        assertThat(statuses(c.subs.get(1).getStoreOrderNo())).containsOnly("APPLIED");
        quotes.cancelled(c.subs.get(1));
        assertThat(statuses(c.subs.get(1).getStoreOrderNo())).containsOnly("CANCELLED");
    }

    // ------------------------------------------------------------------ 名称进分摊表（TDD-试算与报价统一 §6.11）

    /** 每种线上单：活动、券、等级都有名称，合计就是订单优惠；没有优惠的是空表 */
    @ParameterizedTest
    @EnumSource
    void everyDiscountIsNamedInTheAllocations(OnlineSale sale) {
        var c = new OnlineCheckout("TWD");
        var quotes = quoted(c, sale);
        for (var sub : c.subs) {
            var lines = quotes.discountLines(sub);
            assertThat(lines).allMatch(l -> l.name() != null && l.amountMinor() > 0);
            assertThat(lines.stream().mapToLong(OrderVO.DiscountLine::amountMinor).sum()).isEqualTo(sub.getDiscountAmount());
        }
    }

    /** 平台与商家各出一部分的活动给两条，各写各的出资方 */
    @Test
    void theFunderComesFromTheAllocation() {
        var c = new OnlineCheckout("CNY");
        var quotes = quoted(c, OnlineSale.PLATFORM_ACTIVITY);
        assertThat(quotes.discountLines(c.subs.getFirst())).extracting(l -> l.amountMinor() + "|" + l.funder())
                .containsExactly("399|PLATFORM", "600|MERCHANT");
    }

    /** 订单详情先读分摊；名称不齐就照旧问会员营销，以前记在凭据里的等级名仍读得出 */
    @Test
    void theOrderDetailFallsBackWhenNamesAreMissing() {
        var c = new OnlineCheckout("CNY");
        c.gold("E1", 9000);
        var quotes = quoted(c, OnlineSale.SINGLE_STORE);
        ReflectionTestUtils.setField(c.orders, "saleQuotes", quotes);
        var sub = c.subs.getFirst();
        var gold = new OrderVO.DiscountLine("MEMBER_PRICE", "金卡", 1053, "MERCHANT");
        assertThat(quotes.discountLines(sub)).containsExactly(gold);
        assertThat(c.orders.discountLinesOf(sub)).containsExactly(gold);

        tables.sql.update("UPDATE ord_price_quote_allocation SET benefit_name=NULL,"
                + "evidence_snapshot='{\"ruleVersion\":\"LR-1\",\"name\":\"金卡\"}'");
        assertThat(quotes.discountLines(sub)).isEmpty();
        assertThat(c.orders.discountLinesOf(sub)).containsExactly(gold);
    }

    private List<String> statuses(String subNo) {
        return tables.sql.queryForList("SELECT status FROM ord_price_quote_allocation WHERE store_order_no=?", String.class, subNo);
    }

    private int count(String table) {
        return tables.sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private long sum(String table, String column, String quoteNo, String more) {
        return tables.sql.queryForObject("SELECT COALESCE(SUM(" + column + "),0) FROM " + table + " WHERE quote_no=?" + more,
                Long.class, quoteNo);
    }
}
