package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 储值充值单。时间列一律 UTC。 */
@Getter
@Setter
@TableName("sv_recharge")
public class SvRecharge extends BaseEntity {
    public static final String WAIT_COLLECTION = "WAIT_COLLECTION";
    /** 店员已确认收到钱：从这里起只往前做，不能取消 */
    public static final String SUBMITTED = "SUBMITTED";
    public static final String CREDITED = "CREDITED";
    public static final String CANCELLED = "CANCELLED";
    /** 余额已扣回，收款还没冲正 */
    public static final String REVERSING = "REVERSING";
    public static final String REVERSED = "REVERSED";

    private String rechargeNo;
    private String requestId;
    private String payloadHash;
    private String planNo;
    private String planTitle;
    private String customerNo;
    private String entityNo;
    private String storeNo;
    private String storeName;
    private String currency;
    private Long principalAmount;
    private Long bonusAmount;
    private String status;
    private String collectionMethod;
    private Long actualAmount;
    private String collectionNote;
    private String collectionDeviceNo;
    private String paymentRecordNo;
    private String operatorNo;
    private String receivedBy;
    private LocalDateTime receivedAt;
    private LocalDateTime creditedAt;
    private LocalDateTime cancelledAt;
    private String reversedBy;
    private LocalDateTime reversedAt;
    private String closeReason;
}
