package ai.neargo.shop.portal.ops;

import jakarta.validation.constraints.Size;
import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintAgentDtos.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintExportDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintMonitorDtos.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;
import ai.neargo.shop.print.api.dto.PrintSimulationDtos.*;
import ai.neargo.shop.print.api.PrintActorResolver;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@Profile("ops")
@ai.neargo.shop.print.api.PrintEndpoint
@RestController
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class OpsPrintController {
    private final PrintOpsService service0;
    private final PrintActorResolver actors;

    public OpsPrintController(PrintOpsService service0, PrintActorResolver actors) {
        this.service0 = service0;
        this.actors = actors;
    }

    @PreAuthorize("@perm.can('" + Perms.PRINT_RESOLVE + "')")
    @PostMapping("/ops/print/reconciliations")
    public PrintOperation reconcile(
            @RequestBody OpsReconcileReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor =
                actors.operator(
                        idempotencyKey, request.tenantNo(), request.entityNo(), request.storeNo());
        return service0.reconcile(request, actor);
    }

    @PreAuthorize("@perm.can('" + Perms.PRINT_READ + "')")
    @GetMapping("/ops/print/health")
    public FleetHealthVO getFleetHealth(@ModelAttribute OpsGetFleetHealthQuery query) {
        var actor = actors.operator(null, query.tenantNo(), query.entityNo(), query.storeNo());
        return service0.getFleetHealth(query, actor);
    }

    @PreAuthorize("@perm.can('" + Perms.PRINT_READ + "')")
    @GetMapping("/ops/print/alerts")
    public List<AlertVO> listAlerts(@ModelAttribute OpsListAlertsQuery query) {
        var actor = actors.operator(null, query.tenantNo(), query.entityNo(), query.storeNo());
        return service0.listAlerts(query, actor);
    }
}
