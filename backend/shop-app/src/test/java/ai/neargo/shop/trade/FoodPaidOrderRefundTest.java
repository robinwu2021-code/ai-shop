package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.DomainEvent;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Line;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Release;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.View;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** 餐饮先付单付款后按菜退款（TDD-餐饮付款后退菜退款）：走统一退款，金额等于这道菜的实付，重试与并发都只退一次。 */
@SpringBootTest
@ActiveProfiles("test")
class FoodPaidOrderRefundTest {
    private static final String E = "FRE", S = "FRS";

    @Autowired private IndustryOrderRefundPort refunds;
    @Autowired private StoreOrderRefundService storeRefunds;
    @Autowired private JdbcTemplate jdbc;
    @MockitoSpyBean private OutboxEventBus events;
    @MockitoSpyBean private StockPort stock;
    @MockitoBean private CollectionRefundPort collections;
    /** 活动事实查询用 MySQL 的 JSON_VALUE，H2 跑不了；这里没有活动，替身回 null */
    @MockitoBean private PosActivitySaleMapper posFacts;

    @Test
    @DisplayName("订单行带出来源批次：后付结帐单靠它认出是哪一批的菜")
    void itemsCarryTheirSourceBatch() {
        var o = paid("CNY", new long[] {701, 299}, new int[] {1, 2}, "CASH");
        jdbc.update("UPDATE ord_item SET source_batch_no='BATCH-1' WHERE id=?", o.items().getFirst());
        assertThat(refunds.items(E, S, o.so())).extracting(IndustryOrderRefundPort.Item::sourceBatchNo)
                .containsExactly("BATCH-1", null);
    }

    @Test
    @DisplayName("退一道菜：退的就是这道菜的实付；同一请求键重发不多退；退完整张单转已退款")
    void refundsExactlyThePaidShareOfTheDish() {
        var o = paid("CNY", new long[] {701, 299}, new int[] {1, 2}, "CASH");
        var first = refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1)));
        assertThat(first.status()).isEqualTo("SUCCEEDED");
        assertThat(first.amountMinor()).isEqualTo(701);
        assertThat(first.legs()).extracting(IndustryOrderRefundPort.Leg::outcome).containsExactly("CASH_TO_RETURN");
        assertThat(item(o, 0)).isEqualTo("1|701");

        var again = refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1)));
        assertThat(again.refundNo()).isEqualTo(first.refundNo());
        assertThat(refunded(o)).isEqualTo(701);

        // 299 分两件：先退 149，最后一件把尾差带走
        assertThat(refunds.refund(byLine(o, "K2", new Line(o.items().get(1), 1))).amountMinor()).isEqualTo(149);
        assertThat(refunds.refund(byLine(o, "K3", new Line(o.items().get(1), 1))).amountMinor()).isEqualTo(150);
        assertThat(sub(o)).isEqualTo("REFUNDED");
        verify(events, times(3)).publish(argThat((DomainEvent d) -> d instanceof OrderEvents.SubOrderRefunded r
                && r.subOrderNo().equals(o.so())));
    }

    @Test
    @DisplayName("这道菜已经退光：拒绝，回剩余可退，不再动钱")
    void refusesMoreThanTheDishHas() {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1)));
        var preview = refunds.preview(byLine(o, null, new Line(o.items().getFirst(), 1)));
        assertThat(preview.status()).isEqualTo("REFUSED");
        var refused = refunds.refund(byLine(o, "K2", new Line(o.items().getFirst(), 1)));
        assertThat(refused.status()).isEqualTo("REFUSED");
        assertThat(refused.failCode()).isEqualTo("PAY_REFUND_EXCEEDS");
        assertThat(refunded(o)).isEqualTo(600);
    }

    @Test
    @DisplayName("已按金额退过一部分的单：剩下的钱不够这道菜，拒绝")
    void refusesWhenThePartialRefundAlreadyTookTheMoney() {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        assertThat(refunds.refund(new Command(E, S, "OP1", o.so(), null, 500L, "补偿", "A1")).status())
                .isEqualTo("SUCCEEDED");
        assertThat(refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1))).failCode())
                .isEqualTo("PAY_REFUND_EXCEEDS");
        assertThat(item(o, 0)).isEqualTo("0|0");
        assertThat(refunds.refund(byLine(o, "K2", new Line(o.items().get(1), 1))).amountMinor()).isEqualTo(400);
    }

    @Test
    @DisplayName("台币只能退整元：零头攒到后面的行，全退完一元不差")
    void taiwanDollarRefundsAreWholeDollars() {
        var o = paid("TWD", new long[] {3350, 3350, 3300}, new int[] {1, 1, 1}, "CASH");
        assertThat(refunds.refund(byLine(o, "K1", new Line(o.items().get(0), 1))).amountMinor()).isEqualTo(3300);
        assertThat(refunds.refund(byLine(o, "K2", new Line(o.items().get(1), 1))).amountMinor()).isEqualTo(3400);
        assertThat(refunds.refund(byLine(o, "K3", new Line(o.items().get(2), 1))).amountMinor()).isEqualTo(3300);
        assertThat(sub(o)).isEqualTo("REFUNDED");
    }

    @Test
    @DisplayName("并发：同一个请求键、不同请求键各抢同一道菜，只退一次")
    void concurrentRefundsPayOnce() throws Exception {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        var results = race(List.of("K1", "K1", "K2", "K3").stream()
                .<Callable<View>>map(k -> () ->
                        refunds.refund(byLine(o, k, new Line(o.items().getFirst(), 1)))).toList());
        assertThat(results).filteredOn(v -> "SUCCEEDED".equals(v.status()))
                .extracting(View::refundNo).containsOnly(results.stream().filter(v -> v.refundNo() != null)
                        .findFirst().orElseThrow().refundNo());
        assertThat(refunded(o)).isEqualTo(600);
        assertThat(item(o, 0)).isEqualTo("1|600");
    }

    @Test
    @DisplayName("线上付的：原路退，记一笔线上退款；没回结果是处理中，退不成只补退失败的那部分")
    void onlinePaymentGoesBackTheSameWay() {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "ONLINE");
        when(collections.refundOnline(eq(true), eq("PAY" + o.so()), eq(600L), any(), eq("OP1"), any()))
                .thenReturn(new CollectionRefundPort.Result("RF1", "FAILED", null, "CHANNEL_REJECTED", null));
        var failed = refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1)));
        assertThat(failed.status()).isEqualTo("FAILED");
        assertThat(failed.failedMinor()).isEqualTo(600);
        assertThat(refunded(o)).isZero();

        when(collections.refundOnline(eq(true), eq("PAY" + o.so()), eq(600L), any(), eq("OP1"), any()))
                .thenReturn(new CollectionRefundPort.Result("RF2", "PROCESSING", null, null, null));
        var retry = new Command(E, S, "OP1", o.so(), null, 600L, "退菜", "K1:R1");
        assertThat(refunds.refund(retry).status()).isEqualTo("PROCESSING");
        when(collections.refundOnline(eq(true), eq("PAY" + o.so()), eq(600L), any(), any(), any()))
                .thenReturn(new CollectionRefundPort.Result("RF2", "SUCCEEDED", System.currentTimeMillis(),
                        null, null));
        var done = refunds.get(E, S, o.so(), refunds.refund(retry).refundNo());
        assertThat(done.status()).isEqualTo("SUCCEEDED");
        assertThat(refunded(o)).isEqualTo(600);
        assertThat(jdbc.queryForObject("SELECT CONCAT(source,'|',amount_minor) FROM ord_payment WHERE store_order_no=?"
                + " AND purpose='REFUND'", String.class, o.so())).isEqualTo("ONLINE|-600");
        // 行上与单上的已退对齐了，这张单不再被当成退款在途，可以按净收开票
        assertThat(item(o, 0)).isEqualTo("1|600");
    }

    @Test
    @DisplayName("线上单走售后退过的，统一退款不能再退一次")
    void afterSaleRefundsCountAgainstTheSamePayment() {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "ONLINE");
        jdbc.update("INSERT INTO ord_refund_obligation (tenant_no, execution_no, store_order_no, kind, source_no,"
                + " input_hash, payload_json, currency, amount_minor, state)"
                + " VALUES ('MAIN', ?, ?, 'CASH', 'X', ?, '{}',"
                + " 'CNY', 600, 'PROCESSING')", "RF-" + o.so(), o.so(), "0".repeat(64));
        assertThat(refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1))).failCode())
                .isEqualTo("PAY_REFUND_EXCEEDS");
        verify(collections, times(0)).refundOnline(anyBoolean(), any(), anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("先上一道、剩下的退掉：没有要上的了，单到已完成，完成事件只发一次")
    void returningTheRestCompletesAPartlyServedOrder() {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        served(o, 0, 1);
        refunds.refund(byLine(o, "K1", new Line(o.items().get(1), 1)));
        assertThat(sub(o)).isEqualTo("COMPLETED");
        refunds.refund(byLine(o, "K1", new Line(o.items().get(1), 1)));
        // 上过的那道之后再退：钱照退，不再完成一次
        refunds.refund(byLine(o, "K2", new Line(o.items().getFirst(), 1)));
        assertThat(sub(o)).isEqualTo("REFUNDED");
        assertThat(completions(o)).isEqualTo(1);
    }

    @Test
    @DisplayName("还有没上的、一道都没上的、按金额退的、外送的：退款不替它们收尾")
    void refundsDoNotCloseOrdersWithWorkLeft() {
        var pending = paid("CNY", new long[] {600, 400, 300}, new int[] {1, 1, 1}, "CASH");
        served(pending, 0, 1);
        refunds.refund(byLine(pending, "K1", new Line(pending.items().get(1), 1)));
        var untouched = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        refunds.refund(byLine(untouched, "K1", new Line(untouched.items().get(1), 1)));
        var byAmount = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        served(byAmount, 0, 1);
        refunds.refund(new Command(E, S, "OP1", byAmount.so(), null, 400L, "补偿", "A1"));
        var delivery = paid("CNY", new long[] {600, 400}, new int[] {1, 1}, "CASH");
        served(delivery, 0, 1);
        jdbc.update("UPDATE ord_store_order SET fulfillment='MERCHANT_DELIVERY' WHERE store_order_no=?", delivery.so());
        refunds.refund(byLine(delivery, "K1", new Line(delivery.items().get(1), 1)));
        assertThat(List.of(pending, untouched, byAmount, delivery)).extracting(this::sub).containsOnly("WAIT_FULFILL");
    }

    @Test
    @DisplayName("白送的菜退掉：没有钱退，但这份不用再上；同一请求键重发只记一次")
    void returningAFreeDishCountsThePortion() {
        var o = paid("CNY", new long[] {600, 0}, new int[] {1, 2}, "CASH");
        served(o, 0, 1);
        for (int i = 0; i < 2; i++) {
            var view = refunds.refund(byLine(o, "K1", new Line(o.items().get(1), 1)));
            assertThat(view.status()).isEqualTo("SUCCEEDED");
            assertThat(view.amountMinor()).isZero();
        }
        assertThat(item(o, 1)).isEqualTo("1|0");
        assertThat(sub(o)).isEqualTo("WAIT_FULFILL");
        refunds.refund(byLine(o, "K2", new Line(o.items().get(1), 1)));
        assertThat(sub(o)).isEqualTo("COMPLETED");
        assertThat(refunded(o)).isZero();
    }

    @Test
    @DisplayName("每道都退了，只剩不足一元退不掉的零头：算全退，单到已退款")
    void onlyCentsLeftCountsAsFullyRefunded() {
        var o = paid("TWD", new long[] {4980, 4980}, new int[] {1, 1}, "CASH");
        assertThat(refunds.refund(byLine(o, "K1", new Line(o.items().get(0), 1))).amountMinor()).isEqualTo(4900);
        assertThat(sub(o)).isEqualTo("WAIT_FULFILL");
        assertThat(refunds.refund(byLine(o, "K2", new Line(o.items().get(1), 1))).amountMinor()).isEqualTo(5000);
        assertThat(sub(o)).isEqualTo("REFUNDED");
        verify(events).publish(argThat((DomainEvent d) -> d instanceof OrderEvents.SubOrderRefunded r
                && r.subOrderNo().equals(o.so()) && r.full()));
    }

    @Test
    @DisplayName("★★★ 订单页整单退：事件带着退款单号和之前没退过的那几份；餐饮自己退的认得出是同一个退款单号；重发不再发")
    void refundEventTellsTheIndustryWhatWasRefunded() {
        var o = paid("CNY", new long[] {701, 299, 500}, new int[] {1, 2, 1}, "CASH");
        jdbc.update("UPDATE ord_item SET source_batch_no='BATCH-1' WHERE id=?", o.items().get(1));

        var byFood = refunds.refund(byLine(o, "K1", new Line(o.items().getFirst(), 1), new Line(o.items().get(1), 1)));
        assertThat(refundEvents(o)).singleElement().satisfies(e -> {
            assertThat(e.refundOrderNo()).isEqualTo(byFood.refundNo());
            assertThat(e.full()).isFalse();
            assertThat(e.lines()).isNull();
        });

        var cashier = new StoreOrderRefundService.Scope(E, S, "OP1", true, true);
        var whole = new StoreOrderRefundService.RefundCmd(o.so(), null, "客人不要了", "K2");
        var byStaff = storeRefunds.refund(cashier, whole);
        storeRefunds.refund(cashier, whole);
        assertThat(sub(o)).isEqualTo("REFUNDED");
        assertThat(refundEvents(o)).hasSize(2).last().satisfies(e -> {
            assertThat(e.refundOrderNo()).isEqualTo(byStaff.refundNo());
            assertThat(e.full()).isTrue();
            assertThat(e.lines()).containsExactly(
                    new OrderEvents.RefundedLine(o.items().get(1), "BATCH-1", ref(o, 1), "SKU1", 1, 150),
                    new OrderEvents.RefundedLine(o.items().get(2), null, ref(o, 2), "SKU2", 1, 500));
        });
    }

    @Test
    @DisplayName("★★ 只按金额退了一部分：说不清是哪几份，不带行")
    void amountOnlyRefundNamesNoLines() {
        var o = paid("CNY", new long[] {701, 299}, new int[] {1, 2}, "CASH");
        storeRefunds.refund(new StoreOrderRefundService.Scope(E, S, "OP1", true, true),
                new StoreOrderRefundService.RefundCmd(o.so(), 300L, "少收", "K1"));
        assertThat(refundEvents(o)).singleElement().satisfies(e -> {
            assertThat(e.full()).isFalse();
            assertThat(e.lines()).isNull();
        });
    }

    @Test
    @DisplayName("没做的放回库存：按累计停做的数量放，只放下单时占了的")
    void releasesOnlyWhatWasNotMade() {
        var o = paid("CNY", new long[] {600, 400}, new int[] {1, 3}, "CASH");
        jdbc.update("INSERT INTO ord_industry_order_source (tenant_no, entity_no, store_no, order_no, sub_order_no,"
                + " buyer_no, actor_no, source_system, source_type, source_no, source_version, source_hash, order_mode,"
                + " quote_no, confirmation_digest, request_hash, status, created_at, updated_at)"
                + " VALUES ('MAIN', ?, ?, ?,"
                + " ?, 'U-FR', 'U-FR', 'FOOD', 'CART', ?, 1, ?, 'PREPAY', ?, ?, ?, 'BOUND', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP)", E, S, o.pg(), o.so(), "C" + o.so(), "0".repeat(64), "Q" + o.so(),
                "0".repeat(64), "0".repeat(64));
        // 下单时冻结的占用只有 SKU1：另一道不记库存，停做了也没有可放回的
        jdbc.update("INSERT INTO ord_create_intent (pay_no, user_no, endpoint, request_hash, stock_authority,"
                + " stock_needs_json, status, next_attempt_at, created_at, updated_at) VALUES (?, 'U-FR', 'FR', ?,"
                + " 'INVENTORY', ?, 'COMMITTED', 0, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", o.pg(), "0".repeat(64),
                "[{\"skuNo\":\"SKU1\",\"qty\":3,\"storeNo\":\"" + S + "\",\"fulfillmentRef\":\"" + o.so()
                        + "\",\"lifecycleVersion\":2}]");
        doNothing().when(stock).releaseAllocatedTo(any(), any(), any());
        refunds.releaseStock(E, S, o.pg(), "OP", List.of(new Release(ref(o, 0), BigDecimal.ONE),
                new Release(ref(o, 1), new BigDecimal("2.000000"))));
        verify(stock).releaseAllocatedTo(o.so(), o.pg(), List.of(new StockPort.SkuQty("SKU1", 2, S, o.so(), 2)));
    }

    // ------------------------------------------------------------------ 夹具

    record Order(String pg, String so, List<Long> items) { }

    private static Command byLine(Order o, String key, Line... lines) {
        return new Command(E, S, "OP1", o.so(), List.of(lines), null, "退菜", key);
    }

    private static String ref(Order o, int index) {
        return (index + o.so()).toLowerCase() + "0".repeat(64 - 1 - o.so().length());
    }

    private static List<View> race(List<Callable<View>> calls) throws Exception {
        try (var pool = Executors.newFixedThreadPool(calls.size())) {
            var out = new ArrayList<View>();
            for (Future<View> f : pool.invokeAll(calls)) out.add(f.get());
            return out;
        }
    }

    private String item(Order o, int index) {
        return jdbc.queryForObject("SELECT CONCAT(refunded_qty,'|',refunded_minor) FROM ord_item WHERE id=?",
                String.class, o.items().get(index));
    }

    private long refunded(Order o) {
        return jdbc.queryForObject("SELECT COALESCE(refunded_minor,0) FROM ord_store_order WHERE store_order_no=?",
                Long.class, o.so());
    }

    /** 这一行已经上了几份 */
    private void served(Order o, int index, int quantity) {
        String line = "LN-" + o.items().get(index);
        jdbc.update("UPDATE ord_item SET line_no=? WHERE id=?", line, o.items().get(index));
        jdbc.update("INSERT INTO ord_fulfillment_unit (tenant_no, unit_no, entity_no, store_order_no, source_line_no,"
                + " order_item_id, unit_ordinal, source_kind, source_component_ref, done_qty, state)"
                + " VALUES ('MAIN', ?, ?, ?, ?, ?, 1, 'INDUSTRY_ORDER', ?, ?, 'DOING')",
                "FU-" + o.items().get(index), E,
                o.so(), line, o.items().get(index), ref(o, index), quantity);
    }

    private int completions(Order o) {
        return (int) mockingDetails(events).getInvocations().stream().flatMap(i -> Arrays.stream(i.getArguments()))
                .filter(a -> a instanceof OrderEvents.SubOrderCompleted c && c.subOrderNo().equals(o.so())).count();
    }

    private List<OrderEvents.StoreOrderRefunded> refundEvents(Order o) {
        return mockingDetails(events).getInvocations().stream().flatMap(i -> Arrays.stream(i.getArguments()))
                .filter(OrderEvents.StoreOrderRefunded.class::isInstance)
                .map(OrderEvents.StoreOrderRefunded.class::cast).filter(e -> e.storeOrderNo().equals(o.so())).toList();
    }

    private String sub(Order o) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, o.so());
    }

    /** 行业端口建的先付单，已付清：{@code CASH} 当面收现金，{@code ONLINE} 顾客线上付 */
    private Order paid(String currency, long[] shares, int[] quantities, String how) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String g = "PG" + id, so = "SO" + id;
        long amount = Arrays.stream(shares).sum();
        jdbc.update("INSERT INTO ord_pay_group"
                + " (pay_group_no, tenant_no, entity_no, store_no, user_no, status, currency,"
                + " pay_amount, goods_amount, admission_kind, customer_kind, caller, identity_revision,"
                + " client_order_no, paid_at, created_at, updated_at) VALUES (?, 'MAIN', ?, ?, 'U-FR', 'PAID', ?,"
                + " ?, ?, 'LEGACY_FUNDED', 'USER', 'FOOD', 1, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                g, E, S, currency, amount, amount, "C" + id, System.currentTimeMillis());
        jdbc.update("INSERT INTO ord_store_order"
                + " (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind,"
                + " customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', ?, ?, 'U-FR', 'WAIT_FULFILL', 'DINE_IN', ?, ?, 0,"
                + " 'LEGACY_FUNDED', 'USER', 'FOOD', 'NORMAL', 1, 2, 'ONLINE', ?, CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP)", so, g, E, S, amount, amount, currency);
        for (int i = 0; i < shares.length; i++) {
            jdbc.update("INSERT INTO ord_item"
                    + " (store_order_no, pay_group_no, goods_no, sku_no, title, price, qty, amount,"
                    + " paid_share_minor, refunded_qty, refunded_minor, source_component_ref, created_at, updated_at)"
                    + " VALUES (?, ?, ?, ?, '菜', ?, ?, ?, ?, 0, 0, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", so, g,
                    "G" + i, "SKU" + i, shares[i], quantities[i], shares[i], shares[i],
                    ref(new Order(g, so, List.of()), i));
        }
        boolean online = "ONLINE".equals(how);
        jdbc.update("INSERT INTO ord_payment (tenant_no, entity_no, store_no, record_no, amount_minor, currency,"
                + " pay_group_no, store_order_no, biz_type, biz_no, source, purpose, status, method, pay_order_no,"
                + " request_key, offline_request_hash, received_at) VALUES ('MAIN', ?, ?, ?, ?, ?, ?, ?, 'SUB_ORDER',"
                + " ?, ?, 'PAY', 'CONFIRMED', ?, ?, ?, ?, CURRENT_TIMESTAMP)", E, S, "R" + so, amount, currency, g,
                so, so,
                online ? "ONLINE" : "OFFLINE", online ? null : "CASH", "PAY" + so, "RK" + so,
                online ? null : "0".repeat(64));
        return new Order(g, so, jdbc.queryForList("SELECT id FROM ord_item WHERE store_order_no=? ORDER BY id",
                Long.class, so));
    }
}
