package ai.neargo.shop.trade.order.service.ship;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ai.neargo.shop.trade.order.service.receipt.OrderReceiptCompleter;
import ai.neargo.shop.trade.order.service.ship.impl.ShipmentSnapshotConvergerImpl;
import org.junit.jupiter.api.Test;

class ShipmentSnapshotConvergerImplTest {
    private final OrderReceiptCompleter receipts = mock(OrderReceiptCompleter.class);
    private final ShipmentSnapshotConvergerImpl converger = new ShipmentSnapshotConvergerImpl(receipts);

    @Test
    void datedSignatureIsHandedToReceipt() {
        converger.converge("SUB1", "SRC1", 0, "WB1", "DELIVERED", 2_000L, 1_000L, "kuaidi100");
        verify(receipts).completeSigned("SUB1", "SRC1", "WB1", 2_000L, 1_000L, "kuaidi100");
    }

    @Test
    void everythingElseLeavesTheOrderAlone() {
        converger.converge("SUB1", "SRC1", 0, "WB1", "IN_TRANSIT", 2_000L, 1_000L, "kuaidi100");
        converger.converge("SUB1", "SRC1", 0, "WB1", "DELIVERED", null, 1_000L, "wx");
        converger.converge("SUB1", "SRC1", 0, "WB1", "DELIVERED", 2_000L, null, "wx");
        converger.converge("SUB1", "SRC1", 1, "WB1", "DELIVERED", 2_000L, 1_000L, "wx");
        verifyNoInteractions(receipts);
    }
}
