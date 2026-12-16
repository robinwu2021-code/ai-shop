package ai.neargo.shop.invoice.api.biz;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCheckView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.SwitchCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.VerificationView;
import ai.neargo.shop.invoice.service.InvoiceChannelRequestService;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Profile("api")
@Validated
@RestController
public class BizInvoiceChannelController {
    private final InvoiceChannelService channels;
    private final InvoiceChannelRequestService requests;

    public BizInvoiceChannelController(InvoiceChannelService channels, InvoiceChannelRequestService requests) {
        this.channels = channels;
        this.requests = requests;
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

    /**
     * 直接开通第二步：提交凭据，向厂商核验通过后启用。带号段与路由版本时同时设为当前（原行为）；
     * 都不带时只核验、存凭据，之后用 {@link #activate} 设为当前（发票设置优化 S1）。返回当前路由。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-accounts/{accountNo}/credentials")
    public RouteView submitCredentials(@PathVariable @Size(max = 64) String accountNo,
            @Valid @RequestBody CredentialsCommand command) {
        var scope = BizInvoiceScope.current();
        var route = channels.submitCredentials(scope, accountNo, command);
        completeIfCurrent(route, accountNo);
        return route;
    }

    /** 单个账户测试连线（S4）：用已存凭据向厂商核验，不改凭据与路由。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-accounts/{accountNo}/verification")
    public VerificationView verify(@PathVariable @Size(max = 64) String accountNo) {
        return channels.verify(BizInvoiceScope.current(), accountNo);
    }

    /** 设为使用中（S1 开通第四步、S5 切换）。从别的账户切过来时有上传积压或门店缺号段会被拒。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @PostMapping("/biz/invoice-channel-routes/activations")
    public RouteView activate(@Valid @RequestBody SwitchCommand command) {
        var route = channels.activate(BizInvoiceScope.current(), command);
        completeIfCurrent(route, command.accountNo());
        return route;
    }

    /** 切换预检（S5）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_SETUP + "')")
    @GetMapping("/biz/invoice-channel-routes/activations/check")
    public SwitchCheckView switchCheck(@RequestParam @NotBlank @Size(max = 64) String accountNo) {
        return channels.switchCheck(BizInvoiceScope.current(), accountNo);
    }

    /** 店员可看（S8）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoice-channel-accounts")
    public List<AccountView> accounts() {
        return channels.accounts(BizInvoiceScope.current());
    }

    /** 店员可看（S8）。 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.INVOICE_READ + "')")
    @GetMapping("/biz/invoice-channel-routes")
    public List<RouteView> routes() {
        return channels.routes(BizInvoiceScope.current());
    }

    /** 商家自己开通（这个账户成了使用中）：同厂商还挂着的代办一并完成（台湾发票 P1 S14）。只核验没切换的不算。 */
    private void completeIfCurrent(RouteView route, String accountNo) {
        if (!accountNo.equals(route.activeAccountNo())) return;
        var scope = BizInvoiceScope.current();
        channels.accounts(scope).stream().filter(a -> a.accountNo().equals(accountNo)).findFirst()
                .ifPresent(a -> requests.completeForAccount(scope, accountNo, a.channelCode()));
    }
}
