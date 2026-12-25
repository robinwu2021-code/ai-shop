package ai.neargo.shop.invoice.port;

import ai.neargo.shop.invoice.dto.InvoiceDtos.AllowanceVO;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceQuery;
import ai.neargo.shop.invoice.dto.InvoiceDtos.InvoiceVO;
import ai.neargo.shop.invoice.service.InvoiceService;
import ai.neargo.shop.invoice.service.InvoiceStoreSetupService;
import ai.neargo.shop.spi.invoice.InvoicePort;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** 行业开票入口的同进程实现；拆服务那天换成远程实现，行业侧不动。 */
@Component
public class InvoicePortImpl implements InvoicePort {

    private final InvoiceService invoices;
    private final InvoiceStoreSetupService stores;
    private final ai.neargo.shop.invoice.service.InvoiceTransmissionService transmissions;

    public InvoicePortImpl(InvoiceService invoices, InvoiceStoreSetupService stores,
            ai.neargo.shop.invoice.service.InvoiceTransmissionService transmissions) {
        this.invoices = invoices;
        this.stores = stores;
        this.transmissions = transmissions;
    }

    @Override
    public void uploadNow(Scope scope, String invoiceNo) {
        transmissions.transmitAfterAction(scope, invoiceNo, "AUTO_ISSUE");
    }

    @Override
    public InvoiceReceipt issue(Scope scope, String sourceType, String sourceNo, Buyer buyer) {
        return invoices.issue(scope, sourceType, sourceNo, buyer);
    }

    @Override
    public Optional<InvoiceReceipt> activeOf(Scope scope, String sourceType, String sourceNo) {
        return invoices.activeOf(scope, sourceType, sourceNo);
    }

    @Override
    public void rememberBuyer(Scope scope, String sourceType, String sourceNo, Buyer buyer) {
        invoices.rememberBuyer(scope, sourceType, sourceNo, buyer);
    }

    @Override
    public Optional<Buyer> rememberedBuyer(Scope scope, String sourceType, String sourceNo) {
        return invoices.rememberedBuyer(scope, sourceType, sourceNo);
    }

    @Override
    public Optional<InvoiceReceipt> issueIfAutomatic(Scope scope, String sourceType, String sourceNo) {
        return invoices.issueIfAutomatic(scope, sourceType, sourceNo);
    }

    @Override
    public StoreSettings storeSettings(Scope scope) {
        var vo = stores.settings(scope);
        return new StoreSettings(vo.defaultTaxType(), vo.invoiceTiming());
    }

    @Override
    public Optional<StoreItem> defaultStoreItem(Scope scope) {
        return stores.items(scope).stream().filter(item -> item.enabled()).findFirst()
                .map(item -> new StoreItem(item.storeItemNo(), item.name(), item.taxType(), true));
    }

    @Override
    public Optional<StoreItem> storeItem(Scope scope, String storeItemNo) {
        return Optional.ofNullable(stores.item(scope, storeItemNo))
                .map(i -> new StoreItem(i.storeItemNo(), i.name(), i.taxType(), i.enabled()));
    }

    @Override
    public RefundAdjustment adjustForRefund(Scope scope, String sourceType, String sourceNo, String refundNo,
            long refundMinor, long refundedThroughMinor, boolean full) {
        var done = refundAdjustment(scope, sourceType, sourceNo, refundNo, refundedThroughMinor);
        if (done.isPresent()) return done.get();
        var active = invoices.activeOf(scope, sourceType, sourceNo);
        if (active.isEmpty()) return RefundAdjustment.none();
        String invoiceNo = active.get().invoiceNo(), reason = RefundAdjustment.reason(refundNo);
        var invoice = invoices.get(scope, invoiceNo);
        // 作废只在：退完、本期、还没有折让（发票域的动作守卫已算好，含期别与已折让）
        if (full && allowed(invoice, "VOID")) {
            invoices.voidInvoice(scope, invoiceNo, reason);
            return new RefundAdjustment(RefundAdjustment.VOIDED, invoiceNo, null);
        }
        var after = invoices.allowance(scope, invoiceNo, refundMinor, reason);
        String allowanceNo = after.allowances().stream().filter(a -> reason.equals(a.reason())).map(AllowanceVO::allowanceNo)
                .findFirst().orElse(null);
        return new RefundAdjustment(RefundAdjustment.ALLOWANCE, invoiceNo, allowanceNo);
    }

    @Override
    public Optional<RefundAdjustment> refundAdjustment(Scope scope, String sourceType, String sourceNo,
            String refundNo, long refundedThroughMinor) {
        String reason = RefundAdjustment.reason(refundNo);
        var page = invoices.list(scope, new InvoiceQuery(null, null, sourceType, sourceNo, 1, 100));
        if (page.records().isEmpty()) return Optional.of(RefundAdjustment.none());
        for (var listed : page.records()) {
            if ("VOIDED".equals(listed.status()) && reason.equals(listed.voidReason())) {
                return Optional.of(new RefundAdjustment(RefundAdjustment.VOIDED, listed.invoiceNo(), null));
            }
            var allowance = invoices.get(scope, listed.invoiceNo()).allowances().stream()
                    .filter(a -> reason.equals(a.reason()) && !"VOIDED".equals(a.status())).findFirst();
            if (allowance.isPresent()) {
                return Optional.of(new RefundAdjustment(RefundAdjustment.ALLOWANCE, listed.invoiceNo(),
                        allowance.get().allowanceNo()));
            }
        }
        // 开票时已经退掉的，票里扣过了，再折让就扣了两次
        return invoices.activeOf(scope, sourceType, sourceNo)
                .filter(active -> refundedThroughMinor <= invoices.refundedBeforeIssue(scope, active.invoiceNo()))
                .map(active -> RefundAdjustment.none());
    }

    private static boolean allowed(InvoiceVO invoice, String action) {
        return invoice.actions() != null && invoice.actions().stream()
                .anyMatch(a -> action.equals(a.action()) && a.allowed());
    }
}
