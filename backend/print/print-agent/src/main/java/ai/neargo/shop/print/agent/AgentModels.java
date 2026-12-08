package ai.neargo.shop.print.agent;

import ai.neargo.shop.print.api.*;

import java.time.*;

/** 代理本地模型：以 {@code attemptNo} 为键（Pocket《05-打印模块需求与设计》决定 P1–P2，不再有分发键、栅栏代数和租约令牌）。 */
public final class AgentModels {
    private AgentModels() {}

    /** 本地留存的一条投递；会话代数不落本地，新会话靠 {@code GET /attempts/{no}} 接着执行。 */
    public record LocalDispatch(
            String attemptNo,
            String jobNo,
            String printerNo,
            long connectionRevision,
            Instant leaseUntil,
            Instant executeBefore,
            PrintLayout layout,
            String documentHash,
            FrozenJson connection,
            ObservedPrintStatus status,
            String systemJobId,
            long revision,
            Instant receivedAt,
            Instant submittingAt,
            Instant finishedAt) {}

    /** 待回报的结果事件；按当前会话逐条回报，事件号去重。 */
    public record LocalEvent(
            String eventNo,
            String attemptNo,
            long sequence,
            ObservedPrintStatus status,
            PrintEvidenceLevel evidenceLevel,
            FrozenJson evidence,
            Instant occurredAt,
            Instant acknowledgedAt) {}

    public record QueueObservation(
            ObservedPrintStatus status,
            String systemJobId,
            boolean queueTerminated,
            boolean partialOutput,
            PrintEvidenceLevel evidenceLevel,
            FrozenJson evidence) {}
}
