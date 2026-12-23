package ai.neargo.shop.trade.order.aftersale;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.refund.model.RefundLine;
import ai.neargo.shop.trade.order.refund.service.BasicRefundPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 台币一件一件地退：每次都是整元，全部退完一元不差（TDD-售后退款走统一退款单 §2.5） */
class AfterSaleWholeDollarTest {

    private final OrdSubOrder order = new OrdSubOrder();
    private final OrdItem item = new OrdItem();

    @Test
    void taiwanDollarRefundsAreWholeAndAddUpToThePayment() {
        facts("TWD");
        assertThat(List.of(refundOne(), refundOne(), refundOne())).containsExactly(3300L, 3300L, 3400L + 6000L);
        assertThat(order.getRefundedMinor()).isEqualTo(16000);
    }

    @Test
    void otherCurrenciesKeepTheirCents() {
        facts("CNY");
        assertThat(List.of(refundOne(), refundOne(), refundOne())).containsExactly(3333L, 3333L, 3334L + 6000L);
    }

    /** 三件共 100 元，运费 60 元 */
    private void facts(String currency) {
        order.setStoreOrderNo("SO1");
        order.setStatus(OrdSubOrder.WAIT_FULFILL);
        order.setCurrency(currency);
        order.setPayAmount(16000L);
        order.setFreightAmount(6000L);
        order.setRefundedMinor(0L);
        item.setId(7L);
        item.setQty(3);
        item.setShippedQty(0);
        item.setPaidShareMinor(10000L);
        item.setRefundedQty(0);
        item.setRefundedMinor(0L);
    }

    private long refundOne() {
        long step = CashStepsFixture.taiwan().of(order.getCurrency());
        var plan = BasicRefundPolicy.select(order, List.of(item), List.of(new RefundLine(7, 1, 0)), null, step);
        long cash = BasicRefundPolicy.payable(order, List.of(item), plan, step);
        item.setRefundedQty(item.getRefundedQty() + 1);
        item.setRefundedMinor(item.getRefundedMinor() + plan.goodsMinor());
        order.setRefundedMinor(order.getRefundedMinor() + cash);
        return cash;
    }
}
