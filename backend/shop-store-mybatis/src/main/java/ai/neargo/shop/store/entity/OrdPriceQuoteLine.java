package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 报价行：每个订单行算出来的价
 *
 * <p>表 {@code ord_price_quote_line}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_price_quote_line")
public class OrdPriceQuoteLine extends BaseEntity {

    /** 报价行编号 */
    private String quoteLineNo;

    /** 所属报价编号 */
    private String quoteNo;

    /** 计价单元引用：同一行按阶梯拆分时的单元标识 */
    private String pricingUnitRef;

    /** 来源行号（购物车行或订单行） */
    private String sourceLineNo;

    /** 父来源行号（套餐子项指向套餐行） */
    private String parentSourceLineNo;

    /** 组成项引用（套餐组成、加料） */
    private String componentRef;

    /** 对应开票行引用 */
    private String invoiceLineRef;

    /** 商品编号 */
    private String goodsNo;

    /** SKU 编号 */
    private String skuNo;

    /** 行类型：GOODS 商品、FEE 费用、FREIGHT 运费、CARD 售卡、SERVICE 服务 */
    private String lineKind;

    /** 本计价单元覆盖的数量起点（阶梯价、第二件半价用） */
    private BigDecimal quantityStart;

    /** 本计价单元覆盖的数量终点 */
    private BigDecimal quantityEnd;

    /** 数量 */
    private BigDecimal quantity;

    /** 单价（分） */
    private Long unitPriceMinor;

    /** 原价金额（分） */
    private Long goodsMinor;

    /** 改价调整（分） */
    private Long priceAdjustmentMinor;

    /** 分到本行的活动优惠（分） */
    private Long activityDiscountMinor;

    /** 分到本行的用券优惠（分） */
    private Long couponDiscountMinor;

    /** 分到本行的人工优惠（分） */
    private Long manualDiscountMinor;

    /** 分到本行的积分抵扣（分） */
    private Long pointsDiscountMinor;

    /** 分到本行的抹零/免单（分） */
    private Long waiverMinor;

    /** 本行费用（分） */
    private Long feeMinor;

    /** 不含税净额（分） */
    private Long netMinor;

    /** 税额（分） */
    private Long taxMinor;

    /** 本行应收（分） */
    private Long receivableMinor;

    /** 本行以权益抵对价的金额（分） */
    private Long considerationOffsetMinor;

    /** 本行开票基数（分） */
    private Long invoiceBaseMinor;

    /** 税目分类 */
    private String taxClass;

    /** 本行参与/不参与各项优惠的资格判定快照 */
    private String eligibilitySnapshot;

    /** 来源行快照（品名、规格、价格） */
    private String sourceSnapshot;

    /** 显示顺序 */
    private Integer sortOrder;
}
