package ai.neargo.shop.scenario;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.support.OrderReceiptFixture;
import ai.neargo.shop.trade.order.command.OrderActor;
import ai.neargo.shop.trade.order.service.OrderReceiptService;
import ai.neargo.shop.trade.order.service.OrderShippingService;
import ai.neargo.shop.trade.order.service.receipt.OrderReceiptCompleter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Receipt eligibility rejects inconsistent persisted history before any package or completion write. */
@SpringBootTest
@ActiveProfiles("test")
class OrderReceiptFactsFlowTest {
    private static final String BUYER = "RC-FACT-BUYER";
    @Autowired private JdbcTemplate jdbc;
    @Autowired private OrderShippingService shipping;
    @Autowired private OrderReceiptService receipts;
    @Autowired private OrderReceiptCompleter auto;

    @Test
    void unpaidParentCannotCompleteEvenWhenChildLooksDispatched() {
        String sub = OrderReceiptFixture.seed(jdbc, BUYER);
        OrderReceiptFixture.ship(shipping, sub);
        jdbc.update("UPDATE ord_pay_group SET status='WAIT_PAY' WHERE pay_group_no=?", "O-" + sub);
        assertThatThrownBy(() -> receipts.confirmCurrent(sub, OrderActor.buyer(BUYER)))
                .isInstanceOf(BizException.class);
        assertThat(status(sub)).isEqualTo("FULFILLING");
    }

    @Test
    void closedParentCannotAutoCompleteFromStaleDispatchFacts() {
        String sub = OrderReceiptFixture.seed(jdbc, BUYER);
        OrderReceiptFixture.ship(shipping, sub);
        long now = System.currentTimeMillis();
        OrderReceiptFixture.due(jdbc, sub, now - 20L * 86_400_000L);
        jdbc.update("UPDATE ord_pay_group SET status='CLOSED' WHERE pay_group_no=?", "O-" + sub);
        assertThat(auto.completeAuto(sub, now, 15, 7)).isFalse();
        assertThat(status(sub)).isEqualTo("FULFILLING");
    }

    private String status(String no) {
        return jdbc.queryForObject("SELECT status FROM ord_store_order WHERE store_order_no=?", String.class, no);
    }
}
