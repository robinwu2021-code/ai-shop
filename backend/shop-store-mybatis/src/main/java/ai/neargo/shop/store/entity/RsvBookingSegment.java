package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 预约的分段：中途换人、换资源
 *
 * <p>表 {@code rsv_booking_segment}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_booking_segment")
public class RsvBookingSegment extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 分段编号，业务唯一 */
    private String segmentNo;

    /** 所属预约占用编号（即 rsv_booking.hold_no） */
    private String occupationNo;

    /** 对应的服务需求（来源单上某一服务行），换人前后不变 */
    private String logicalDemandNo;

    /** 被本段接替的上一段编号；首段为空 */
    private String previousSegmentNo;

    /** 本段使用的资源编号 */
    private String resourceNo;

    /** 本段服务人员编号（资源为人员时） */
    private String personnelNo;

    /** 来源单上的使用组引用 */
    private String sourceGroupRef;

    /** 角色位（如主技师、助理、房间） */
    private String roleSlot;

    /** 本段占用份数 */
    private Integer qty;

    /** 开段时服务资格的快照（技能级别等） */
    private String qualificationJson;

    /** 换人或换资源的原因 */
    private String changeReason;

    /** 本段实际开始时间 */
    private LocalDateTime actualStartAt;

    /** 本段预计结束时间 */
    private LocalDateTime expectedEndAt;

    /** 本段实际结束时间 */
    private LocalDateTime actualEndAt;

    /** 用后清洁开始时间 */
    private LocalDateTime cleaningFrom;

    /** 计划清洁结束时间 */
    private LocalDateTime cleaningUntil;

    /** 清洁实际完成时间 */
    private LocalDateTime cleaningCompletedAt;
}
