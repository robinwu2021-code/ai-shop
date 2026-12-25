package ai.neargo.shop.printing.center.export;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.file.export.FileExport;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper;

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

import org.springframework.stereotype.Service;

import java.time.*;
import java.util.*;

@Service
public class PrintExportCleanupJob {
    private final FileExportMapper exports;
    private final PrintArtifactStorePort store;

    public PrintExportCleanupJob(FileExportMapper e, PrintArtifactStorePort s) {
        exports = e;
        store = s;
    }

    public PrintWorkReport expire(PrintWorkerBudget budget) {
        var due =
                exports.selectList(
                        new QueryWrapper<FileExport>()
                                .eq("module", "PRINT")
                                .in("status", List.of("READY", "FAILED", "PENDING", "EXPIRED"))
                                .isNull("object_deleted_at")
                                .le("expires_at", UtcTime.now())
                                .orderByAsc("updated_at", "id")
                                .last("LIMIT " + budget.maxItems()));
        int done = 0, failed = 0;
        for (var e : due) {
            try {
                int claimed =
                        exports.update(
                                null,
                                new UpdateWrapper<FileExport>()
                                        .eq("id", e.getId())
                                        .eq("status", e.getStatus())
                                        .eq(e.getRetryCount() != null, "retry_count", e.getRetryCount())
                                        .isNull(e.getRetryCount() == null, "retry_count")
                                        .isNull("object_deleted_at")
                                        .set("status", "EXPIRED")
                                        .set("updated_at", UtcTime.now()));
                if (claimed == 1) {
                    store.delete(e.getObjectKey());
                    exports.update(
                            null,
                            new UpdateWrapper<FileExport>()
                                    .eq("id", e.getId())
                                    .eq("status", "EXPIRED")
                                    .isNull("object_deleted_at")
                                    .set("object_deleted_at", UtcTime.now())
                                    .set("updated_at", UtcTime.now()));
                    done++;
                }
            } catch (Exception ex) {
                failed++;
            }
        }
        exports.delete(
                new QueryWrapper<FileExport>()
                        .eq("module", "PRINT")
                        .eq("status", "EXPIRED")
                        .isNotNull("object_deleted_at")
                        .ne("created_by", PrintExportFacade.INVOICE_PROOF_ARCHIVE_ACTOR)
                        .notIn("source_type", ExportSourceType.INVOICE_PROOF.name(),
                                ExportSourceType.INVOICE_DETAIL.name())
                        .lt("created_at", UtcTime.now().minusDays(180)));
        return new PrintWorkReport(due.size(), done, failed, due.size() == budget.maxItems());
    }
}
