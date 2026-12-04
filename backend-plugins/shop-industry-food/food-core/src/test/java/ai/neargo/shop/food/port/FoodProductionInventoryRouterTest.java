package ai.neargo.shop.food.port;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 餐饮自带库存账退役后，出品扣料只走库存服务；没有库存实现就报不可用。 */
class FoodProductionInventoryRouterTest {
    private final InventoryProductionPort.Command command=new InventoryProductionPort.Command(
            "E","S","EVENT","PRODUCTION",Instant.parse("2026-10-29T00:00:00Z"),List.of());
    @Test void withoutInventoryServiceProductionIsUnavailable() {
        var router=new FoodProductionInventoryRouter(()->null);
        assertThatThrownBy(()->router.consume(command)).isInstanceOf(BizException.class);
        assertThatThrownBy(()->router.query(command)).isInstanceOf(BizException.class);
    }
    @Test void consumeAndQueryGoToInventoryService() {
        var inventory=mock(InventoryProductionPort.class);
        var unknown=new InventoryProductionPort.Receipt("EVENT","hash","UNKNOWN",null,List.of(),null,null);
        when(inventory.query(command)).thenReturn(unknown);
        var router=new FoodProductionInventoryRouter(()->inventory);
        assertThat(router.query(command)).isSameAs(unknown);
        router.consume(command);verify(inventory).consume(command);
    }
    @Test void reversalsWithAndWithoutDispositionPassThroughToInventoryService() {
        // 库存服务 d9cb8d9f0 起按 LOSS 记报损、RESALE/不带照常回补。
        var inventory=mock(InventoryProductionPort.class);
        var router=new FoodProductionInventoryRouter(()->inventory);
        router.validateDisposition(command,null,null,"U");
        router.validateDisposition(command,"RESALE","UNUSED","U");
        router.validateDisposition(command,"LOSS","DAMAGED","U");
        var plain=new InventoryProductionPort.Reverse(command,"R","original");
        var loss=new InventoryProductionPort.Reverse(command,"R2","dropped","LOSS","DAMAGED","U");
        router.reverse(plain);router.reverse(loss);
        verify(inventory).reverse(plain);verify(inventory).reverse(loss);
    }
    @Test void lossNeedsReasonCodeAndOperatorAndUnknownDispositionsAreRejected() {
        var inventory=mock(InventoryProductionPort.class);
        var router=new FoodProductionInventoryRouter(()->inventory);
        assertThatThrownBy(()->router.validateDisposition(command,"LOSS",null,"U")).isInstanceOf(BizException.class);
        assertThatThrownBy(()->router.validateDisposition(command,"LOSS","DAMAGED",null)).isInstanceOf(BizException.class);
        assertThatThrownBy(()->router.validateDisposition(command,"BURN","X","U")).isInstanceOf(BizException.class);
        assertThatThrownBy(()->router.reverse(new InventoryProductionPort.Reverse(command,"R3","r","LOSS",null,"U")))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(inventory);
    }
}
