package ai.neargo.shop.trade.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * near-pay 告知的一笔多收付款与处理结果（TDD-多收付款通知接收 §4.1）。只供订单上显示：
 * 不是账，不参与实收、可退与汇总，退不退由支付侧处理。时间都是 UTC。
 */
@Getter
@Setter
@TableName("ord_payment_exception_notice")
public class OrdPaymentExceptionNotice extends BaseEntity {

    /** 原因：支付单关闭后才到账 */
    public static final String LATE = "LATE";
    /** 原因：同一支付单又付成一笔 */
    public static final String DUPLICATE = "DUPLICATE";
    /** 结果：已原路退回。结果为空是待处理 */
    public static final String RETURNED = "RETURNED";
    /** 结果：核对后不退 */
    public static final String IGNORED = "IGNORED";

    private String exceptionNo;
    private String kind;
    private String storeNo;
    private String bizType;
    private String bizNo;
    private String payOrderNo;
    private String paymentNo;
    private Long exceptionAmount;
    private String currency;
    private LocalDateTime detectedAt;
    private String result;
    private String refundNo;
    private LocalDateTime closedAt;
}
