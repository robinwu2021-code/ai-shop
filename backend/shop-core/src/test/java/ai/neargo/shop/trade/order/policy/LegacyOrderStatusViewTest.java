package ai.neargo.shop.trade.order.policy;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.contract.ContractOrderStatus;
import ai.neargo.shop.trade.order.projection.OrderStatusProjector;
import ai.neargo.shop.trade.state.TradeStates;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.machine.payment.PaymentStatus;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 订单页完整方案 B1：同一状态的短值与旧值查询都认（S04），列表不认识的状态回 400（S10）。
 */
class LegacyOrderStatusViewTest {

    @BeforeAll
    static void tableInfo() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), OrdSubOrder.class);
    }

    private static String filter(String view) {
        var w = new LambdaQueryWrapper<OrdSubOrder>();
        LegacyOrderStatusView.applyMerchantFilter(w, view);
        return w.getTargetSql() + " " + w.getParamNameValuePairs().values();
    }

    @Test
    @DisplayName("S04：已付款待履约筛选同时查 TO_FULFILL 与 WAIT_FULFILL")
    void paidMatchesBothSpellings() {
        assertThat(LegacyOrderStatusView.toStored("PAID")).containsExactlyInAnyOrder("TO_FULFILL", "WAIT_FULFILL");
        assertThat(LegacyOrderStatusView.toStored("TO_FULFILL")).containsExactlyInAnyOrder("TO_FULFILL", "WAIT_FULFILL");
        assertThat(LegacyOrderStatusView.toStored("WAIT_PAY")).containsExactlyInAnyOrder("WAIT_PAY", "TO_PAY");
        assertThat(filter("PAID")).contains("TO_FULFILL").contains("WAIT_FULFILL");
    }

    @Test
    @DisplayName("S04：待当面收款按主单两种写法认；待付款排除它和积分待确认")
    void offlineAndPointsReadBothSpellings() {
        assertThat(filter("WAIT_OFFLINE_PAY")).contains("'TO_OFF_PAY','WAIT_OFFLINE_PAY'").doesNotContain("NOT IN");
        assertThat(filter("WAIT_PAY")).contains("NOT IN (select pay_group_no from ord_pay_group where status in ('TO_OFF_PAY','WAIT_OFFLINE_PAY'))")
                .contains("'POINTS_PENDING','TO_POINTS'");
        assertThat(filter("POINTS_PROCESSING")).contains("'POINTS_PENDING','TO_POINTS'");
    }

    @Test
    @DisplayName("S04：两种写法投影成同一个契约状态，进状态机也不报非法")
    void bothSpellingsProjectAndParse() {
        assertThat(LegacyOrderStatusView.toContract("TO_FULFILL")).isEqualTo(ContractOrderStatus.PAID);
        assertThat(LegacyOrderStatusView.toContract("WAIT_FULFILL")).isEqualTo(ContractOrderStatus.PAID);
        assertThat(LegacyOrderStatusView.toContract("TO_PAY")).isEqualTo(ContractOrderStatus.WAIT_PAY);
        assertThat(OrderStatusProjector.contract("TO_FULFILL", "PAID")).isEqualTo(ContractOrderStatus.PAID);
        assertThat(OrderStatusProjector.contract("WAIT_PAY", "TO_OFF_PAY")).isEqualTo(ContractOrderStatus.WAIT_OFFLINE_PAY);
        assertThat(OrderStatusProjector.contract("WAIT_PAY", "TO_POINTS")).isEqualTo(ContractOrderStatus.POINTS_PROCESSING);
        assertThat(OrderStatusProjector.aggregate("TO_OFF_PAY", java.util.List.of("WAIT_PAY"))).isEqualTo(ContractOrderStatus.WAIT_OFFLINE_PAY);
        assertThat(TradeStates.orderStatus("WAIT_FULFILL")).isEqualTo(OrderStatus.WAIT_FULFILL);
        assertThat(TradeStates.orderStatus("TO_FULFILL")).isEqualTo(OrderStatus.WAIT_FULFILL);
        assertThat(TradeStates.paymentStatus("WAIT_OFFLINE_PAY")).isEqualTo(PaymentStatus.WAIT_OFFLINE_PAY);
        assertThat(TradeStates.paymentStatus("POINTS_PENDING")).isEqualTo(PaymentStatus.POINTS_PENDING);
        // 主单状态为空（门店销售单详情等）不抛异常
        assertThat(OrderStatusProjector.contract("WAIT_FULFILL", null)).isEqualTo(ContractOrderStatus.PAID);
        assertThat(OrderStatusProjector.contract(null, null)).isEqualTo(ContractOrderStatus.WAIT_PAY);
    }

    @Test
    @DisplayName("S10：空状态不过滤")
    void blankIsNoFilter() {
        assertThat(filter(null)).doesNotContain("status");
        assertThat(filter(" ")).doesNotContain("status");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SHIPPED", "ARRIVED", "paid", "ALL"})
    @DisplayName("S10：不认识的状态回 400，不再当作不过滤")
    void unknownStatusIsBadRequest(String view) {
        assertThatThrownBy(() -> filter(view))
                .isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
                    assertThat(e.details()).containsEntry("reason", "ORDER_STATUS_UNKNOWN").containsEntry("status", view);
                });
    }
}
