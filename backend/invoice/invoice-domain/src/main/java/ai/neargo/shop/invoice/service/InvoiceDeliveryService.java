package ai.neargo.shop.invoice.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.time.LocalDateTime;

public interface InvoiceDeliveryService {
    record Delivery(String deliveryNo, String exportNo, String parentDeliveryNo, String applicationNo,
            Integer applicationRevisionNo, String recipientMask, String status, String providerMessageId,
            String reason, String actorNo, String failureCode, LocalDateTime createdAt, LocalDateTime startedAt,
            LocalDateTime finishedAt, LocalDateTime openedAt, String documentType) {}
    PageData<Delivery> list(Scope scope, String invoiceNo, int page, int size);
    /** 同 {@link #list}，但调用方已确认这张票在本店范围内（如生命周期时间线翻页），不再逐页查发票。 */
    PageData<Delivery> listOfCheckedInvoice(Scope scope, String invoiceNo, int page, int size);
    Delivery enqueue(Scope scope, String invoiceNo, String exportNo, String email, String reason, String key);
    Delivery resend(Scope scope, String invoiceNo, String deliveryNo, String reason, boolean acknowledgeUnknown, String key);
    void challenge(String token, String ip);
    String download(String token, String code, String ip);
    void dispatchDue();
}
