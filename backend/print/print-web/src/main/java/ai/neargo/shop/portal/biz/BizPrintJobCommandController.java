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
public class BizPrintJobCommandController {
    private final PrintReprintService reprints;
    private final PrintJobCommandService jobCommands;
    private final PrintActorResolver actors;

    public BizPrintJobCommandController(
            PrintReprintService reprints,
            PrintJobCommandService jobCommands,
            PrintActorResolver actors) {
        this.reprints = reprints;
        this.jobCommands = jobCommands;
        this.actors = actors;
    }

    @PreAuthorize("@perm.canBiz('biz:print:reprint')")
    @PostMapping("/biz/print/jobs/{jobNo}/reprints")
    public PrintOperation reprint(
            @PathVariable("jobNo") String jobNo,
            @Valid @RequestBody ReprintReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return reprints.reprint(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:reprint')")
    @PostMapping("/biz/print/reprints")
    public PrintOperation batchReprint(
            @Valid @RequestBody BatchReprintReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return reprints.batchReprint(request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:extra')")
    @PostMapping("/biz/print/jobs/{jobNo}/extra-copies")
    public PrintOperation extraCopies(
            @PathVariable("jobNo") String jobNo,
            @Valid @RequestBody ExtraCopiesReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return reprints.extraCopies(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/jobs/{jobNo}/retries")
    public PrintOperation retryJob(
            @PathVariable("jobNo") String jobNo,
            @RequestBody RetryJobReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return jobCommands.retryJob(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:submit')")
    @PostMapping("/biz/print/jobs/{jobNo}/cancellations")
    public PrintOperation cancelJob(
            @PathVariable("jobNo") String jobNo,
            @RequestBody CancelJobReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return jobCommands.cancelJob(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/jobs/{jobNo}/result-queries")
    public PrintOperation queryResult(
            @PathVariable("jobNo") String jobNo,
            @RequestBody QueryResultReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return jobCommands.queryResult(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/jobs/{jobNo}/manual-confirmations")
    public PrintOperation confirmManually(
            @PathVariable("jobNo") String jobNo,
            @RequestBody ConfirmManuallyReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return jobCommands.confirmManually(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/jobs/{jobNo}/stale-releases")
    public PrintOperation releaseStale(
            @PathVariable("jobNo") String jobNo,
            @RequestBody ReleaseStaleReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return jobCommands.releaseStale(jobNo, request, actor);
    }

    @PreAuthorize("@perm.canBiz('biz:print:device') and @perm.canBiz('biz:print:resolve')")
    @PostMapping("/biz/print/printers/{printerNo}/uncertainty-resolutions")
    public PrintOperation resolveDeviceUncertainty(
            @PathVariable("printerNo") String printerNo,
            @RequestBody ResolveDeviceUncertaintyReq request,
            @RequestHeader(value = "Idempotency-Key", required = false) @Size(max = 128) String idempotencyKey) {
        var actor = actors.merchant(idempotencyKey);
        return jobCommands.resolveDeviceUncertainty(printerNo, request, actor);
    }
}
