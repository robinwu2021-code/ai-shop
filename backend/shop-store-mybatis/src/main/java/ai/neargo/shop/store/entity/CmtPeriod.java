package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 团购周期：截单时间、提货日
 *
 * <p>表 {@code cmt_period}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("cmt_period")
public class CmtPeriod extends BaseEntity {

    /** 团购周期编号，业务唯一 */
    private String periodNo;

    /** 所属团购活动编号 */
    private String activityNo;

    /** 商家经营主体编号，数据域锚点 */
    private String entityNo;

    /** 截单日（YYYY-MM-DD，市场时区） */
    private String periodDate;

    /** 截单时刻（UTC），提前截单时改写 */
    private LocalDateTime cutoffAt;

    /** 提货日（YYYY-MM-DD），写进订单的到货日 */
    private String pickupDate;

    /** 周期状态：OPEN 收单中 / SHORT 未达起订量待处理 / CONFIRMED 已成团 / CANCELLED 已取消 */
    private String status;

    /** SHORT 状态的处理截止时刻（UTC），过点商家未处理即自动取消；进入 SHORT 时按活动设置写死 */
    private LocalDateTime decideDeadline;

    /** SHORT 的处理人；SYSTEM 表示超时自动取消 */
    private String decidedBy;

    /** SHORT 处理时刻（UTC） */
    private LocalDateTime decidedAt;
}
