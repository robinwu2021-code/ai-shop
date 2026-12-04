package ai.neargo.shop.food.port;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.inventory.InventoryProductionPort;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 餐饮自带库存账退役后，出品扣料只走库存服务；没有库存实现就报不可用，带处置的冲回不接受。 */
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
    @Test void plainReversalPassesThroughAndDispositionsAreRejected() {
        var inventory=mock(InventoryProductionPort.class);
        var router=new FoodProductionInventoryRouter(()->inventory);
        router.validateDisposition(command,null,null,"U");
        assertThatThrownBy(()->router.validateDisposition(command,"LOSS","DAMAGED","U")).isInstanceOf(BizException.class);
        var reverse=new InventoryProductionPort.Reverse(command,"R","original");
        router.reverse(reverse);verify(inventory).reverse(reverse);
        assertThatThrownBy(()->router.reverse(new InventoryProductionPort.Reverse(command,"R2","reason","RESALE","UNUSED","U")))
                .isInstanceOf(BizException.class);
        verifyNoMoreInteractions(inventory);
    }
}
