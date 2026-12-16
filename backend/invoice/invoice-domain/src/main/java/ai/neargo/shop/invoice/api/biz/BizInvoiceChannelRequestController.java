package ai.neargo.shop.invoice.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.RequestView;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.SubmitRequestCommand;
import ai.neargo.shop.invoice.service.InvoiceChannelRequestService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 发票开通代办（台湾发票 P1 S14）：店长在 App 请平台代办，门店取当前门店。 */
@Profile("api")
@Validated
@RestController
public class BizInvoiceChannelRequestController {
    private final InvoiceChannelRequestService requests;

    public BizInvoiceChannelRequestController(InvoiceChannelRequestService requests) {
        this.requests = requests;
    }

    /** 提交代办；本主体同一厂商已有未完成的单（不论哪家店送的）时 {@code CONFLICT / CHANNEL_REQUEST_OPEN}（S9）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-requests")
    public RequestView submit(@Valid @RequestBody SubmitRequestCommand command) {
        return requests.submit(BizInvoiceScope.current(), command);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @GetMapping("/biz/invoice-channel-requests")
    public List<RequestView> mine() {
        return requests.mine(BizInvoiceScope.current());
    }

    /** 撤销还没被运营认领的单。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-requests/{requestNo}/cancellation")
    public RequestView cancel(@PathVariable @Size(max = 32) String requestNo) {
        return requests.cancel(BizInvoiceScope.current(), requestNo);
    }
}
