package ai.neargo.shop.invoice.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.AccountView;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.ActivateCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.CredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsCreateAccountCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsCredentialsCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.OpsRequestQuery;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.RejectCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelRequestDtos.RequestView;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileReq;
import ai.neargo.shop.invoice.service.InvoiceChannelRequestService;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运营端开票通道：在已启用账户之间切换，以及发票开通代办（台湾发票 P1 S14）——
 * 代办队列、认领、驳回、代建账户、代录凭据、营业人账户与路由。规则与商家端同一套，运营只是替商家点。
 */
@Profile("ops")
@Validated
@RestController
public class OpsInvoiceChannelController {
    private final InvoiceChannelService channels;
    private final InvoiceChannelRequestService requests;
    private final InvoiceSetupService setup;

    public OpsInvoiceChannelController(InvoiceChannelService channels, InvoiceChannelRequestService requests,
            InvoiceSetupService setup) {
        this.channels = channels;
        this.requests = requests;
        this.setup = setup;
    }

    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_VERIFY + "')")
    @PostMapping("/ops/invoice-channel-routes/activations")
    public RouteView activate(@Valid @RequestBody ActivateCommand command) {
        var scope = scope(command.entityNo());
        var route = channels.activate(scope, command);
        complete(scope, command.accountNo());
        return route;
    }

    /** 代办队列：未完成的排前面。 */
    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_READ + "')")
    @GetMapping("/ops/invoice-channel-requests")
    public PageData<RequestView> requests(@Valid @ModelAttribute OpsRequestQuery query) {
        return requests.list(SecurityUtils.requireUser().tenantNo(), OpsEntityScope.current(), query);
    }

    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_VERIFY + "')")
    @PostMapping("/ops/invoice-channel-requests/{requestNo}/claims")
    public RequestView claim(@PathVariable @Size(max = 32) String requestNo) {
        return requests.claim(requestScope(requestNo), requestNo);
    }

    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_VERIFY + "')")
    @PostMapping("/ops/invoice-channel-requests/{requestNo}/rejection")
    public RequestView reject(@PathVariable @Size(max = 32) String requestNo, @Valid @RequestBody RejectCommand command) {
        return requests.reject(requestScope(requestNo), requestNo, command.merchantReason());
    }

    /**
     * 代建账户：复用商家端第一步。营业人还没有发票设定时先按主体资料建一份（统编、名称取自主体，厂商跟随默认），
     * 带 requestNo 时把账户挂到代办单上。
     *
     * <p>带 requestNo 时先校验代办单再建账户（评审 CR-04 / CR-05）：厂商必须与代办单一致，否则单上显示的厂商与实际挂的账户不同；
     * 代办单必须还没结束（SUBMITTED / PROCESSING），否则建好的账户挂不上、残留一个 PENDING 账户。
     * 校验与挂账户之间商家仍可能撤回，那时挂账户照常报状态不对；同主体同厂商建账户是幂等的，残留的账户下次会被复用。
     */
    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_VERIFY + "')")
    @PostMapping("/ops/invoice-channel-accounts")
    public AccountView createAccount(@Valid @RequestBody OpsCreateAccountCommand command) {
        var scope = scope(command.entityNo());
        if (command.requestNo() != null && !command.requestNo().isBlank()) {
            var r = requests.find(scope.tenantNo(), command.requestNo())
                    .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_NOT_FOUND));
            if (!r.entityNo().equals(command.entityNo())) throw BizException.of(ErrorCode.INVOICE_NOT_FOUND);
            if (!r.channelCode().equals(command.channelCode()))
                throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", "REQUEST_CHANNEL_MISMATCH",
                        "requestChannel", r.channelCode()));
            if (!InvoiceChannelRequestDtos.SUBMITTED.equals(r.status())
                    && !InvoiceChannelRequestDtos.PROCESSING.equals(r.status()))
                throw BizException.of(ErrorCode.INVOICE_STATE_INVALID);
        }
        String regime = command.regimeCode() == null || command.regimeCode().isBlank() ? "TW_EGUI" : command.regimeCode();
        if (setup.profile(scope).isEmpty())
            setup.saveProfile(scope, new RegimeProfileReq(regime, null, null, null, null, null, null, null, null,
                    null, null, null));
        var account = channels.createAccount(scope, new CreateAccountCommand(regime, command.channelCode(),
                command.accountCode()));
        if (command.requestNo() != null && !command.requestNo().isBlank())
            requests.attachAccount(scope, command.requestNo(), account.accountNo());
        return account;
    }

    /**
     * 代录凭据：复用商家端第二步，核验通过即启用并设为使用中；挂着这个账户的代办随之完成。
     * 只认 {@code finance:invoice:credential}：凭据能以商家名义开票，比核验、领号更重，单独授权。
     */
    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_CREDENTIAL + "')")
    @PostMapping("/ops/invoice-channel-accounts/{accountNo}/credentials")
    public RouteView submitCredentials(@PathVariable @Size(max = 64) String accountNo,
            @Valid @RequestBody OpsCredentialsCommand command) {
        var scope = scope(command.entityNo());
        var route = channels.submitCredentials(scope, accountNo, new CredentialsCommand(command.user(),
                command.password(), command.qrAesKeyHex(), command.rangeNo(), command.expectedRouteVersion()));
        // 只核验没设为使用中（S1）时代办不算完成
        if (accountNo.equals(route.activeAccountNo())) complete(scope, accountNo);
        return route;
    }

    /** 营业人在本环境的账户与使用中的路由。 */
    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_READ + "')")
    @GetMapping("/ops/invoice-channel-accounts")
    public OpsChannelAccounts accounts(@RequestParam @NotBlank @Size(max = 64) String entityNo) {
        var scope = scope(entityNo);
        return new OpsChannelAccounts(channels.accounts(scope), channels.routes(scope));
    }

    public record OpsChannelAccounts(List<AccountView> accounts, List<RouteView> routes) {}

    private void complete(Scope scope, String accountNo) {
        channels.accounts(scope).stream().filter(a -> a.accountNo().equals(accountNo)).findFirst()
                .ifPresent(a -> requests.completeForAccount(scope, accountNo, a.channelCode()));
    }

    /** 代办单所属主体在运营的数据范围内才放行；范围外与不存在一样回 not found。 */
    private Scope requestScope(String requestNo) {
        var r = requests.find(SecurityUtils.requireUser().tenantNo(), requestNo)
                .orElseThrow(() -> BizException.of(ErrorCode.INVOICE_NOT_FOUND));
        return scope(r.entityNo());
    }

    private static Scope scope(String entityNo) {
        if (!OpsEntityScope.allows(OpsEntityScope.current(), entityNo)) {
            throw BizException.of(ErrorCode.INVOICE_NOT_FOUND);
        }
        var user = SecurityUtils.requireUser();
        return new Scope(user.tenantNo(), entityNo, "*", user.userNo());
    }
}
