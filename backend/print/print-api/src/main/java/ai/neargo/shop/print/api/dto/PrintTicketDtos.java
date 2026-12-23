package ai.neargo.shop.print.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import ai.neargo.shop.print.api.LocalPrintOutcome;
import ai.neargo.shop.print.api.LocalPrintReason;
import ai.neargo.shop.print.api.PrintJobKind;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** 收银端按单号看、要、补打小票，以及本机兜底打印回报（TDD-零售小票并入打印任务 §2.7）。 */
public final class PrintTicketDtos {
    private PrintTicketDtos() {}

    /**
     * 一份小票：一份打印事实和它唯一的打印请求。{@code requestStatus} 为空表示事实已冻结、打印中心还没接手；
     * {@code jobs} 按生成先后排，初打在前。{@code serviceTaskNo} 是单据内容里写的服务任务，按项出的单才有。
     */
    public record TicketVO(
            String scene,
            String sourceType,
            String factNo,
            Instant occurredAt,
            String requestNo,
            String requestStatus,
            String blockCode,
            List<TicketJobVO> jobs,
            @JsonInclude(JsonInclude.Include.NON_NULL) String serviceTaskNo) {
        public TicketVO {
            jobs = List.copyOf(Objects.requireNonNull(jobs, "jobs"));
        }
    }

    /** {@code status} 是投递阶段（PENDING、COMPLETED、FAILED…）；补打看 {@code parentJobNo}、{@code rootJobNo}。 */
    public record TicketJobVO(
            String jobNo,
            String jobKind,
            String status,
            String printerNo,
            String rootJobNo,
            String parentJobNo,
            String reprintReason,
            String requestedBy,
            String resultEvidence,
            Instant createdAt,
            Instant confirmedAt) {}

    /** {@code factNo} 只在这张单同一场景有多份事实时要传（比如退了几次款）。 */
    public record PrintTicketReq(
            @NotBlank @Size(max = 64) String sourceNo,
            @NotBlank @Size(max = 32) String scene,
            @Size(max = 32) String factNo) {}

    public record ReprintTicketReq(
            @NotBlank @Size(max = 64) String sourceNo,
            @NotBlank @Size(max = 32) String scene,
            @Size(max = 32) String factNo,
            @NotBlank @Size(max = 60) String reason,
            @Size(max = 32) String printerNo) {}

    /**
     * 本机打印回报。{@code localKey} 是收银机给这次打印起的键，同一台设备内唯一，重放靠它去重；
     * {@code kind} 只收 INITIAL、REPRINT，补打时 {@code reprintReason} 必填。
     */
    public record LocalPrintReportReq(
            @NotBlank @Size(max = 64) String sourceNo,
            @NotBlank @Size(max = 32) String scene,
            @Size(max = 32) String factNo,
            @NotBlank @Size(max = 64) String localKey,
            @NotBlank @Size(max = 64) String deviceId,
            @NotNull PrintJobKind kind,
            @NotNull LocalPrintReason reason,
            @NotNull Instant printedAt,
            @Size(max = 64) String printerName,
            @Size(max = 60) String reprintReason) {}

    /** {@code jobNo}：这次回报落在哪张任务上；没有任务时为空。 */
    public record LocalPrintReportVO(LocalPrintOutcome outcome, String jobNo) {}
}
