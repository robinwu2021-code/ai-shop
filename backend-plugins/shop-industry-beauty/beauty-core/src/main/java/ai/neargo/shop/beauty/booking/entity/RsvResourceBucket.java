package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 资源五分钟一格的容量桶；held_qty、confirmed_qty 必须等于桶内对应状态单元的合计。 */
@Getter
@Setter
@TableName("rsv_resource_bucket")
public class RsvResourceBucket extends BaseEntity {
    /** 桶状态：可约、关闭。 */
    public static final String OPEN = "OPEN";
    public static final String CLOSED = "CLOSED";
    private String entityNo;
    private String bucketNo;
    private String resourceNo;
    private String storeNo;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private LocalDateTime orderCutoffAt;
    private LocalDateTime dispatchAt;
    private String unit;
    private Integer capacity;
    private Integer heldQty;
    private Integer confirmedQty;
    private Integer occupiedQty;
    private Integer cleaningQty;
    private String status;
}
