package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 对做过的一项服务的售后（TDD-美业售后与按量退）：退款或补做。只存申请内容与处理进度，谁批的、为什么没批只在轻量审批单上；
 * 资金事实在零售，这里留退款号。
 */
@Getter
@Setter
@TableName("bty_service_aftersale")
public class BtyServiceAftersale extends BaseEntity {
    /** 进度：APPLIED → REFUNDING → REFUNDED / REFUND_FAILED；APPLIED → REDO_PENDING → REDO_DONE；没批、不再处理 CLOSED。 */
    public static final String APPLIED = "APPLIED";
    public static final String REFUNDING = "REFUNDING";
    public static final String REFUND_FAILED = "REFUND_FAILED";
    public static final String REFUNDED = "REFUNDED";
    public static final String REDO_PENDING = "REDO_PENDING";
    public static final String REDO_DONE = "REDO_DONE";
    /** 没批，或没退成之后不再处理（{@link #getCloseReason()} 有值）。 */
    public static final String CLOSED = "CLOSED";
    /** 还要有人处理的。 */
    public static final Set<String> OPEN = Set.of(APPLIED, REFUNDING, REFUND_FAILED, REDO_PENDING);
    /** 同一项服务有这样的就不能再提；没退成的不挡，重试时重新核额度。 */
    public static final Set<String> BLOCKING = Set.of(APPLIED, REFUNDING, REDO_PENDING);

    /** 按金额退：不动零售的已退份数。 */
    public static final String BASIS_AMOUNT = "AMOUNT";
    /** 按份退：开了工一点没做的，零售因此知道这份不会再做。 */
    public static final String BASIS_LINE = "LINE";

    private String entityNo;
    private String storeNo;
    private String aftersaleNo;
    private String workOrderNo;
    private String taskNo;
    /** 要退款的零售门店订单；补做为空。 */
    private String storeOrderNo;
    /** 退款或补做，取值见 {@code ServiceAftersaleVO}。 */
    private String handling;
    private String reason;
    /** 照片的素材键（JSON 数组）。 */
    private String images;
    private String status;
    private String currency;
    private Long appliedAmount;
    private Long refundAmount;
    private Long refundedAmount;
    private String refundBasis;
    private Integer refundAttempt;
    private String refundNo;
    private String failureCode;
    /** 不再处理的原因；没批的原因在审批单上。 */
    private String closeReason;
    private LocalDateTime checkedAt;
    private LocalDateTime redoneAt;
    private String redoneBy;
    /** 补做排的那笔预约；还占不占着由 {@code RedoAppointments} 判断。 */
    private String redoAppointmentNo;
    private String requestKeyHash;
    private String payloadHash;

    /** 这张售后占着这一项多少钱：申请中按申请的算，退款中按同意的算，之后按实际退掉的算。 */
    public long held() {
        return switch (status) {
            case APPLIED -> appliedAmount;
            case REFUNDING -> refundAmount;
            default -> refundedAmount;
        };
    }
}
