package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * 班表：资源什么时候可约，每周规则与日期例外（请假、调班、临时歇业、加班）用类型区分
 *
 * <p>表 {@code rsv_schedule_rule}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_schedule_rule")
public class RsvScheduleRule extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 班表规则编号，业务唯一 */
    private String ruleNo;

    /** 规则类型：WEEKLY 每周规则 / LEAVE 请假 / SHIFT_SWAP 调班 / CLOSED 临时歇业 / OVERTIME 加班；后四种为日期例外 */
    private String ruleType;

    /** 适用资源编号；为空表示门店级（整店营业日历） */
    private String resourceNo;

    /** 作业门店编号 */
    private String storeNo;

    /** 业务时区 */
    private String timezone;

    /** 适用星期位图，星期一为 bit0 至星期日 bit6；仅 WEEKLY 用 */
    private Integer weekdayMask;

    /** 本地开始分钟（0–1439） */
    private Integer startMinute;

    /** 本地结束分钟 */
    private Integer endMinute;

    /** 结束跨午夜的天数偏移，0 当天 / 1 次日 */
    private Integer endDayOffset;

    /** 规则首个生效日（含） */
    private LocalDate validFrom;

    /** 规则最后生效日（含） */
    private LocalDate validTo;

    /** 例外日期（门店本地日期）；仅日期例外类型用 */
    private LocalDate localDate;

    /** 该时段是否可约：1 可约（如加班、例外营业）/ 0 不可约（如请假、歇业） */
    private Integer available;

    /** 例外日的多个受限时段数组（一天不止一段时用） */
    private String intervals;

    /** 例外原因说明（如病假、设备检修） */
    private String reason;

    /** 规则状态：ACTIVE 生效 / INACTIVE 停用 */
    private String status;
}
