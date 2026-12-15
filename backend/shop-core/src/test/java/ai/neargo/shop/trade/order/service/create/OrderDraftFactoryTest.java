package ai.neargo.shop.trade.order.service.create;

import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderDraftFactoryTest {

    @Test
    @DisplayName("从一组(一门店)建订单：主体/门店/状态/商品额，行带供货门店与支付单归属")
    void buildsOrderAndItems() {
        OrderGroup group = new OrderGroup("M0001", "ST-A", List.of(
                new CartLine("SK1", 2, 4980L, "M0001", "ST-A"),
                new CartLine("SK2", 1, 5800L, "M0001", "ST-A")));

        OrderDraft draft = OrderDraftFactory.build("PAY1", "U1", "ORD1", group);

        OrdSubOrder o = draft.order();
        assertThat(o.getStoreOrderNo()).isEqualTo("ORD1");
        assertThat(o.getPayGroupNo()).isEqualTo("PAY1");
        assertThat(o.getUserNo()).isEqualTo("U1");
        assertThat(o.getEntityNo()).isEqualTo("M0001");
        assertThat(o.getStoreNo()).isEqualTo("ST-A");
        assertThat(o.getStatus()).isEqualTo(OrdSubOrder.WAIT_PAY);
        assertThat(o.getGoodsAmount()).isEqualTo(4980L * 2 + 5800L);
        assertThat(o.getPayAmount()).isEqualTo(4980L * 2 + 5800L);

        assertThat(draft.items()).hasSize(2);
        OrdItem first = draft.items().get(0);
        assertThat(first.getStoreOrderNo()).isEqualTo("ORD1");
        assertThat(first.getPayGroupNo()).isEqualTo("PAY1");
        assertThat(first.getSkuNo()).isEqualTo("SK1");
        assertThat(first.getAmount()).isEqualTo(9960L);
        assertThat(first.getSupplyStoreNo()).isEqualTo("ST-A");
        assertThat(first.getShippedQty()).isZero();
    }
}
