package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 报价回复：商家对求购给出的价格
 *
 * <p>表 {@code rfq_quote}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rfq_quote")
public class RfqQuote extends BaseEntity {

    /** 报价编号，业务唯一 */
    private String quoteNo;

    /** 回应的求购编号 */
    private String requestNo;

    /** 报价商家经营主体编号 */
    private String entityNo;

    /** 报价单价（分） */
    private Long unitPriceAmount;

    /** 起订量 */
    private Integer minQty;

    /** 报价说明 */
    private String note;

    /** 报价有效期截止（UTC） */
    private LocalDateTime validUntil;

    /** 已修改报价的次数 */
    private Integer revisionCount;

    /** 是否被发起人选中：1 选中 / 0 未选中 */
    private Integer chosen;

    /** 报价状态：ACTIVE 有效 / WITHDRAWN 商家撤回 / BREACH 违约（平台判定，同时记一条商家违规） */
    private String status;
}
