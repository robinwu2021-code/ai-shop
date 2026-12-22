package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** 班表规则；引擎只用周规则（local_date 为空、weekday_mask 非空）。 */
@Getter
@Setter
@TableName("rsv_schedule_rule")
public class RsvScheduleRule extends BaseEntity {
    /** 班表规则状态：在用、停用。 */
    public static final String ACTIVE = "ACTIVE";
    public static final String INACTIVE = "INACTIVE";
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
