package ai.neargo.shop.invoice.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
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

@Profile("api")
@Validated
@RestController
public class BizInvoiceChannelController {
    private final InvoiceChannelService channels;

    public BizInvoiceChannelController(InvoiceChannelService channels) {
        this.channels = channels;
    }

    /**
     * 直接开通第一步：建账户（{@code PENDING}，还不能开票）。不设申请与审核
     * （TDD-B端接口新分库10500修复 D3）；同一主体、税制、厂商再调一次回原账户。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-accounts")
    public AccountView createAccount(@Valid @RequestBody CreateAccountCommand command) {
        return channels.createAccount(BizInvoiceScope.current(), command);
    }

    /** 直接开通第二步：提交凭据，向厂商核验通过后启用并设为当前。返回当前路由。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-accounts/{accountNo}/credentials")
    public RouteView submitCredentials(@PathVariable @Size(max = 64) String accountNo,
            @Valid @RequestBody CredentialsCommand command) {
        return channels.submitCredentials(BizInvoiceScope.current(), accountNo, command);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @GetMapping("/biz/invoice-channel-accounts")
    public List<AccountView> accounts() {
        return channels.accounts(BizInvoiceScope.current());
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @GetMapping("/biz/invoice-channel-routes")
    public List<RouteView> routes() {
        return channels.routes(BizInvoiceScope.current());
    }
}
