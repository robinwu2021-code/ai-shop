package ai.neargo.shop.trade.order.service.ship;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.transition.Operator;
import ai.neargo.shop.trade.order.support.MemoryStatusWriter;
import ai.neargo.shop.trade.order.transition.OrderTransitions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShipHandlerTest {

    static class FakeRead implements ShipmentReadStore {
        OrdSubOrder order;
        List<OrdItem> items = new ArrayList<>();
        boolean taken;

        public OrdSubOrder findOrder(String subOrderNo) {
            return order != null && order.getStoreOrderNo().equals(subOrderNo) ? order : null;
        }

        public List<OrdItem> itemsOf(String subOrderNo) {
            return items;
        }

        public boolean waybillTaken(String carrier, String waybillNo, String subOrderNo) {
            return taken;
        }
    }

    static class FakeWrite implements ShipmentWriteStore {
        List<OrdItem> bound;
        OrderDispatch voided;

        public void corrected(OrderDispatch old, Operator op, String reason) {
            voided = old;
        }

        public void saveExpress(OrdSubOrder order, String carrier, String waybill) {
            order.setExpressCompany(carrier);
            order.setExpressNo(waybill);
        }

        public void bindItems(List<OrdItem> items) {
            bound = items;
        }
    }

    private FakeRead read;
    private FakeWrite write;
    private ShipHandler handler;

    private OrdItem item(String sku) {
        OrdItem i = new OrdItem();
        i.setSkuNo(sku);
        i.setId("SK1".equals(sku) ? 1L : 2L);
        i.setQty(1);
        return i;
    }

    @BeforeEach
    void setUp() {
        read = new FakeRead();
        write = new FakeWrite();
        OrdSubOrder o = new OrdSubOrder();
        o.setStoreOrderNo("ORD1");
        o.setStatus(OrdSubOrder.WAIT_FULFILL);
        o.setStoreNo("ST-A");
        read.order = o;
        MemoryStatusWriter status = new MemoryStatusWriter();
        status.track(o);
        read.items = new ArrayList<>(List.of(item("SK1"), item("SK2")));
        handler = new ShipHandler(read, write, new OrderTransitions(status.writer()), () -> "SH1");
    }

    @Test
    @DisplayName("整单发货：绑定行、订单置 FULFILLING")
    void shipsWholeOrder() {
        String no = handler.ship("ORD1", "STO", "  773445089430765 ", null, Operator.merchant("M1"));
        assertThat(no).isEqualTo("SH1");
        assertThat(read.order.getExpressCompany()).isEqualTo("STO");
        assertThat(read.order.getExpressNo()).isEqualTo("773445089430765");  // 已清洗去空格
        assertThat(write.bound).hasSize(2);
        assertThat(write.bound).allMatch(i -> "SH1".equals(i.getShipmentNo()));
        assertThat(read.order.getStatus()).isEqualTo(OrdSubOrder.FULFILLING);
    }

    @Test
    @DisplayName("格式错：拒，不写任何行")
    void rejectsBadFormat() {
        assertThatThrownBy(() -> handler.ship("ORD1", "STO", "123", null, Operator.merchant("M1")))
                .isInstanceOf(BizException.class);
        assertThat(write.bound).isNull();
    }

    @Test
    @DisplayName("重号（别单占用）：拒")
    void rejectsDuplicateOtherOrder() {
        read.taken = true;
        assertThatThrownBy(() -> handler.ship("ORD1", "STO", "773445089430765", null, Operator.merchant("M1")))
                .isInstanceOf(BizException.class);
        assertThat(write.bound).isNull();
    }

    @Test
    @DisplayName("同单重复填同号：幂等返回原发货单，不新建")
    void idempotentSameOrderSameWaybill() {
        shipped("SH1");
        String no = handler.ship("ORD1", "STO", "773445089430765", null, Operator.merchant("M1"));
        assertThat(no).isEqualTo("SH1");
        assertThat(write.bound).isNull();
    }

    @Test
    @DisplayName("无可发货行（全已发）：拒")
    void rejectsWhenNothingToShip() {
        read.items.forEach(i -> i.setShipmentNo("SH0"));   // 已归属，但订单上没有单号：对不上当前发货
        assertThatThrownBy(() -> handler.ship("ORD1", "STO", "773445089430765", null, Operator.merchant("M1")))
                .isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("改单号：旧的那次作废，行换到新的发货编号")
    void correctionVoidsOldDispatch() {
        shipped("SH0");
        String no = handler.ship("ORD1", "STO", "773445089430766", null, Operator.merchant("M1"));
        assertThat(no).isEqualTo("SH1");
        assertThat(write.voided.shipmentNo()).isEqualTo("SH0");
        assertThat(write.voided.waybillNo()).isEqualTo("773445089430765");
        assertThat(write.bound).hasSize(2).allMatch(i -> "SH1".equals(i.getShipmentNo()));
        assertThat(read.order.getExpressNo()).isEqualTo("773445089430766");
    }

    @Test
    @DisplayName("重试时订单多了没发的行：拒，不能当成已发")
    void replayWithNewRowIsRejected() {
        shipped("SH1");
        read.items.add(item("SK3"));
        assertThatThrownBy(() -> handler.ship("ORD1", "STO", "773445089430765", null, Operator.merchant("M1")))
                .isInstanceOf(BizException.class);
    }

    /** 部分退款之后：退完的行不发，剩一件的只记发一件 */
    @Test
    void shipsOnlyWhatWasNotRefunded() {
        OrdItem partly = read.items.getFirst();
        partly.setQty(3);
        partly.setRefundedQty(1);
        OrdItem gone = read.items.getLast();
        gone.setRefundedQty(1);

        handler.ship("ORD1", "STO", "773445089430765", List.of(1L), Operator.merchant("M1"));

        assertThat(write.bound).containsExactly(partly);
        assertThat(partly.getShippedQty()).isEqualTo(2);
        assertThat(gone.getShipmentNo()).isNull();
        // 同一个单号再点一次：退完的行没有发货归属是正常的，不当成漏发
        assertThat(handler.ship("ORD1", "STO", "773445089430765", null, Operator.merchant("M1"))).isEqualTo("SH1");
    }

    @Test
    void nothingLeftToShipIsRefused() {
        read.items.forEach(i -> i.setRefundedQty(1));
        assertThatThrownBy(() -> handler.ship("ORD1", "STO", "773445089430765", null, Operator.merchant("M1")))
                .isInstanceOf(BizException.class);
        assertThat(write.bound).isNull();
    }

    /** 发出去之后才退的，改单号时发了几件不变 */
    @Test
    void correctionKeepsHowManyWereShipped() {
        shipped("SH0");
        read.items.forEach(i -> i.setShippedQty(1));
        read.items.getFirst().setRefundedQty(1);

        handler.ship("ORD1", "STO", "773445089430766", null, Operator.merchant("M1"));

        assertThat(write.bound).hasSize(2).allMatch(i -> i.getShippedQty() == 1);
    }

    private void shipped(String shipmentNo) {
        read.items.forEach(i -> i.setShipmentNo(shipmentNo));
        read.order.setStatus(OrdSubOrder.FULFILLING);
        read.order.setExpressCompany("STO");
        read.order.setExpressNo("773445089430765");
    }
}
