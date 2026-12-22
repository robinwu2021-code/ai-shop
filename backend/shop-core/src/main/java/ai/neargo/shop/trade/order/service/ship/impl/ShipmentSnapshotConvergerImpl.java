package ai.neargo.shop.trade.order.service.ship.impl;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.trade.order.service.receipt.OrderReceiptCompleter;
import ai.neargo.shop.trade.order.service.ship.ShipmentSnapshotConverger;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShipmentSnapshotConvergerImpl implements ShipmentSnapshotConverger {
    private final OrderReceiptCompleter receipts;

    public ShipmentSnapshotConvergerImpl(OrderReceiptCompleter receipts) {
        this.receipts = receipts;
    }

    @Override
    @Transactional(transactionManager = ModuleDataSources.TRADE_TX_MANAGER, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED)
    public void converge(String subOrderNo, String shipmentNo, long version, String waybillNo, String status,
                         Long signedNodeAt, Long firstTraceAt, String source) {
        if (version == 0 && "DELIVERED".equals(status) && signedNodeAt != null && firstTraceAt != null) {
            receipts.completeSigned(subOrderNo, shipmentNo, waybillNo, signedNodeAt, firstTraceAt, source);
        }
    }
}
