package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 实际使用段：到店开始写入，服务结束补 actual_end_at；清洁段同样占容量。 */
@Getter
@Setter
@TableName("rsv_booking_segment")
public class RsvBookingSegment extends BaseEntity {
    private String entityNo;
    private String segmentNo;
    private String occupationNo;
    private String logicalDemandNo;
    private String previousSegmentNo;
    private String resourceNo;
    private String personnelNo;
    private String sourceGroupRef;
    private String roleSlot;
    private Integer qty;
    private String qualificationJson;
    private String changeReason;
    private LocalDateTime actualStartAt;
    private LocalDateTime expectedEndAt;
    private LocalDateTime actualEndAt;
    private LocalDateTime cleaningFrom;
    private LocalDateTime cleaningUntil;
    private LocalDateTime cleaningCompletedAt;
}
