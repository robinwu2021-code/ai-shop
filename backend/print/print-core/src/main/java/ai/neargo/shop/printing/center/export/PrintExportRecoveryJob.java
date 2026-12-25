package ai.neargo.shop.printing.center.export;

import ai.neargo.shop.common.time.UtcTime;
import ai.neargo.shop.file.export.FileExport;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper;

import ai.neargo.shop.common.config.ModuleDataSources;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
public class PrintExportRecoveryJob {
    private final FileExportMapper exports;

    public PrintExportRecoveryJob(FileExportMapper e) {
        exports = e;
    }

    /** 生成超时（next_retry_at 是认领时写的生成截止时刻）的放回待生成，retry_count 加 1，旧生成者的回写随之落空。 */
    @Transactional(transactionManager = ModuleDataSources.PRINT_TX_MANAGER)
    public PrintWorkReport recover(PrintWorkerBudget budget) {
        var due =
                exports.selectList(
                        new QueryWrapper<FileExport>()
                                .eq("module", "PRINT")
                                .eq("status", "GENERATING")
                                .lt("next_retry_at", UtcTime.now())
                                .orderByAsc("id")
                                .last("LIMIT " + budget.maxItems() + " FOR UPDATE SKIP LOCKED"));
        int recovered = 0;
        for (var e : due) {
            recovered +=
                    exports.update(
                            null,
                            new UpdateWrapper<FileExport>()
                                    .eq("id", e.getId())
                                    .eq("status", "GENERATING")
                                    .eq("retry_count", e.getRetryCount())
                                    .lt("next_retry_at", UtcTime.now())
                                    .set("status", "PENDING")
                                    .set("next_retry_at", UtcTime.now())
                                    .set("updated_at", UtcTime.now())
                                    .setSql("retry_count = retry_count + 1"));
        }
        return new PrintWorkReport(due.size(), recovered, due.size() - recovered, due.size() == budget.maxItems());
    }
}
