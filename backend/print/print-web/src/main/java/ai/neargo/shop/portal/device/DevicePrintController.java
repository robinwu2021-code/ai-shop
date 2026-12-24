package ai.neargo.shop.portal.device;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintAgentDtos.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintExportDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintMonitorDtos.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;
import ai.neargo.shop.print.api.dto.PrintSimulationDtos.*;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@Profile("api")
@ai.neargo.shop.print.api.PrintEndpoint
@RestController
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class DevicePrintController {
    private final PrintAgentProtocolService service0;

    public DevicePrintController(PrintAgentProtocolService service0) {
        this.service0 = service0;
    }

    @PostMapping("/device/print/v1/pair")
    public DeviceEnrollVO enroll(@RequestBody DeviceEnrollReq request) {
        return service0.enroll(request);
    }

    @PostMapping("/device/print/v1/sessions")
    public DeviceOpenSessionVO openSession(
            @RequestBody DeviceOpenSessionReq request,
            @RequestAttribute("printAgentIdentity") PrintAgentIdentity identity) {
        return service0.openSession(request, identity);
    }

    @PostMapping("/device/print/v1/heartbeat")
    public DeviceHeartbeatVO heartbeat(
            @RequestBody DeviceHeartbeatReq request,
            @RequestAttribute("printAgentIdentity") PrintAgentIdentity identity) {
        return service0.heartbeat(request, identity);
    }

    @PostMapping("/device/print/v1/claims")
    public DeviceClaimVO claim(
            @RequestBody DeviceClaimReq request,
            @RequestAttribute("printAgentIdentity") PrintAgentIdentity identity) {
        return service0.claim(request, identity);
    }

    @GetMapping("/device/print/v1/attempts/{attemptNo}")
    public DeviceAttemptVO getAttempt(
            @PathVariable("attemptNo") String attemptNo,
            @RequestAttribute("printAgentIdentity") PrintAgentIdentity identity) {
        return service0.getAttempt(attemptNo, identity);
    }

    @PostMapping("/device/print/v1/attempts/{attemptNo}/result")
    public DeviceResultVO reportResult(
            @PathVariable("attemptNo") String attemptNo,
            @RequestBody DeviceResultReq request,
            @RequestAttribute("printAgentIdentity") PrintAgentIdentity identity) {
        return service0.reportResult(attemptNo, request, identity);
    }
}
