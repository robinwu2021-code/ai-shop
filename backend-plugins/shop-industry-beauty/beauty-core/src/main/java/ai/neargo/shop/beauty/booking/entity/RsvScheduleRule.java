package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * 班表规则。每周规则（{@link #WEEKLY}）说哪些时段上班；请假（{@link #LEAVE}，按资源）与停约（{@link #CLOSED}，资源号为空表示整店）
 * 从里面扣掉一段：{@code valid_from}～{@code valid_to} 是首末日，起止分钟是每一天的时段，{@code weekday_mask} 为空。
 */
@Getter
@Setter
@TableName("rsv_schedule_rule")
public class RsvScheduleRule extends BaseEntity {
    /** 班表规则状态：在用、停用。 */
    public static final String ACTIVE = "ACTIVE";
    public static final String INACTIVE = "INACTIVE";
    /** 规则类型：每周班表、技师请假、整店停约。 */
    public static final String WEEKLY = "WEEKLY";
    public static final String LEAVE = "LEAVE";
    public static final String CLOSED = "CLOSED";
    private String entityNo;
    private String ruleNo;
    private String ruleType;
    private String resourceNo;
    private String storeNo;
    private String timezone;
    private Integer weekdayMask;
    private Integer startMinute;
    private Integer endMinute;
    private Integer endDayOffset;
    private LocalDate validFrom;
    private LocalDate validTo;
    private LocalDate localDate;
    private Integer available;
    private String intervals;
    private String reason;
    private String status;
}
