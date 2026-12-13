package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.trade.dto.MerchantOrderFullVO;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Only for an already authorized STORE_SALE. Its lifecycle is recorded in the trade journal. */
@Component
public class StoreSaleDetail {
    private final OfflinePaymentMapper journal;
    private final ObjectProvider<InvoicePort> invoices;

    public StoreSaleDetail(OfflinePaymentMapper journal, ObjectProvider<InvoicePort> invoices) {
        this.journal = journal;
        this.invoices = invoices;
    }

    public List<MerchantOrderFullVO.Operation> operations(OrdSubOrder sub) {
        var result = new ArrayList<MerchantOrderFullVO.Operation>();
        if (sub.getCreatedAt() != null) {
            result.add(new MerchantOrderFullVO.Operation(sub.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                    "CREATED", null, "WAIT_PAY", "建立訂單", null, null));
        }
        for (var line : journal.storeSaleEvents(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), sub.getSubOrderNo())) {
            boolean refund = "REFUND".equals(line.purpose()) || line.amountMinor() < 0;
            result.add(new MerchantOrderFullVO.Operation(line.atTime().toInstant(ZoneOffset.UTC).toEpochMilli(),
                    refund ? "REFUND_SUCCEEDED" : "PAYMENT_SUCCEEDED", null, null, refund ? "退款成功" : "收款成功",
                    null, line.actor()));
        }
        return List.copyOf(result);
    }

    public MerchantOrderFullVO.Invoice invoice(OrdSubOrder sub) {
        var port = invoices.getIfAvailable();
        if (port == null) return null;
        var scope = new InvoicePort.Scope(sub.getTenantNo(), sub.getEntityNo(), sub.getStoreNo(), null);
        return port.activeOf(scope, "SUB_ORDER", sub.getSubOrderNo())
                .map(i -> new MerchantOrderFullVO.Invoice(null, i.status(), null, null,
                        i.fiscalNumber() == null ? i.invoiceNo() : i.fiscalNumber(), null, i.totalMinor()))
                .orElse(null);
    }
}
