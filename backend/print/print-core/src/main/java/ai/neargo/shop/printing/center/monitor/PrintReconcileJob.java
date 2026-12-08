package ai.neargo.shop.printing.center.monitor;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.core.persistence.entity.PrnRequest;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.spi.job.JobCursorPort;

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.Optional;

/**
 * 对账：按来源扫事实，没生成过打印请求的补一次（Pocket《05》第十五节 R2、R6）。
 *
 * <p>水位存任务库 {@code n_job.job_cursor}（{@link JobCursorPort}），任务名 {@value #JOB_NAME}，
 * 范围 {@code STORE}＋「门店号:来源类型」。不开外层事务：每个事实由 {@code onFact} 自己的短事务落库，
 * 请求按 {@code trigger_key} 唯一，重扫不会重复；扫完再推进水位，推进失败（别的实例先推了）下轮重扫即可。
 */
@Service
public class PrintReconcileJob {
    public static final String JOB_NAME = "PRINT_FACT_RECONCILE";
    public static final String SCOPE_TYPE = "STORE";
    static final int OVERLAP_SECONDS = 60;

    private final JobCursorPort cursors;
    private final RequestMapper requests;
    private final PrintSourceRegistry sources;
    private final PrintFacade facade;

    public PrintReconcileJob(
            JobCursorPort c,
            RequestMapper r,
            PrintSourceRegistry s,
            PrintFacade f) {
        cursors = c;
        requests = r;
        sources = s;
        facade = f;
    }

    public static JobCursorPort.Key cursorKey(PrintScope scope, String sourceKind) {
        return new JobCursorPort.Key(scope.tenantNo(), JOB_NAME, SCOPE_TYPE, scopeNo(scope, sourceKind));
    }

    public static String scopeNo(PrintScope scope, String sourceKind) {
        return scope.storeNo() + ":" + sourceKind;
    }

    /** 上次水位（往回让出重叠秒数）；没有游标时为空。 */
    public Optional<Instant> watermark(PrintScope scope, String sourceKind) {
        return cursors.read(cursorKey(scope, sourceKind))
                .map(JobCursorPort.Watermark::at)
                .map(at -> at.minusSeconds(OVERLAP_SECONDS));
    }

    public PrintMaintenanceReport reconcile(PrintMaintenanceCommand command) {
        require(
                command.limit() >= 1
                        && command.limit() <= 500
                        && command.from() != null
                        && command.to() != null
                        && !command.from().isAfter(command.to())
                        && command.from().isAfter(Instant.now().minus(Duration.ofDays(180))),
                "print.invalidReconcileRange");
        var key = cursorKey(command.scope(), command.sourceKind());
        var cursor = cursors.read(key);
        var from = command.from();
        Instant watermark = null;
        String watermarkNo = null;
        if (cursor.isPresent() && cursor.get().at() != null && cursor.get().at().isAfter(from)) {
            watermark = cursor.get().at();
            watermarkNo = cursor.get().no();
        }
        var page =
                sources.require(command.sourceKind())
                        .scan(
                                new PrintFactCursor(
                                        command.scope(),
                                        command.sourceKind(),
                                        from,
                                        command.to(),
                                        watermark,
                                        watermarkNo),
                                command.limit());
        int changed = 0, blocked = 0;
        for (var ref : page.facts()) {
            if (requests.selectCount(
                            PrintSupport.<PrnRequest>scoped(command.scope())
                                    .eq("request_type", "LIVE")
                                    .eq("biz_no", ref.factNo())
                                    .eq("scene", ref.scene()))
                    == 0) {
                if (!command.dryRun()) {
                    var result = facade.onFact(ref);
                    var row =
                            requests.selectOne(
                                    PrintSupport.<PrnRequest>scoped(command.scope())
                                            .eq("request_no", result.requestNo()));
                    if (row != null && "BLOCKED".equals(row.getStatus())) blocked++;
                }
                changed++;
            }
        }
        if (!command.dryRun()) {
            var next = page.nextCursor();
            cursors.advance(
                    key,
                    cursor.map(JobCursorPort.Watermark::version).orElse(null),
                    new JobCursorPort.Advance(
                            page.hasMore()
                                    ? next.watermarkAt()
                                    : command.to().minusSeconds(OVERLAP_SECONDS),
                            page.hasMore() ? next.watermarkNo() : "",
                            null,
                            OVERLAP_SECONDS,
                            command.scope().entityNo(),
                            command.scope().storeNo()));
        }
        return new PrintMaintenanceReport(
                page.facts().size(),
                changed,
                blocked,
                0,
                page.hasMore(),
                command.dryRun() ? "Dry run; no writes" : "Source facts reconciled");
    }
}
