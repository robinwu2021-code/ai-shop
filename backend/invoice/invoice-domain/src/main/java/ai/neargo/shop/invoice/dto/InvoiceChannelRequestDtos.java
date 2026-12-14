package ai.neargo.shop.invoice.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

/**
 * 发票开通代办（台湾发票 P1 S14，IV3）：店长在 App 申请，运营代建账户、代录凭据、设为使用中，完成即开通。
 * 不设审核（提交人 ≠ 审核人那套），一张表 {@code ivc_channel_request}（n_service）。
 */
public final class InvoiceChannelRequestDtos {
    private InvoiceChannelRequestDtos() {}

    /** 代办状态：SUBMITTED 已提交 → PROCESSING 运营处理中 → DONE 已开通；或 REJECTED 驳回、CANCELLED 商家撤销。 */
    public static final String SUBMITTED = "SUBMITTED", PROCESSING = "PROCESSING", DONE = "DONE",
            REJECTED = "REJECTED", CANCELLED = "CANCELLED";

    /**
     * 店长提交代办；门店取当前门店。
     *
     * @param requestNo 客户端生成的幂等键：同键重提回原单
     * @param note      商家备注（已有厂商账号等），不要写密码
     */
    public record SubmitRequestCommand(
            @NotBlank @Size(max = 64) String requestNo,
            @NotBlank @Size(max = 32) String channelCode,
            @Size(max = 64) String contactName,
            @Size(max = 32) String contactPhone,
            @Size(max = 500) String note) {}

    /** 运营驳回；原因给商家看，必填。 */
    public record RejectCommand(@NotBlank @Size(max = 500) String merchantReason) {}

    /** 运营代商家建通道账户；带 requestNo 时把账户挂到这张代办单上（未认领的顺带认领）。 */
    public record OpsCreateAccountCommand(
            @NotBlank @Size(max = 64) String entityNo,
            @Size(max = 16) String regimeCode,
            @NotBlank @Size(max = 32) String channelCode,
            @Size(max = 64) String accountCode,
            @Size(max = 32) String requestNo) {}

    /** 运营代录凭据：与商家端第二步同一规则（核验通过即启用并设为使用中）。凭据不回显、不进日志与审计。 */
    public record OpsCredentialsCommand(
            @NotBlank @Size(max = 64) String entityNo,
            @NotBlank @Size(max = 128) String user,
            @NotBlank @Size(max = 256) String password,
            @Pattern(regexp = "[A-Fa-f0-9]{32}") String qrAesKeyHex,
            @Size(max = 32) String rangeNo,
            @PositiveOrZero Long expectedRouteVersion) {
        @Override public String toString() { return "OpsCredentialsCommand[redacted]"; }
    }

    public record OpsRequestQuery(
            @Pattern(regexp = "SUBMITTED|PROCESSING|DONE|REJECTED|CANCELLED") String status,
            @Size(max = 64) String entityNo,
            @Min(1) Integer page,
            @Min(1) @Max(100) Integer size) {}

    /**
     * @param accountNo    完成时关联的通道账户；运营代建后即写入
     * @param handlerNo    认领的运营人员
     * @param rejectReason 驳回原因（给商家看）
     * @param storeNo       送出门店（发票设置优化 S9：代办按主体，一个主体每家厂商一张进行中的单）
     * @param relatedStores 运营端列表：同主体同厂商其他代办单的送出门店（O1 合并显示）；其余场合为空
     */
    public record RequestView(
            String requestNo, String entityNo, String storeNo, String regimeCode, String channelCode,
            String contactName, String contactPhone, String note, String status, String accountNo,
            String handlerNo, String rejectReason, String createdBy, LocalDateTime createdAt,
            LocalDateTime updatedAt, java.util.List<String> relatedStores) {
        public RequestView(String requestNo, String entityNo, String storeNo, String regimeCode, String channelCode,
                String contactName, String contactPhone, String note, String status, String accountNo,
                String handlerNo, String rejectReason, String createdBy, LocalDateTime createdAt,
                LocalDateTime updatedAt) {
            this(requestNo, entityNo, storeNo, regimeCode, channelCode, contactName, contactPhone, note, status,
                    accountNo, handlerNo, rejectReason, createdBy, createdAt, updatedAt, java.util.List.of());
        }

        public RequestView withRelated(java.util.List<String> stores) {
            return new RequestView(requestNo, entityNo, storeNo, regimeCode, channelCode, contactName, contactPhone,
                    note, status, accountNo, handlerNo, rejectReason, createdBy, createdAt, updatedAt, stores);
        }
    }
}
