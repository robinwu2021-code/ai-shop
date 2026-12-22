package ai.neargo.shop.trade.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.CreateCommand;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Line;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 行业门店订单端口（TDD-美业结账改走零售门店订单 S1、S9、R2）：会员号 / 买家 userNo 原样带给建单；取消委托门店订单的取消 */
class IndustryStoreOrderPortImplTest {

    private final StoreOrderService orders = mock(StoreOrderService.class);
    private final IndustryStoreOrderPortImpl port = new IndustryStoreOrderPortImpl(orders);

    private static StoreSaleView view(String status) {
        return new StoreSaleView("OS1", "BTSU-1", status, "TWD", 80000, 80000, 30000, null, List.of(), null, List.of(), "NORMAL", null);
    }

    @Test
    void createPassesMemberNoAndBuyerUserNo() {
        when(orders.create(any(), any())).thenReturn(view("AWAITING_PAYMENT"));
        var lines = List.of(new Line("BTSL-1", "SKU-CUT", "剪髮", 1, 80000));
        port.create(new CreateCommand("E1", "S1", "SYSTEM", "BEAUTY", "STORE_VERIFY", "BTSU-1", "BTSU-1", "TWD", lines, 0,
                null, "U-BUYER"));
        port.create(new CreateCommand("E1", "S1", "U1", "BEAUTY", "STORE_VERIFY", "BTSU-2", "BTSU-2", "TWD", lines, 0,
                "M-9", null));
        var cmd = ArgumentCaptor.forClass(StoreOrderService.CreateCmd.class);
        verify(orders, org.mockito.Mockito.times(2)).create(any(), cmd.capture());
        var h5 = cmd.getAllValues().get(0);
        assertThat(List.of(h5.source().caller(), h5.source().fulfillment(), h5.source().buyerUserNo()))
                .containsExactly("BEAUTY", "STORE_VERIFY", "U-BUYER");
        assertThat(h5.memberNo()).isNull();
        var counter = cmd.getAllValues().get(1);
        assertThat(counter.memberNo()).isEqualTo("M-9");
        assertThat(counter.source().buyerUserNo()).isNull();
    }

    /** 餐饮还用 10 参构造、独立部署还发 10 个字段：两者都等于没有买家 */
    @Test
    void foodCommandsWithoutBuyerStillWork() throws Exception {
        var food = new CreateCommand("E1", "S1", "U1", "FOOD", "DINE_IN", "FSET-1", "K1", "TWD",
                List.of(new Line("B1", null, "其他", 1, 100)), 0);
        assertThat(food.memberNo()).isNull();
        assertThat(food.buyerUserNo()).isNull();
        var wire = new ObjectMapper().readValue("""
                {"entityNo":"E1","storeNo":"S1","operatorNo":"U1","caller":"FOOD","fulfillment":"DINE_IN",
                 "clientOrderNo":"FSET-1","idempotencyKey":"K1","currency":"TWD",
                 "lines":[{"sourceBatchNo":"B1","skuNo":null,"name":"其他","quantity":1,"amountMinor":100}],
                 "discountMinor":0}""", CreateCommand.class);
        assertThat(wire).isEqualTo(food);
    }

    /** 部分退款后行业要能算净收 */
    @Test
    void getTellsHowMuchWasRefunded() {
        when(orders.get(any(), eq("OS1"))).thenReturn(view("PAID"));
        var seen = port.get("E1", "S1", "OS1");
        assertThat(List.of(seen.paidMinor(), seen.refundedMinor())).containsExactly(80000L, 30000L);
    }

    @Test
    void cancelDelegatesToStoreOrderCancel() {
        when(orders.cancelForIndustry(any(), eq("OS1"), eq("APPOINTMENT_CHANGED"))).thenReturn(view("CANCELLED"));
        var result = port.cancel("E1", "S1", "SYSTEM", "OS1", "APPOINTMENT_CHANGED");
        assertThat(List.of(result.storeOrderNo(), result.status())).containsExactly("OS1", "CANCELLED");
        var scope = ArgumentCaptor.forClass(StoreOrderService.Scope.class);
        verify(orders).cancelForIndustry(scope.capture(), eq("OS1"), eq("APPOINTMENT_CHANGED"));
        assertThat(scope.getValue()).isEqualTo(new StoreOrderService.Scope("E1", "S1", "SYSTEM", false, false));
    }
}
