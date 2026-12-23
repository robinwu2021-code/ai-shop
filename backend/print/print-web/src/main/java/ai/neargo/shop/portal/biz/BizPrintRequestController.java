package ai.neargo.shop.portal.biz;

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

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@Profile("api")
@ai.neargo.shop.print.api.PrintEndpoint
@RestController
@Validated
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class BizPrintRequestController {
    private final PrintRequestService requests;
    private final PrintFacade facade;
    private final PrintActorResolver actors;

    public BizPrintRequestController(
            PrintRequestService requests, PrintFacade facade, PrintActorResolver actors) {
        this.requests = requests;
        this.facade = facade;
        this.actors = actors;
    }

    @PreAuthorize("@perm.canBiz('biz:print:read')")
    @GetMapping("/biz/print/requests")
    public PageData<PrintRequestVO> listRequests(@ModelAttribute ListRequestsQuery query) {
        var actor = actors.merchant(null);
        return requests.listRequests(query, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:read')")
    @GetMapping("/biz/print/requests/{requestNo}")
    public RequestDetailVO getRequest(@PathVariable("requestNo") String requestNo) {
        var actor = actors.merchant(null);
        return requests.getRequest(requestNo, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:submit')")
    @PostMapping("/biz/print/requests")
    public PrintOperation submitBySource(
            @RequestBody SubmitPrintRequestReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return facade.submitBySource(request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/requests/{requestNo}/generation-retries")
    public PrintOperation retryGeneration(
            @PathVariable("requestNo") String requestNo,
            @Valid @RequestBody RetryGenerationReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return requests.retryGeneration(requestNo, request, actor);
    }
}
