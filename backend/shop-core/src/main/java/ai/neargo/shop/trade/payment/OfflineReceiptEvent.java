package ai.neargo.shop.trade.payment;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * App 外收款记录的一步留痕：CREATE / CORRECT / VOID / REFUND，带前后值、原因与操作人。方式记对外的取值。
 *
 * <p>整组序列化进 {@code ord_payment.offline_history}，没有自己的表。已写入的旧记录带着这里的全部字段，
 * 删字段会让旧记录读不出来。
 */
@Getter
@Setter
public class OfflineReceiptEvent {
    public static final String CREATE = "CREATE";
    public static final String CORRECT = "CORRECT";
    public static final String VOID = "VOID";
    public static final String REFUND = "REFUND";

    private Long id;
    private String tenantNo;
    private String recordNo;
    private String action;
    private Long fromAmountMinor;
    private Long toAmountMinor;
    private String fromMethod;
    private String toMethod;
    private LocalDateTime fromReceivedAt;
    private LocalDateTime toReceivedAt;
    private String reason;
    private String actorNo;
    private LocalDateTime occurredAt;
    private LocalDateTime createdAt;
}
