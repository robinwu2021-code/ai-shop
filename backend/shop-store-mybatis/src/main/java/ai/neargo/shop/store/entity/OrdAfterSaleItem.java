package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 售后行：退哪一行、退几份、退多少钱；带行业扩展
 *
 * <p>表 {@code ord_after_sale_item}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_after_sale_item")
public class OrdAfterSaleItem extends BaseEntity {

    /** 所属售后单号 */
    private String afterSaleNo;

    /** 所属商家订单号 */
    private String storeOrderNo;

    /** 订单行（ord_item.id） */
    private Long itemId;

    /** 本次退的件数 */
    private Integer qty;

    /** 本行本次退款额（分） */
    private Long refundMinor;

    /** 退的是套餐里哪一个组成项（ord_item_component） */
    private String componentNo;

    /** 按小数计的退/改数量（称重、按份的行用它，件数行与 qty 一致） */
    private BigDecimal quantity;

    /** 数量单位 */
    private String unit;

    /** 售后行类型：GOODS 商品、FEE 费用调整 */
    private String lineKind;

    /** 实物处置：CANCEL 未做撤单、LOSS 已做报损、KEEP 顾客留用、REMAKE 重做、RESTOCK 退回入库 */
    private String disposition;

    /** 本行应收减少（分） */
    private Long receivableReductionMinor;

    /** 本行不含税净额减少（分） */
    private Long netReductionMinor;

    /** 本行税额减少（分） */
    private Long taxReductionMinor;

    /** 因减量引起的费用调整（分），如按人数计的服务费 */
    private Long feeAdjustMinor;

    /** 本行可退上限（分） */
    private Long refundCeilingMinor;

    /** 外部渠道售后行号 */
    private String externalLineRef;

    /** 本行本次退回的券额（分）：分到本行的券额按已退件数累计取整，补贴结算与对账用 */
    private Long couponReturnMinor;
}
