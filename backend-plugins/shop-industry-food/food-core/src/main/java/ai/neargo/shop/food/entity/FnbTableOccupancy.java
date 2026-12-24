package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Restaurant reception fact; never owns retail money or inventory. */
@Getter
@Setter
@TableName("fnb_table_occupancy")
public class FnbTableOccupancy extends BaseEntity {
    public static final String CHECK = "CHECK";
    public static final String PREPAY = "PREPAY";

    private String entityNo;
    private String occupancyNo;
    private String tableNo;
    /** 先付后吃的占用没有预点单，为空。 */
    private String checkNo;
    /** 谁占的：{@link #CHECK} 或 {@link #PREPAY}。 */
    private String sourceKind;
    /** 预点单编号，或先付的第一张批次编号。 */
    private String sourceNo;
    private Integer seats;
    private LocalDateTime startedAt;
    private LocalDateTime endedAt;
    /** 结束原因，进行中为空：CLEARED、MOVED、RELEASED、EXPIRED、COMPENSATED。 */
    private String endReason;
    private String resourceClaimNo;
    private String sharingMode;
}
