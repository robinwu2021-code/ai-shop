package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 到店单行归属：订单行属于哪张到店单；保留变更，支持合并和拆分
 *
 * <p>表 {@code ord_visit_line}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_visit_line")
public class OrdVisitLine extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 归属记录编号 */
    private String membershipNo;

    /** 到店单号 */
    private String checkNo;

    /** 该行来自的下单批次（即商家订单号） */
    private String batchNo;

    /** 订单行号（ord_item.line_no） */
    private String foodLineNo;

    /** 该行原属的座位/同行人编号 */
    private String sourceSeatNo;

    /** 归属到本到店单的数量（拆单时可部分归属） */
    private BigDecimal qty;

    /** 数量单位 */
    private String unit;

    /** 造成本次归属的操作号（下单、并台、转台、拆单） */
    private String operationNo;

    /** 归属生效时间 */
    private LocalDateTime attachedAt;

    /** 归属结束时间；空表示当前有效 */
    private LocalDateTime detachedAt;
}
