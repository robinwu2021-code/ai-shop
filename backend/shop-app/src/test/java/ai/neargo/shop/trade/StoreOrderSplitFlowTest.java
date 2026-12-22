package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreOrderSplitService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderSplitService.Scope;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 餐饮点餐 M9 步骤 6：门店订单分帐 —— 分份、按份收款、付够才付清；一单一个已确认方案；收过钱的方案不能取消。 */
@SpringBootTest
@ActiveProfiles("test")
class StoreOrderSplitFlowTest {

    private static final Scope SCOPE = new Scope("SPE", "SPS", "U-CASHIER");

    @Autowired private StoreOrderSplitService splits;
    @Autowired private StoreOrderSettlementService settlements;
    @Autowired private JdbcTemplate jdbc;
    /** 活动事实查询用 MySQL 的 JSON_VALUE，H2 跑不了；这里没有活动，替身回 null */
    @MockitoBean private PosActivitySaleMapper posFacts;

    @Test
    @DisplayName("按人均分（台币整元）：余数给前几份；按份收款落在对应份额、记份额编号；收齐最后一份订单才付清")
    void byPersonPaysShareByShare() {
        String so = sale(1000);
        var plan = splits.create(SCOPE, new CreateCmd(so, "BY_PERSON", 3, null, "三人分开付"));
        assertThat(plan.shares()).extracting(s -> s.dueMinor()).containsExactly(400L, 300L, 300L);
        assertThat(plan.effectiveAmountMinor()).isEqualTo(1000);
        assertThat(splits.create(SCOPE, new CreateCmd(so, "BY_PERSON", 3, null, "重送"))).as("同样分法重送回同一方案")
                .extracting(p -> p.planNo()).isEqualTo(plan.planNo());
        assertCode(() -> splits.create(SCOPE, new CreateCmd(so, "BY_PERSON", 2, null, "改两人")), ErrorCode.CONFLICT);

        String second = plan.shares().get(1).shareNo();
        assertThat(splits.shareDue("SPE", "SPS", so, second)).isEqualTo(300);
        String p1 = pay(so, 300);
        assertThat(status(so)).isEqualTo("WAIT_PAY");
        var after = splits.current(SCOPE, so);
        assertThat(after.shares()).extracting(s -> s.status()).containsExactly("UNPAID", "PAID", "UNPAID");
        assertThat(jdbc.queryForObject("SELECT split_share_no FROM ord_payment WHERE pay_order_no = ?", String.class, p1))
                .isEqualTo(second);
        assertCode(() -> splits.shareDue("SPE", "SPS", so, second), ErrorCode.STORE_ORDER_STATE_INVALID);
        assertCode(() -> splits.cancel(SCOPE, plan.planNo(), "不分了"), ErrorCode.STORE_ORDER_STATE_INVALID);

        pay(so, 400);
        assertThat(status(so)).isEqualTo("WAIT_PAY");
        pay(so, 300);
        assertThat(status(so)).isEqualTo("COMPLETED");
        assertThat(splits.current(SCOPE, so).shares()).extracting(s -> s.status()).containsOnly("PAID");
    }

    @Test
    @DisplayName("按金额：合计必须等于剩余应付；已收过的部分不再分；没收钱的方案可取消，取消后能重分")
    void byAmountCoversTheRemainingDue() {
        String so = sale(1000);
        pay(so, 400);
        assertCode(() -> splits.create(SCOPE, new CreateCmd(so, "BY_AMOUNT", null, List.of(300L, 400L), "分两笔")),
                ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        var plan = splits.create(SCOPE, new CreateCmd(so, "BY_AMOUNT", null, List.of(200L, 400L), "分两笔"));
        assertThat(plan.originalAmountMinor()).isEqualTo(1000);
        assertThat(plan.effectiveAmountMinor()).isEqualTo(600);

        var cancelled = splits.cancel(SCOPE, plan.planNo(), "改分法");
        assertThat(cancelled.status()).isEqualTo("CANCELLED");
        assertThat(cancelled.shares()).extracting(s -> s.status()).containsOnly("CANCELLED");
        assertThat(splits.current(SCOPE, so)).isNull();
        assertThat(splits.cancel(SCOPE, plan.planNo(), "再取消").status()).as("已取消的原样回覆").isEqualTo("CANCELLED");

        var again = splits.create(SCOPE, new CreateCmd(so, "BY_PERSON", 2, null, "改成两人"));
        assertThat(again.planNo()).isNotEqualTo(plan.planNo());
        // 不等于任何一份剩余的金额按序号往下填，跨了两份就不记份额编号
        String p = pay(so, 400);
        assertThat(splits.current(SCOPE, so).shares()).extracting(s -> s.paidMinor()).containsExactly(300L, 100L);
        assertThat(jdbc.queryForObject("SELECT split_share_no FROM ord_payment WHERE pay_order_no = ?", String.class, p))
                .isNull();
    }

    @Test
    @DisplayName("别家门店看不到、分不了；已付清的单不能分")
    void scopeAndStateAreChecked() {
        String so = sale(1000);
        var other = new Scope("SPE", "OTHER", "U-CASHIER");
        assertCode(() -> splits.create(other, new CreateCmd(so, "BY_PERSON", 2, null, "x")), ErrorCode.NOT_FOUND);
        splits.create(SCOPE, new CreateCmd(so, "BY_PERSON", 2, null, "两人"));
        assertThat(splits.current(other, so)).isNull();
        pay(so, 1000);
        assertCode(() -> splits.create(SCOPE, new CreateCmd(sale(0), "BY_PERSON", 2, null, "x")),
                ErrorCode.STORE_ORDER_STATE_INVALID);
    }

    private String pay(String so, long minor) {
        String p = "PO" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assertThat(settlements.attachCollection(new PaidCollection(p, "SPS", so, "TWD", minor, "LINEPAY"))).isTrue();
        return p;
    }

    private String status(String so) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no = ?", String.class, so);
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    /** 门店散客零售单：合并支付单 + 一张门店订单 */
    private String sale(long amount) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String g = "PG" + id;
        String so = "SO" + id;
        jdbc.update("INSERT INTO ord_pay_group (pay_group_no, tenant_no, entity_no, store_no, status, currency, pay_amount,"
                + " goods_amount, admission_kind, customer_kind, caller, operation_no, client_order_no, identity_revision,"
                + " created_at, updated_at) VALUES (?, 'MAIN', 'SPE', 'SPS', 'WAIT_PAY', 'TWD', ?, ?, 'STORE_SALE', 'WALK_IN',"
                + " 'RETAIL', ?, ?, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", g, amount, amount, "OP" + id, "C" + id);
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, status,"
                + " pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller, identity_revision,"
                + " order_channel, created_at, updated_at) VALUES (?, ?, 'MAIN', 'SPE', 'SPS', 'WAIT_PAY', ?, ?, 0,"
                + " 'STORE_SALE', 'WALK_IN', 'RETAIL', NULL, 'STORE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                so, g, amount, amount);
        return so;
    }
}
