package ai.neargo.shop.print.api.dto;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintAgentDtos.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintExportDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintMonitorDtos.*;
import ai.neargo.shop.print.api.dto.PrintSimulationDtos.*;

import java.math.*;
import java.time.*;
import java.util.*;

public final class PrintProtocolDtos {
    private PrintProtocolDtos() {}

    /** 一条已领取的投递：文档、连接、租约到期与执行截止。 */
    public record ClaimedAttempt(
            String attemptNo,
            String jobNo,
            String printerNo,
            long connectionRevision,
            Instant leaseUntil,
            Instant executeBefore,
            PrintLayout layout,
            String documentHash,
            FrozenJson connection,
            boolean cancelRequested) {}

    public record PrinterObservation(
            String printerNo,
            long connectionRevision,
            Instant observedAt,
            PrinterHealthStatus health,
            FrozenJson capabilitySummary) {}

    public record DiscoveredPrinter(String physicalRegistrationRef, String queueName) {}

    /** 心跳顺延后的租约。 */
    public record LeaseGrant(String attemptNo, Instant leaseUntil) {}

    public record DeviceEnrollReq(
            String agentNo,
            String enrollmentCode,
            String clientPublicKey,
            String platform,
            String softwareVersion) {}

    public record DeviceEnrollVO(String agentNo, String sealedCredential, int credentialVersion) {}

    public record DeviceOpenSessionReq(String softwareVersion, Long previousSessionEpoch) {}

    public record DeviceOpenSessionVO(
            long sessionEpoch, int heartbeatIntervalSeconds, Instant serverTime) {}

    public record DeviceHeartbeatReq(
            long sessionEpoch,
            List<PrinterObservation> printers,
            int localPendingCount,
            List<DiscoveredPrinter> discoveredPrinters) {
        public DeviceHeartbeatReq {
            discoveredPrinters =
                    discoveredPrinters == null ? List.of() : List.copyOf(discoveredPrinters);
            printers = List.copyOf(Objects.requireNonNull(printers, "printers"));
        }
    }

    /** 待探测的本地打印机：观测要带同一连接版本回报，连接配置里有队列名。 */
    public record ProbeTarget(String printerNo, long connectionRevision, FrozenJson connection) {}

    /**
     * 心跳回复。{@code probes}：健康原因为 PROBE_REQUESTED 的打印机（带连接版本与连接配置），代理探测后在下一次心跳的观测里回报；
     * {@code cancelAttemptNos}：任务已请求取消、投递未终结，代理停打后用结果接口报 CANCELLED。
     */
    public record DeviceHeartbeatVO(
            boolean accepted,
            Instant serverTime,
            boolean revoked,
            List<LeaseGrant> leases,
            List<ProbeTarget> probes,
            List<String> cancelAttemptNos) {
        public DeviceHeartbeatVO {
            leases = List.copyOf(Objects.requireNonNull(leases, "leases"));
            probes = List.copyOf(Objects.requireNonNull(probes, "probes"));
            cancelAttemptNos = List.copyOf(Objects.requireNonNull(cancelAttemptNos, "cancelAttemptNos"));
        }
    }

    public record DeviceClaimReq(
            long sessionEpoch, List<String> printerNos, int maxJobs, int waitSeconds) {
        public DeviceClaimReq {
            printerNos = List.copyOf(Objects.requireNonNull(printerNos, "printerNos"));
        }
    }

    public record DeviceClaimVO(List<ClaimedAttempt> attempts) {
        public DeviceClaimVO {
            attempts = List.copyOf(Objects.requireNonNull(attempts, "attempts"));
        }
    }

    /** {@code executable}：仍由本代理持有、租约未过期、未要求取消。 */
    public record DeviceAttemptVO(
            ClaimedAttempt attempt, String status, boolean executable, boolean cancelRequested) {}

    /** 一条结果事件；{@code eventNo} 是代理本地事件号，服务端按它去重。 */
    public record DeviceResultReq(
            long sessionEpoch,
            String eventNo,
            long sequence,
            ObservedPrintStatus status,
            PrintEvidenceLevel evidenceLevel,
            String providerJobId,
            Instant occurredAt,
            FrozenJson details) {}

    /** {@code status}：ACK 已采纳 / DUPLICATE 重复 / CONFLICT 冲突 / REJECTED 拒绝。 */
    public record DeviceResultVO(String eventNo, String status) {}
}
