package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 分摊份额：一个分摊方案下每个付款人一行，记应付、已付、对应哪一笔收款
 *
 * <p>表 {@code ord_split_share}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_split_share")
public class OrdSplitShare extends BaseEntity {

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 分摊份额编号 */
    private String shareNo;

    /** 所属分摊方案编号 */
    private String planNo;

    /** 到店单号 */
    private String checkNo;

    /** 份额序号（第几位付款人） */
    private Integer seq;

    /** 付款人标签（如 1 号、张先生） */
    private String payerLabel;

    /** 对应同行人编号（按人分时） */
    private String attendeeNo;

    /** 付款人用户编号（已识别时） */
    private String userNo;

    /** 币种 */
    private String currency;

    /** 本份应付（分） */
    private Long dueMinor;

    /** 本份已付（分） */
    private Long paidMinor;

    /** 状态：UNPAID 未付、PARTIAL 部分已付、PAID 已付清、CANCELLED 已取消 */
    private String status;

    /** 对应的收款记录编号（ord_payment） */
    private String recordNo;

    /** 按菜品/项目分时本份承担的订单行及数量 */
    private String lineRefs;

    /** 付清时间 */
    private LocalDateTime paidAt;
}
