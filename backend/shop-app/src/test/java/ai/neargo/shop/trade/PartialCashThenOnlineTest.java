package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.support.FakeNearPay;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.service.OfflineRecordService;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.util.List;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 店员先收部分现金、顾客又在线上付全额（零售-先收部分现金再线上付全额.md）。<b>零售两条记的是现状，不是想要的结果</b>：
 * 多收的钱留在单上，没标异常，也没人退。修好后要跟着改。美业那条是对照：它走付款链接，多收会标出来。
 * 餐饮先付单的整条链在 {@code FoodPrepayPartialCashNativeIT}。
 */
@SpringBootTest
@ActiveProfiles("test")
class PartialCashThenOnlineTest {
    private static final String ENTITY = "M0001";
    private static final long DUE = 1000;

    @Autowired private OfflineRecordService cash;
    @Autowired private OrderService orders;
    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private OfflinePaymentMapper payments;
    @Autowired private FakeNearPay nearPay;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MarketPort markets;
    @Autowired private MerchantQueryPort merchants;

    private String store;
    private String currency;

    record Order(String pg, String so) { }

    @BeforeEach
    void aStore() {
        store = jdbc.queryForList("SELECT store_no FROM mch_store WHERE entity_no=? ORDER BY id", String.class, ENTITY)
                .getFirst();
        currency = markets.find(merchants.marketOf(ENTITY)).orElseThrow().currency();
    }

    @ParameterizedTest(name = "付款页先打开 = {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("★★★ 现状：零售线上单也记得进现金，单还是待付；顾客再付全额，多收的没有标异常")
    void aRetailOnlineOrderKeepsBothPayments(boolean pageOpenFirst) {
        var o = order("RETAIL");
        if (pageOpenFirst) openOnline(o);
        record(o, 400);
        assertThat(status(o)).isEqualTo("WAIT_PAY");

        payOnline(o);

        assertThat(status(o)).isEqualTo("WAIT_FULFILL");
        assertThat(received(o)).containsExactly(tuple("OFFLINE", 400L, null), tuple("ONLINE", DUE, null));
        assertThat(DataScopeContext.executeWithoutScope(() -> payments.lateOnlinePayments(1000)))
                .as("自动退款任务取数时挑不到它").noneMatch(row -> row.containsValue(o.so()));
    }

    @Test
    @DisplayName("★★★ 现状：零售线上单记现金不核对应收，超过应收、付清之后都还能再记")
    void cashOnARetailOnlineOrderIsNotCheckedAgainstTheDue() {
        var o = order("RETAIL");
        record(o, DUE);
        assertThat(status(o)).as("现金收满了也不算付清").isEqualTo("WAIT_PAY");
        record(o, 300);
        payOnline(o);
        record(o, 200);
        assertThat(received(o)).extracting(t -> t.toList().get(1)).containsExactly(DUE, 300L, DUE, 200L);
    }

    @Test
    @DisplayName("★★ 对照：美业先付单的付款链接先开、店员又收了现金，顾客再付全额 —— 标成多收，只退多出的 400")
    void aBeautyOrderPaidThroughItsLinkIsFlagged() {
        var o = order("BEAUTY");
        record(o, 400);
        assertThatThrownBy(() -> record(o, 700)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ORDER_PAYMENT_OVER_DUE));
        String link = "PO" + o.so();
        assertThat(settlements.attachCollection(new PaidCollection(link, store, o.so(), currency, DUE, "LINEPAY")))
                .isTrue();

        assertThat(received(o)).containsExactly(tuple("OFFLINE", 400L, null),
                tuple("STORE_COLLECT", DUE, "AMOUNT_MISMATCH"));
        assertThat(payments.abnormalDue(o.so())).isEqualTo(400);
    }

    private void record(Order o, long minor) {
        cash.record(new OfflineRecordService.Scope(ENTITY, store, "CLERK"), new OfflineRecordService.RecordCmd(
                UUID.randomUUID().toString(), minor, currency, "CASH", o.so(), null, null, null));
    }

    private void openOnline(Order o) {
        nearPay.open(new SettlePort.PaymentOpen(o.pg(), "U-PC", null, "WECHAT", DUE, "test",
                currency, List.of()));
    }

    private void payOnline(Order o) {
        if (nearPay.outTradeNo(o.pg()).isEmpty()) openOnline(o);
        nearPay.markPaid(o.pg());
        var paid = nearPay.paid(o.pg());
        assertThat(paid.amountMinor()).as("线上付的是全额").isEqualTo(DUE);
        orders.markPaid(o.pg(), paid.payChannel(), paid.tradeNo());
    }

    private String status(Order o) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, o.so());
    }

    private List<Tuple> received(Order o) {
        return jdbc.query("SELECT source, amount_minor, exception_reason FROM ord_payment WHERE store_order_no=?"
                + " AND deleted=0 ORDER BY id", (r, i) -> tuple(r.getString(1), r.getLong(2), r.getString(3)), o.so());
    }

    /** 顾客自己下的单：合并支付单待在线付，一张门店订单 */
    private Order order(String caller) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        var o = new Order("PG" + id, "SO" + id);
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, user_no, status, currency,"
                + " pay_amount, goods_amount, admission_kind, customer_kind, caller, identity_revision, pay_deadline_at,"
                + " client_order_no, created_at, updated_at) VALUES (?, 'MAIN', ?, ?, 'U-PC', 'WAIT_PAY', ?,"
                + " ?, ?, 'LEGACY_FUNDED', 'USER', ?, 1, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.pg(), ENTITY, store, currency, DUE, DUE, caller, System.currentTimeMillis() + 600_000L, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', ?, ?, 'U-PC', 'WAIT_PAY', 'STORE_PICKUP', ?, ?, 0,"
                + " 'LEGACY_FUNDED', 'USER', ?, 'NORMAL', 1, 2, 'ONLINE', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                o.so(), o.pg(), ENTITY, store, DUE, DUE, caller, currency);
        return o;
    }
}
