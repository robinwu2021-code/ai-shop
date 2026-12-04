package ai.neargo.shop.invoice.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.ActivateCommand;
import ai.neargo.shop.invoice.dto.InvoiceChannelDtos.RouteView;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@Profile("ops")
@Validated
@RestController
public class OpsInvoiceChannelController {
    private final InvoiceChannelService channels;

    public OpsInvoiceChannelController(InvoiceChannelService channels) {
        this.channels = channels;
    }

    @PreAuthorize("@perm.can('" + Perms.FINANCE_INVOICE_VERIFY + "')")
    @PostMapping("/ops/invoice-channel-routes/activations")
    public RouteView activate(@Valid @RequestBody ActivateCommand command) {
        return channels.activate(scope(command.entityNo()), command);
    }

    private static Scope scope(String entityNo) {
        if (!OpsEntityScope.allows(OpsEntityScope.current(), entityNo)) {
            throw BizException.of(ErrorCode.INVOICE_NOT_FOUND);
        }
        var user = SecurityUtils.requireUser();
        return new Scope(user.tenantNo(), entityNo, "*", user.userNo());
    }
}
