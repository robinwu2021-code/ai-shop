package ai.neargo.shop.portal.biz;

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
public class BizPrintMonitorController {
    private final PrintMonitorService service0;
    private final PrintActorResolver actors;

    public BizPrintMonitorController(PrintMonitorService service0, PrintActorResolver actors) {
        this.service0 = service0;
        this.actors = actors;
    }

    @PreAuthorize("@perm.canBiz('biz:print:read')")
    @GetMapping("/biz/print/health")
    public GetHealthVO getHealth(@ModelAttribute GetHealthQuery query) {
        var actor = actors.merchant(null);
        return service0.getHealth(query, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:read')")
    @GetMapping("/biz/print/monitor/alerts")
    public List<AlertVO> listAlerts(@ModelAttribute ListAlertsQuery query) {
        var actor = actors.merchant(null);
        return service0.listAlerts(query, actor);
    }

    /** 只有任务告警能确认；按行版本防重，不要 {@code Idempotency-Key}。 */
    @PreAuthorize("@perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/monitor/alerts/{alertKey}/ack")
    public PrintOperation acknowledgeAlert(
            @PathVariable("alertKey") String alertKey, @RequestBody AcknowledgeAlertReq request) {
        var actor = actors.merchant(null);
        return service0.acknowledgeAlert(alertKey, request, actor);
    }
}
