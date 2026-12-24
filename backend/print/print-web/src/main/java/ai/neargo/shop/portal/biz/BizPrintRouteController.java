package ai.neargo.shop.portal.biz;

import jakarta.validation.constraints.Size;
import ai.neargo.shop.common.PageData;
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

@Profile("api")
@ai.neargo.shop.print.api.PrintEndpoint
@RestController
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class BizPrintRouteController {
    private final PrintRouteService service0;
    private final PrintActorResolver actors;

    public BizPrintRouteController(PrintRouteService service0, PrintActorResolver actors) {
        this.service0 = service0;
        this.actors = actors;
    }

    @PreAuthorize("@perm.canBiz('biz:print:config')")
    @GetMapping("/biz/print/routes")
    public PageData<RouteVO> listRoutes(@ModelAttribute ListRoutesQuery query) {
        var actor = actors.merchant(null);
        return service0.listRoutes(query, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:config')")
    @PostMapping("/biz/print/routes")
    public PrintOperation createRoute(
            @RequestBody CreateRouteReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return service0.createRoute(request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:config')")
    @PostMapping("/biz/print/routes/{routeNo}/versions")
    public PrintOperation createRouteVersion(
            @PathVariable("routeNo") String routeNo,
            @RequestBody CreateRouteVersionReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return service0.createRouteVersion(routeNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:config')")
    @PostMapping("/biz/print/routes/{routeNo}/versions/{versionNo}/dry-run")
    public RouteDryRunVO dryRunRoute(
            @PathVariable("routeNo") String routeNo,
            @PathVariable("versionNo") int versionNo,
            @RequestBody DryRunRouteReq request) {
        var actor = actors.merchant(null);
        return service0.dryRunRoute(routeNo, versionNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:config')")
    @PostMapping("/biz/print/routes/{routeNo}/versions/{versionNo}/publish")
    public PrintOperation publishRoute(
            @PathVariable("routeNo") String routeNo,
            @PathVariable("versionNo") int versionNo,
            @RequestBody PublishRouteReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return service0.publishRoute(routeNo, versionNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:config')")
    @GetMapping("/biz/print/routes/{routeNo}/versions")
    public PageData<RouteVersionVO> listRouteVersions(
            @PathVariable("routeNo") String routeNo, @ModelAttribute ListRouteVersionsQuery query) {
        var actor = actors.merchant(null);
        return service0.listRouteVersions(routeNo, query, actor);
    }
}
