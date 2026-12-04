package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.domain.entity.InvExecutionRetentionClaim;
import ai.neargo.inventory.domain.service.CommandService;
import ai.neargo.inventory.domain.service.HostExecutionRetentionService;
import ai.neargo.inventory.domain.service.HostExecutionRetentionService.Expect;
import ai.neargo.inventory.domain.service.HostExecutionRetentionService.Observation;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 美业执行留存的库存一侧（TDD-进销存独立服务与多业态 §2.33 AC-33.1～AC-33.4）。独立于预留端点：不改预留的状态与数量，
 * 只把原单事实钉进留存头与逐行链接。观察是只读（POST 只为带期望体）；留存与已出库观察是命令，按幂等键去重。
 */
@RestController
public class ExecutionRetentionController {

    static final String BASE = "/api/inventory/v1/execution-retentions";
    static final String RETAIN = "execution-retention.retain";
    static final String ISSUED = "execution-retention.issued";

    private final HostExecutionRetentionService retention;
    private final CommandService commands;

    public ExecutionRetentionController(HostExecutionRetentionService retention, CommandService commands) {
        this.retention = retention;
        this.commands = commands;
    }

    @PostMapping(BASE + "/observe")
    public Observation observe(@RequestBody Expect expect) {
        return retention.observe(InventoryRequestContext.principal().ownerId(), expect);
    }

    @PostMapping(BASE + "/retain")
    public Observation retain(@RequestBody RetainReq req) {
        var caller = InventoryRequestContext.caller();
        return commands.execute(caller, RETAIN, req, Observation.class,
                () -> retention.retain(caller.ownerId(), req.expect(), req.factsDigest(), req.claim(), req.rowJson()));
    }

    @PostMapping(BASE + "/issued")
    public Observation issued(@RequestBody IssuedReq req) {
        var caller = InventoryRequestContext.caller();
        return commands.execute(caller, ISSUED, req, Observation.class,
                () -> retention.recordIssued(caller.ownerId(), req.expect(), req.factsDigest(), req.observationJson(),
                        req.observationHash()));
    }

    public record RetainReq(Expect expect, String factsDigest, InvExecutionRetentionClaim claim,
                            Map<Long, String> rowJson) {
    }

    public record IssuedReq(Expect expect, String factsDigest, String observationJson, String observationHash) {
    }
}
