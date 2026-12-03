package ai.neargo.shop.beauty.api.biz;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 无编号路径的写请求体（09-API设计 §0.6）：编号与原请求字段平铺在同一层 JSON，
 * 如 {@code {"appointmentNo":"A1","expectedRevision":3,"reason":"…"}}。
 * 编号之外的字段整体交给原请求记录解析，原记录的校验与「未知字段拒绝」照旧生效。
 */
public final class NoIdBodies {
    private NoIdBodies() { }

    /** 预约写操作：{@code appointmentNo} + 原请求。 */
    public static final class AppointmentTarget<B> {
        @NotBlank @Size(max = 32) private String appointmentNo;
        @Valid @JsonUnwrapped private B body;
        public String getAppointmentNo() { return appointmentNo; }
        public B getBody() { return body; }
    }

    /** 工单写操作：{@code workOrderNo} + 原请求。 */
    public static final class WorkOrderTarget<B> {
        @NotBlank @Size(max = 32) private String workOrderNo;
        @Valid @JsonUnwrapped private B body;
        public String getWorkOrderNo() { return workOrderNo; }
        public B getBody() { return body; }
    }

    /** 工单任务写操作：{@code workOrderNo}、{@code taskNo} + 原请求。 */
    public static final class WorkOrderTaskTarget<B> {
        @NotBlank @Size(max = 32) private String workOrderNo;
        @NotBlank @Size(max = 32) private String taskNo;
        @Valid @JsonUnwrapped private B body;
        public String getWorkOrderNo() { return workOrderNo; }
        public String getTaskNo() { return taskNo; }
        public B getBody() { return body; }
    }

    /** 临时顾客写操作：{@code guestNo} + 原请求。 */
    public static final class GuestTarget<B> {
        @NotBlank @Size(max = 32) private String guestNo;
        @Valid @JsonUnwrapped private B body;
        public String getGuestNo() { return guestNo; }
        public B getBody() { return body; }
    }

    /** 服务提交写操作：{@code submissionNo} + 原请求。 */
    public static final class SubmissionTarget<B> {
        @NotBlank @Size(max = 32) private String submissionNo;
        @Valid @JsonUnwrapped private B body;
        public String getSubmissionNo() { return submissionNo; }
        public B getBody() { return body; }
    }

    /** 操作恢复：原端点没有请求体，只带编号。 */
    public record OperationRef(@NotBlank @Size(max = 32) String operationNo) { }
}
