package ai.neargo.shop.printing.center.source;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class BusinessPrintSourceRegistryTest {
    PrintSourceFactsPort source(String type,String... scenes) {
        var p=mock(PrintSourceFactsPort.class); when(p.sourceTypes()).thenReturn(Set.of(type)); when(p.scenes()).thenReturn(Set.of(scenes)); return p;
    }
    @Test void recoverySelectsRegisteredSourcesForTheExactScene() {
        // 子单来源出支付小票、柜台收银小票、拣货单、配送交接单（G1、G3）
        var registry=new PrintSourceRegistry(List.of(source("SUB_ORDER","ORDER_PAID","CASHIER_RECEIPT","PICKING","DELIVERY_HANDOVER"),
                source("REFUND","REFUND_RECEIPT"),source("RECHARGE","RECHARGE_RECEIPT")));
        assertEquals(Set.of("REFUND"),registry.sourceTypesForScene("REFUND_RECEIPT"));
        assertEquals(Set.of("RECHARGE"),registry.sourceTypesForScene("RECHARGE_RECEIPT"));
        assertEquals(Set.of("SUB_ORDER"),registry.sourceTypesForScene("ORDER_PAID"));
        assertFalse(registry.supports("REFUND","RECHARGE_RECEIPT"));
        assertFalse(registry.supports("POS_SETTLEMENT","CASHIER_RECEIPT"));
        assertEquals(Set.of("SUB_ORDER"),registry.sourceTypesForScene("CASHIER_RECEIPT"));
        assertEquals(Set.of("SUB_ORDER"),registry.sourceTypesForScene("PICKING"));
        assertEquals(Set.of(),registry.sourceTypesForScene("HANDOVER"));
        assertThrows(IllegalStateException.class,()->new PrintSourceRegistry(List.of(source("REFUND","REFUND_RECEIPT"),source("REFUND","OTHER"))));
    }
}
