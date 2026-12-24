package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Core-owned activity facts; pay assets remain outside this persistence boundary. */
@Getter
@Setter
@TableName("pmt_reservation")
public class PmtActivityReservation extends BaseEntity {
    /** 次卡售卖：建单占名额，付清后转为发放，没付款就取消的释放 */
    public static final String ENT_SALE = "ENT_SALE";
    public static final String RESERVED = "RESERVED";
    public static final String MOVED = "MOVED";
    public static final String RELEASED = "RELEASED";

    private String reservationNo;
    private String reservationType;
    private String sourceType;
    private String sourceNo;
    private String sourceSnapshot;
    private String quotaNo;
    private String sourceKey;
    private String activityNo;
    private String versionNo;
    private String templateNo;
    private String templateVersionNo;
    private String tierNo;
    private String userNo;
    private String entityNo;
    private String storeNo;
    private String currency;
    private Integer quotaUnits;
    private Long budgetAmount;
    private String status;
    private String permitSnapshot;
    private String payloadHash;
    private LocalDateTime deadline;
    private String grantNo;
    private String payFactNo;
}
