package ai.neargo.shop.printing.center.service.impl;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintMonitorDtos.*;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.monitor.PrintAlertNotifier;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.printing.center.persistence.entity.*;
import ai.neargo.shop.printing.center.persistence.mapper.PrintMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.entity.PrnJob;
import ai.neargo.shop.printing.mapper.PrintMappers.JobMapper;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

/**
 * 健康与告警（Pocket《05》6.4、第十五节 R5）：告警不落表，每次按状态算。
 *
 * <ul>
 *   <li>{@code JOB_FAILED}／{@code JOB_UNKNOWN}／{@code JOB_STALE}：任务处在该状态且未处置；必打的为紧急。
 *   <li>{@code REQUEST_BLOCKED}：实打请求受阻。
 *   <li>{@code PRINTER_OFFLINE}／{@code PRINTER_PAPER_OUT}／{@code PRINTER_ERROR}：启用中的打印机健康异常。
 *   <li>{@code PRINTER_BLOCKED}：打印机运行态占用中且租约已过（卡在一次投递上），走「结果不明处置」解除。
 *   <li>{@code BACKLOG}：某台打印机有待打任务超过 {@value #BACKLOG_SECONDS} 秒没发出。
 * </ul>
 *
 * 只有任务告警能在告警上直接确认（改为已放弃）；其余告警随状态恢复自动消失。
 */
@Service
public class PrintMonitorServiceImpl implements PrintMonitorService {
    static final int BACKLOG_SECONDS = 120;
    static final int LIMIT = 200;

    private final PrnPrinterMapper printers;
    private final PrnPrinterRuntimeMapper runtimes;
    private final JobMapper jobs;
    private final RequestMapper requests;
    private final PrintOperationService ops;
    private final PrintAlertNotifier notifier;
    private final PrintJsonCodec json;

    public PrintMonitorServiceImpl(
            PrnPrinterMapper p,
            PrnPrinterRuntimeMapper rt,
            JobMapper j,
            RequestMapper r,
            PrintOperationService o,
            PrintAlertNotifier n,
            PrintJsonCodec c) {
        printers = p;
        runtimes = rt;
        jobs = j;
        requests = r;
        ops = o;
        notifier = n;
        json = c;
    }

    public GetHealthVO getHealth(GetHealthQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        return new GetHealthVO(
                printers.selectCount(
                        PrintSupport.<PrnPrinter>scoped(scope(a))
                                .eq("status", "ACTIVE")
                                .eq("health_status", "ONLINE")),
                jobs.selectCount(
                        PrintSupport.<PrnJob>scoped(scope(a))
                                .in(
                                        "delivery_stage",
                                        List.of(
                                                "PENDING",
                                                "DISPATCHING",
                                                "ACCEPTED",
                                                "PRINTING",
                                                "RETRY_WAIT"))),
                jobs.selectCount(PrintSupport.<PrnJob>scoped(scope(a)).eq("delivery_stage", "UNKNOWN")),
                requests.selectCount(
                        PrintSupport.<PrnRequest>scoped(scope(a))
                                .eq("request_type", "LIVE")
                                .eq("status", "BLOCKED")),
                Instant.now());
    }

    public List<AlertVO> listAlerts(ListAlertsQuery q, PrintActor a) {
        require(a.storeNo().equals(q.storeNo()), "print.forbidden");
        var s = scope(a);
        var out = new ArrayList<AlertVO>();
        for (var j :
                jobs.selectList(
                        PrintSupport.<PrnJob>scoped(s)
                                .in("delivery_stage", PrintAlertNotifier.JOB_ALERT_STATES)
                                .and(w -> w.isNull("resolution_status").or().eq("resolution_status", "OPEN"))
                                .orderByDesc("updated_at")
                                .last("LIMIT " + LIMIT))) {
            String type = "JOB_" + j.getStatus();
            out.add(
                    new AlertVO(
                            PrintAlertNotifier.key(type, j.getJobNo()),
                            type,
                            Integer.valueOf(1).equals(j.getRequired()) ? "CRITICAL" : "WARN",
                            "JOB",
                            j.getJobNo(),
                            s.storeNo(),
                            instant(j.getUpdatedAt()),
                            j.getRevision(),
                            true));
        }
        for (var r :
                requests.selectList(
                        PrintSupport.<PrnRequest>scoped(s)
                                .eq("request_type", "LIVE")
                                .eq("status", "BLOCKED")
                                .orderByDesc("updated_at")
                                .last("LIMIT " + LIMIT)))
            out.add(
                    new AlertVO(
                            PrintAlertNotifier.key("REQUEST_BLOCKED", r.getRequestNo()),
                            "REQUEST_BLOCKED",
                            "CRITICAL",
                            "REQUEST",
                            r.getRequestNo(),
                            s.storeNo(),
                            instant(r.getUpdatedAt()),
                            r.getVersion(),
                            false));
        var storePrinters = printers.selectList(PrintSupport.<PrnPrinter>scoped(s).eq("status", "ACTIVE"));
        for (var p : storePrinters) {
            if (!List.of("OFFLINE", "PAPER_OUT", "ERROR").contains(p.getHealthStatus())) continue;
            String type = "PRINTER_" + p.getHealthStatus();
            out.add(
                    new AlertVO(
                            PrintAlertNotifier.key(type, p.getPrinterNo()),
                            type,
                            "OFFLINE".equals(p.getHealthStatus()) ? "CRITICAL" : "WARN",
                            "PRINTER",
                            p.getPrinterNo(),
                            s.storeNo(),
                            instant(p.getHealthObservedAt() == null ? p.getUpdatedAt() : p.getHealthObservedAt()),
                            p.getRevision(),
                            false));
        }
        // 运行态行没有门店列，按本店打印机号收
        var printerNos = storePrinters.stream().map(PrnPrinter::getPrinterNo).toList();
        for (var rt :
                printerNos.isEmpty()
                        ? List.<PrnPrinterRuntime>of()
                        : runtimes.selectList(
                                PrintSupport.<PrnPrinterRuntime>owned(s)
                                        .in("printer_no", printerNos)
                                        .isNotNull("blocked_reason")
                                        .lt("lease_until", now())))
            out.add(
                    new AlertVO(
                            PrintAlertNotifier.key("PRINTER_BLOCKED", rt.getPrinterNo()),
                            "PRINTER_BLOCKED",
                            "CRITICAL",
                            "PRINTER",
                            rt.getPrinterNo(),
                            s.storeNo(),
                            instant(rt.getLeaseUntil()),
                            rt.getRevision(),
                            false));
        var backlog = new TreeMap<String, LocalDateTime>();
        for (var j :
                jobs.selectList(
                        PrintSupport.<PrnJob>scoped(s)
                                .select("printer_no", "created_at")
                                .in("delivery_stage", List.of("PENDING", "RETRY_WAIT"))
                                .isNotNull("printer_no")
                                .lt("created_at", now().minusSeconds(BACKLOG_SECONDS))
                                .last("LIMIT 1000")))
            backlog.merge(j.getPrinterNo(), j.getCreatedAt(), (x, y) -> x.isBefore(y) ? x : y);
        backlog.forEach(
                (printerNo, oldest) ->
                        out.add(
                                new AlertVO(
                                        PrintAlertNotifier.key("BACKLOG", printerNo),
                                        "BACKLOG",
                                        "WARN",
                                        "PRINTER",
                                        printerNo,
                                        s.storeNo(),
                                        instant(oldest),
                                        null,
                                        false)));
        return out.stream()
                .filter(v -> q.severity() == null || q.severity().equals(v.severity()))
                .sorted(
                        Comparator.comparing((AlertVO v) -> rank(v.severity()))
                                .thenComparing(AlertVO::since, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(LIMIT)
                .toList();
    }

    private static int rank(String severity) {
        return switch (severity) {
            case "CRITICAL" -> 0;
            case "WARN" -> 1;
            default -> 2;
        };
    }

    public PrintOperation acknowledgeAlert(String alertKey, AcknowledgeAlertReq r, PrintActor a) {
        return ops.execute(
                a,
                "ACKNOWLEDGE_PRINT_ALERT",
                json.freeze(Map.of("alertKey", alertKey, "request", r)).sha256(),
                () -> {
                    int i = alertKey == null ? -1 : alertKey.indexOf(':');
                    require(i > 0, "print.alertNotFound");
                    String type = alertKey.substring(0, i);
                    String jobNo = alertKey.substring(i + 1);
                    require(type.startsWith("JOB_"), "print.alertNotAcknowledgeable");
                    var s = scope(a);
                    var j =
                            jobs.selectOne(
                                    PrintSupport.<PrnJob>scoped(s)
                                            .eq("job_no", jobNo)
                                            .last("FOR UPDATE"));
                    require(j != null && type.equals("JOB_" + j.getStatus()), "print.alertNotFound");
                    require(
                            j.getResolutionStatus() == null || "OPEN".equals(j.getResolutionStatus()),
                            "print.alertResolved");
                    revision(j, r.expectedRevision());
                    j.setResolutionStatus("ABANDONED");
                    j.setUpdatedAt(now());
                    require(jobs.updateById(j) == 1, "print.revisionConflict");
                    notifier.jobResolved(s, j);
                    return succeeded(
                            "ACKNOWLEDGE_PRINT_ALERT",
                            "JOB",
                            jobNo,
                            json.freeze(Map.of("alertKey", alertKey, "resolutionStatus", "ABANDONED")));
                });
    }
}
