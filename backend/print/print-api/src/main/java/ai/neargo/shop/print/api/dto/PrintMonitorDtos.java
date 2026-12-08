package ai.neargo.shop.print.api.dto;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintAgentDtos.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintExportDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;
import ai.neargo.shop.print.api.dto.PrintSimulationDtos.*;

import java.math.*;
import java.time.*;
import java.util.*;

public final class PrintMonitorDtos {
    private PrintMonitorDtos() {}

    public record GetHealthQuery(String storeNo) {}

    public record GetHealthVO(
            long activePrinters,
            long pendingJobs,
            long unknownJobs,
            long blockedRequests,
            Instant asOf) {}

    /**
     * 告警由状态算出（Pocket《05》6.4、第十五节 R5），不建告警表。告警键＝类型＋对象号；
     * 级别 CRITICAL 紧急 / WARN 一般 / INFO 提示；{@code since} 为对象进入该状态的时刻（按行的更新时间）；
     * {@code revision} 为对象的行版本，确认时回传；{@code acknowledgeable} 表示能否在告警上直接确认。
     */
    public record AlertVO(
            String alertKey,
            String alertType,
            String severity,
            String targetType,
            String targetNo,
            String storeNo,
            Instant since,
            Long revision,
            boolean acknowledgeable) {}

    public record ListAlertsQuery(String storeNo, String severity) {}

    /** 确认：失败／结果未知／过期的任务改为已放弃（{@code resolution_status=ABANDONED}），按行版本条件更新。 */
    public record AcknowledgeAlertReq(Long expectedRevision, String reason) {}

    public record OpsReconcileReq(
            String tenantNo,
            String entityNo,
            String storeNo,
            String sourceKind,
            Instant from,
            Instant to,
            boolean dryRun,
            String reason) {}

    public record OpsGetFleetHealthQuery(String tenantNo, String entityNo, String storeNo) {}

    public record FleetHealthVO(List<GetHealthVO> stores, Instant asOf) {
        public FleetHealthVO {
            stores = List.copyOf(Objects.requireNonNull(stores, "stores"));
        }
    }

    public record OpsListAlertsQuery(
            String tenantNo, String entityNo, String storeNo, String severity) {}
}
