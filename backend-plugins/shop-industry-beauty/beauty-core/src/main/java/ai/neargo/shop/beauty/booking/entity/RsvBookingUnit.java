package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 占用在某个桶上的一份单元（每个来源行一份）。 */
@Getter
@Setter
@TableName("rsv_booking_unit")
public class RsvBookingUnit extends BaseEntity {
    /** 单元状态：预留 → 确认 → 开工时消耗；没消耗的释放。 */
    public static final String HELD = "HELD";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String CONSUMED = "CONSUMED";
    public static final String RELEASED = "RELEASED";
    private String entityNo;
    private String unitNo;
    private String holdNo;
    private String storeNo;
    private String resourceNo;
    private String bucketNo;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private Integer qty;
    private String sourceLineRef;
    private String status;
    private LocalDateTime releasedAt;
    private LocalDateTime consumedAt;
}
