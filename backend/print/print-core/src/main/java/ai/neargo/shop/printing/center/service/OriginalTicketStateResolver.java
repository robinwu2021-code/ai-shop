package ai.neargo.shop.printing.center.service;

import ai.neargo.shop.print.api.OriginalTicketState;
import ai.neargo.shop.print.api.PrintJobStatus;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.support.PrintSupport;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * 退菜单、催菜单要带「原票状态」（场景必填 {@code system.originalTicketState}）：
 * 按快照里的 {@code fields.originalTicketNo}（来源方填原出品那张打印事实的事实号）找同门店
 * {@code KITCHEN}/{@code KITCHEN_ADD} 的请求，取同一台打印机上最新的作业（含补打），没有就取任一台上最新的。
 * 找不到原票不拦截，记为 {@code UNKNOWN}，票面带「原票结果待核实」。
 */
@Component
public class OriginalTicketStateResolver {
    static final String REQUIRED_PATH = "system.originalTicketState";
    private static final List<String> ORIGINAL_SCENES = List.of("KITCHEN", "KITCHEN_ADD");

    private final PrintSceneRegistry scenes;
    private final RequestMapper requests;
    private final JobMapper jobs;
    private final Clock clock;

    @Autowired
    public OriginalTicketStateResolver(PrintSceneRegistry scenes, RequestMapper requests, JobMapper jobs) {
        this(scenes, requests, jobs, Clock.systemUTC());
    }

    OriginalTicketStateResolver(PrintSceneRegistry scenes, RequestMapper requests, JobMapper jobs, Clock clock) {
        this.scenes = scenes;
        this.requests = requests;
        this.jobs = jobs;
        this.clock = clock;
    }

    /** 场景不需要原票状态时返回 null。 */
    public OriginalTicketState resolve(PrintScope scope, String scene, JsonNode payload, String printerNo) {
        if (!requires(scene)) return null;
        Instant now = clock.instant();
        String originalFactNo = payload.path("fields").path("originalTicketNo").asText("");
        PrnJob job = originalFactNo.isEmpty() ? null : latestJob(scope, originalFactNo, printerNo);
        if (job == null) return new OriginalTicketState(null, 0, PrintJobStatus.UNKNOWN, now);
        long revision = job.getVersion() == null ? 0 : job.getVersion();
        return new OriginalTicketState(job.getJobNo(), revision, status(job.getDeliveryStage()), now);
    }

    private boolean requires(String scene) {
        for (var field : scenes.require(scene).definition().path("requiredFields"))
            if (REQUIRED_PATH.equals(field.path("path").asText())) return true;
        return false;
    }

    private PrnJob latestJob(PrintScope scope, String originalFactNo, String printerNo) {
        List<String> requestNos =
                requests
                        .selectList(
                                PrintSupport.<PrnRequest>scoped(scope)
                                        .eq("biz_no", originalFactNo)
                                        .in("scene", ORIGINAL_SCENES))
                        .stream()
                        .map(PrnRequest::getRequestNo)
                        .toList();
        if (requestNos.isEmpty()) return null;
        List<PrnJob> candidates =
                jobs.selectList(
                        PrintSupport.<PrnJob>scoped(scope).in("request_no", requestNos).orderByDesc("id"));
        return candidates.stream()
                .filter(j -> printerNo != null && printerNo.equals(j.getPrinterNo()))
                .findFirst()
                .orElse(candidates.isEmpty() ? null : candidates.getFirst());
    }

    private static PrintJobStatus status(String stage) {
        // 投递阶段与 PrintJobStatus 一一对应（PrintSupport.stage）
        return stage == null ? PrintJobStatus.UNKNOWN : PrintJobStatus.valueOf(stage);
    }
}
