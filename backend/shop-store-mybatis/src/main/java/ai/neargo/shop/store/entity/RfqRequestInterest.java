package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 求购的关注：谁对这条求购感兴趣
 *
 * <p>表 {@code rfq_request_interest}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rfq_request_interest")
public class RfqRequestInterest extends BaseEntity {

    /** 关注的求购编号 */
    private String requestNo;

    /** 表达意向的用户编号 */
    private String userNo;

    /** +1 时间（UTC） */
    private LocalDateTime at;
}
