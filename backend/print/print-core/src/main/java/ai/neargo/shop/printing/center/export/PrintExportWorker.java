package ai.neargo.shop.printing.center.export;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.file.export.FileExport;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.printing.*;

import static ai.neargo.shop.printing.center.support.PrintSupport.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintExportDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.printing.center.layout.*;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;

@Service
public class PrintExportWorker {
    private final FileExportMapper exports;
    private final PrintPdfPort pdf;
    private final PrintArtifactStorePort store;
    private final PrintJsonCodec json;
    private final TransactionTemplate tx;

    public PrintExportWorker(
            FileExportMapper e,
            PrintPdfPort p,
            PrintArtifactStorePort s,
            PrintJsonCodec j,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) PlatformTransactionManager m) {
        exports = e;
        pdf = p;
        store = s;
        json = j;
        tx = new TransactionTemplate(m);
    }

    /** 生成超时：认领时把 next_retry_at 设为生成截止时刻，过了由恢复任务放回待生成。 */
    static final java.time.Duration GENERATION_TIMEOUT = java.time.Duration.ofMinutes(2);

    /**
     * 设计表 file_export 没有租约、认领令牌、代数列：认领在行锁内把状态改成 GENERATING，
     * 回写以「状态仍是 GENERATING ＋ retry_count 未变」为栅栏——恢复任务放回时会给 retry_count 加 1，
     * 超时后旧生成者的回写因此落空。
     */
    public PrintWorkReport generateNext(PrintWorkerBudget budget) {
        return generate(budget, null);
    }

    /** 提交回调只认领刚创建的文件，避免队列中的旧任务抢走这一次生成机会。 */
    public PrintWorkReport generateCreated(String exportNo) {
        return generate(new PrintWorkerBudget(1, java.time.Duration.ofSeconds(5), "print-direct"),
                java.util.Objects.requireNonNull(exportNo));
    }

    private PrintWorkReport generate(PrintWorkerBudget budget, String exportNo) {
        int done = 0, failed = 0;
        long deadline = System.nanoTime() + budget.timeBudget().toNanos();
        while (done + failed < budget.maxItems() && System.nanoTime() < deadline) {
            var row =
                    tx.execute(
                            status -> {
                                var e =
                                        exports.selectOne(
                                                new QueryWrapper<FileExport>()
                                                        .eq("module", "PRINT")
                                                        .eq(exportNo != null, "export_no", exportNo)
                                                        .in("status", List.of("PENDING", "FAILED"))
                                                        .le("next_retry_at", UtcTime.now())
                                                        .lt("retry_count", 5)
                                                        .orderByAsc("id")
                                                        .last("LIMIT 1 FOR UPDATE SKIP LOCKED"));
                                if (e == null) return null;
                                int claimed =
                                        exports.update(
                                                null,
                                                new UpdateWrapper<FileExport>()
                                                        .eq("id", e.getId())
                                                        .eq("status", e.getStatus())
                                                        .eq("retry_count", e.getRetryCount())
                                                        .set("status", "GENERATING")
                                                        .set("next_retry_at", UtcTime.now().plus(GENERATION_TIMEOUT))
                                                        .set("updated_at", UtcTime.now()));
                                return claimed == 1 ? e : null;
                            });
            if (row == null) break;
            try {
                var rendered = pdf.render(json.read(row.getSourceSnapshot(), PdfRenderInput.class));
                store.put(
                        new PrivateArtifact(
                                row.getObjectKey(),
                                rendered.bytes(),
                                rendered.contentHash(),
                                "application/pdf"));
                var verified = store.verify(row.getObjectKey());
                require(
                        verified.exists()
                                && verified.size() == rendered.bytes().length
                                && rendered.contentHash().equals(verified.sha256()),
                        "print.artifactIntegrityFailed");
                Integer changed =
                        tx.execute(
                                status ->
                                        exports.update(
                                                null,
                                                new UpdateWrapper<FileExport>()
                                                        .eq("id", row.getId())
                                                        .eq("status", "GENERATING")
                                                        .eq("retry_count", row.getRetryCount())
                                                        .set("status", "READY")
                                                        .set("content_hash", rendered.contentHash())
                                                        .set("file_size", verified.size())
                                                        .set("page_count", rendered.pageCount())
                                                        .set("ready_at", UtcTime.now())
                                                        .set("next_retry_at", null)
                                                        .set("last_error_code", null)
                                                        .set("updated_at", UtcTime.now())));
                if (changed != null && changed == 1) done++;
                else failed++;
            } catch (Exception ex) {
                tx.executeWithoutResult(
                        status ->
                                exports.update(
                                        null,
                                        new UpdateWrapper<FileExport>()
                                                .eq("id", row.getId())
                                                .eq("status", "GENERATING")
                                                .eq("retry_count", row.getRetryCount())
                                                .set("status", "FAILED")
                                                .set(
                                                        "last_error_code",
                                                        ex instanceof PrintFailure f
                                                                ? f.key()
                                                                : "print.exportFailed")
                                                .set(
                                                        "next_retry_at",
                                                        UtcTime.now().plusSeconds(
                                                                Math.min(300, 10L << row.getRetryCount())))
                                                .set("updated_at", UtcTime.now())
                                                .setSql("retry_count = retry_count + 1")));
                failed++;
            }
        }
        return new PrintWorkReport(done + failed, done, failed, done + failed == budget.maxItems());
    }
}
