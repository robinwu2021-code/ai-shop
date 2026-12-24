package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 一条占用（hold）：同一来源同时只有一条 is_current=1（生成列 current_key 上的唯一键仲裁）。 */
@Getter
@Setter
@TableName("rsv_booking")
public class RsvBooking extends BaseEntity {
    /** 占用状态：预留 → 确认 → 使用中（第一项开工）→ 用完；没开工的释放或到期。 */
    public static final String HELD = "HELD";
    public static final String CONFIRMED = "CONFIRMED";
    public static final String IN_USE = "IN_USE";
    public static final String FINISHED = "FINISHED";
    public static final String RELEASED = "RELEASED";
    public static final String EXPIRED = "EXPIRED";
    /** 预留过期由来源单决定：同一请求里确认，确认失败当场释放（TDD-美业预约收口行业库 §2.11）。 */
    public static final String SOURCE_COORDINATED = "SOURCE_COORDINATED";
    private String entityNo;
    private String holdNo;
    private String storeNo;
    private String sourceType;
    private String sourceNo;
    private Integer isCurrent;
    private String status;
    private String expirationPolicy;
    private LocalDateTime expiresAt;
    private String sharingMode;
    private Integer seats;
    private String replacesHoldNo;
    private String replacedByHoldNo;
    private LocalDateTime executionStartedAt;
    private LocalDateTime endedAt;
    private String terminationReason;
    private LocalDateTime terminatedAt;
}
