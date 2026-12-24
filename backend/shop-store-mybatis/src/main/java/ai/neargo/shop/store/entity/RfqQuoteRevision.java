package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 报价修订：每次改价留一行，C 端公示涨价
 *
 * <p>表 {@code rfq_quote_revision}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rfq_quote_revision")
public class RfqQuoteRevision extends BaseEntity {

    /** 被改价的报价编号 */
    private String quoteNo;

    /** 报价回应的求购编号 */
    private String requestNo;

    /** 报价商家经营主体编号 */
    private String entityNo;

    /** 改价前单价（分） */
    private Long fromPriceAmount;

    /** 改价后单价（分） */
    private Long toPriceAmount;

    /** 是否涨价：1 是 / 0 否；C 端公示涨价读它 */
    private Integer raised;

    /** 改价时间（UTC） */
    private LocalDateTime revisedAt;
}
