package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 订单行：买了什么、单价、数量、金额、已发已退；带商品快照和行业扩展
 *
 * <p>表 {@code ord_item}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_item")
public class OrdItem extends BaseEntity {

    /** 所属商家订单号 */
    private String storeOrderNo;

    /** 所属支付单号；先吃后付未结账时为空 */
    private String payGroupNo;

    /** 商品编号 */
    private String goodsNo;

    /** SKU 编号 */
    private String skuNo;

    /** 下单时品名快照，不随商品改名变动 */
    private String title;

    /** 下单时商品主图快照 */
    private String cover;

    /** 下单时规格描述快照 */
    private String spec;

    /** 下单时成交单价快照（分） */
    private Long price;

    /** 购买件数 */
    private Integer qty;

    /** 行金额（分）= 单价 × 件数 */
    private Long amount;

    /** 商品种类（下单时的快照）：NORMAL 普通商品、FRESH 生鲜、SERVICE 服务、CARD 卡、VIRTUAL 虚拟商品；没有商品的行为空 */
    private String categoryType;

    /** 标称克重：生鲜按重计价时下单锁定的重量 */
    private Integer nominalGram;

    /** 是否已实际称重：1 是、0 否 */
    private Integer weighed;

    /** 是否赠品行：1 是（价格为 0、不参与计价）、0 否 */
    private Integer isGift;

    /** 本行称重差价（分）：正为补款、负为退款 */
    private Long weighAdjustMinor;

    /** 下单时二级类目快照，积分按类目发放时读它 */
    private String categoryNo;

    /** 供货门店编号 */
    private String supplyStoreNo;

    /** 归属发货单号，发货后写入 */
    private String shipmentNo;

    /** 已发数量 */
    private Integer shippedQty;

    /** 分摊后本行实付（分，含优惠与积分抵扣分摊，不含运费） */
    private Long paidShareMinor;

    /** 已退件数 */
    private Integer refundedQty;

    /** 已退金额（分） */
    private Long refundedMinor;

    /** 成交数量（支持小数，如按斤、按份） */
    private BigDecimal saleQuantity;

    /** 成交数量单位 */
    private String quantityUnit;

    /** 来源组件引用：套餐展开或渠道组合品时指向父级组件 */
    private String sourceComponentRef;

    /** 命中的营销活动编号（活动定义在会员营销库） */
    private String activityNo;

    /** 活动优惠类型：DISCOUNT 折扣、REDUCE 立减、SPECIAL_PRICE 特价、GIFT 赠品 */
    private String activityBenefitType;

    /** 本行活动优惠金额（分） */
    private Long activityBenefitMinor;

    /** 行类型：GOODS 商品、FEE 费用（服务费、餐位费）、CARD 售卡、SERVICE 服务 */
    private String lineKind;

    /** 税目分类 */
    private String taxClass;

    /** 开票品名 */
    private String invoiceName;

    /** 开票数据来源：GOODS 商品资料、MANUAL 人工指定 */
    private String invoiceDataSource;

    /** 订单行号：业务上引用本行用（替代以自增 id 引用） */
    private String lineNo;

    /** 客户端提交时的行号，用于对回客户端 */
    private String clientLineRef;

    /** 外部渠道订单的行号 */
    private String externalLineRef;

    /** 外部渠道父行号（组合品子行指向父行） */
    private String parentExternalLineRef;

    /** 行业扩展：餐饮的座位号、道次、口味/套餐版本；美业的服务时长；卡项的模板版本与权益规则快照等 */
    private String industryExt;

    /** 本行承担的券抵扣（分），下单时写定；没用券或旧单为空 */
    private Long couponShareMinor;

    /** 来源批次：行业结帐汇总行来自哪一次加菜（餐饮 fnb_order_batch.batch_no，订单改造 V2）；其余为空 */
    private String sourceBatchNo;
}
