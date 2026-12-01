package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 到货批次：一个自提点一天的到货，团长按批次收货
 *
 * <p>表 {@code cmt_arrival_batch}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("cmt_arrival_batch")
public class CmtArrivalBatch extends BaseEntity {

    /** 到货批次号，业务唯一 */
    private String batchNo;

    /** 到达的自提点编号 */
    private String pickupNo;

    /** 目的社区编号，平台跨社区调度时的主筛项 */
    private String communityNo;

    /** 到货日（YYYY-MM-DD），按天分批的自然键 */
    private String arriveDate;

    /** 计划到货时间戳（毫秒）；一天可能早晚两车 */
    private Long planArriveAt;

    /** 车次或司机标识，一期人工填写 */
    private String vehicle;

    /** 本批到货总件数 */
    private Integer totalQty;

    /** 批次状态，有序推进不许跳步：PLANNED 计划中 / DISPATCHED 已发车 / ARRIVED 已到货 / SIGNED 团长已签收 */
    private String status;

    /** 团长签收时间戳（毫秒） */
    private Long receivedAt;

    /** 签收人（团长）编号 */
    private String receivedBy;
}
