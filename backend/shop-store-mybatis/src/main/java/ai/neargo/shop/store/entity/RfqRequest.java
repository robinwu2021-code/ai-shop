package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 求购：买家发布想买什么
 *
 * <p>表 {@code rfq_request}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rfq_request")
public class RfqRequest extends BaseEntity {

    /** 求购编号，业务唯一 */
    private String requestNo;

    /** 发起求购的买家编号 */
    private String ownerId;

    /** 需求所属自提点（小区），邻里求购的范围 */
    private String pickupNo;

    /** 求购标题 */
    private String title;

    /** 需求描述 */
    private String description;

    /** 参考图片地址，JSON 数组 */
    private String images;

    /** 期望购买份数 */
    private Integer expectCount;

    /** 发起人心理价位（分），可不填 */
    private Long budgetAmount;

    /** +1 意向人数（意向，不是订单），由关注表累计 */
    private Integer interestCount;

    /** 求购状态：COLLECTING 征集中 / QUOTED 已有报价 / LOCKED 已选定报价锁价 / CONFIRMED 已成团 / CLOSED 已关闭 */
    private String status;

    /** 选定的报价编号 */
    private String chosenQuoteNo;

    /** 锁定的单价快照（分） */
    private Long lockedPriceAmount;

    /** 选定报价转成的正式团编号，成团后回填 */
    private String groupNo;

    /** 征集截止时间（UTC） */
    private LocalDateTime endAt;
}
