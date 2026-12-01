package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 订单行组成：这一行选了套餐里的哪几样、加了什么料
 *
 * <p>表 {@code ord_item_component}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_item_component")
public class OrdItemComponent extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 组成项编号 */
    private String componentNo;

    /** 所属订单行号（ord_item.line_no） */
    private String foodLineNo;

    /** 套餐选择组编号（如“主食任选一”） */
    private String choiceNo;

    /** 组成项对应的 SKU 编号 */
    private String skuNo;

    /** 展开数量 */
    private BigDecimal qty;

    /** 下单时的选择快照：名称、单位、组合规则 */
    private String selectionSnapshot;

    /** 组成类型：PACKAGE_ITEM 套餐子项、SPEC_VALUE 规格值（如辣度）、MODIFIER 加料/口味 */
    private String componentKind;

    /** 来源组件引用，嵌套套餐时指向上级组成项 */
    private String sourceComponentRef;

    /** 规格值或加料定义的编号 */
    private String sourceNo;

    /** 本组成项带来的加价（分），无加价为 0 */
    private Long extraPriceMinor;
}
