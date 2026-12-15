package ai.neargo.shop.trade.order.projection;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 订单改造 K2：门店销售单付清经状态机（P1），付清或取消后才到的收款记为异常。 */
@SpringBootTest
@ActiveProfiles("test")
class StoreOrderPaymentK2Test {

    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private JdbcTemplate jdbc;
    /** 活动事实查询用 MySQL 的 JSON_VALUE，H2 跑不了；这里没有活动，替身回 null */
    @MockitoBean private ai.neargo.shop.trade.mapper.PosActivitySaleMapper posFacts;

    @Test
    @DisplayName("★★★ 收款付清：门店订单经 P1 到已完成、写状态流水、付款状态 PAID；同一笔再来不重复入帐，另一笔记 DUPLICATE")
    void paidThroughMachine() {
        String so = sale("WAIT_PAY");
        String p1 = "PO" + UUID.randomUUID().toString().substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p1, "K2S", so, "TWD", 100, "LINEPAY"))).isTrue();
        Map<String, Object> r = jdbc.queryForMap("SELECT status, pay_state, completed_at FROM ord_store_order"
                + " WHERE store_order_no = ?", so);
        assertThat(r.get("STATUS")).isEqualTo("COMPLETED");
        assertThat(r.get("PAY_STATE")).isEqualTo("PAID");
        assertThat(r.get("COMPLETED_AT")).isNotNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_status_log WHERE sub_order_no = ? AND status = 'COMPLETED'",
                Integer.class, so)).as("经状态机，留了流水").isEqualTo(1);

        assertThat(settlements.attachCollection(new PaidCollection(p1, "K2S", so, "TWD", 100, "LINEPAY"))).isFalse();
        String p2 = "PO" + UUID.randomUUID().toString().substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p2, "K2S", so, "TWD", 100, "LINEPAY"))).isTrue();
        assertThat(jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no = ?", String.class, p2))
                .isEqualTo("DUPLICATE");
        assertThat(jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no = ?", String.class, p1))
                .isNull();
    }

    @Test
    @DisplayName("★★ 取消后才到的收款：照记、记 LATE，订单仍是已取消")
    void lateAfterCancel() {
        String so = sale("CANCELLED");
        String p = "PO" + UUID.randomUUID().toString().substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p, "K2S", so, "TWD", 100, "LINEPAY"))).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no = ?", String.class, so))
                .isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT exception_reason FROM ord_payment WHERE pay_order_no = ?", String.class, p))
                .isEqualTo("LATE");
    }

    /** 门店散客零售单：合并支付单 + 一张门店订单，应付 100 TWD */
    private String sale(String status) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String g = "PG" + id, so = "SO" + id;
        String groupStatus = "CANCELLED".equals(status) ? "CANCELLED" : "WAIT_PAY";
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, status, currency, pay_amount,"
                + " goods_amount, admission_kind, customer_kind, caller, operation_no, client_order_no, identity_revision,"
                + " created_at, updated_at) VALUES (?, 'MAIN', 'K2E', 'K2S', ?, 'TWD', 100, 100, 'STORE_SALE', 'WALK_IN',"
                + " 'RETAIL', ?, ?, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", g, groupStatus, "OP" + id, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, status,"
                + " pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller, identity_revision,"
                + " order_channel, created_at, updated_at) VALUES (?, ?, 'MAIN', 'K2E', 'K2S', ?, 100, 100, 0,"
                + " 'STORE_SALE', 'WALK_IN', 'RETAIL', NULL, 'STORE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", so, g, status);
        return so;
    }
}
