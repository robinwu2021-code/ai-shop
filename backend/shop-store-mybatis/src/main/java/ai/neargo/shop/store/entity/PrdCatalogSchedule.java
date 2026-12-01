package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 目录的生效时段：每周的售卖时段（周几、几点到几点）和按日期的例外，用类型区分
 *
 * <p>表 {@code prd_catalog_schedule}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_catalog_schedule")
public class PrdCatalogSchedule extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 时段编号 */
    private String scheduleNo;

    /** 所属目录阶段（原 menu_no） */
    private String catalogVersionNo;

    /** 类型：WEEKLY 每周时段 / EXCEPTION 按日期例外 */
    private String scheduleType;

    /** WEEKLY 时的周几，1 周一至 7 周日 */
    private Integer weekday;

    /** EXCEPTION 时的本地日期 */
    private LocalDate localDate;

    /** 例外方式：CLOSED 当日不售 / OPEN 当日按本行时段售卖 */
    private String exceptionMode;

    /** 开始时间 */
    private LocalTime startTime;

    /** 结束时间 */
    private LocalTime endTime;

    /** 跨日偏移：0 当日结束 / 1 次日结束 */
    private Integer endDayOffset;
}
