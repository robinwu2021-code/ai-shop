package ai.neargo.shop.trade.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/**
 * 订单行。**商品信息全部是下单时的快照**（标题/图/规格/单价），不是外键引用。
 *
 * <p>商品会改名、会换图、会调价、会下架。订单是一份历史凭证，
 * 引用当前商品意味着「三个月前买的东西，详情页显示的是今天的价格」。
 */
@Getter
@Setter
@TableName("ord_item")
public class OrdItem extends BaseEntity {

    @JsonProperty("subOrderNo") // D1b：字段已改名，JSON 名保留到所有端切换
    private String storeOrderNo;
    @JsonProperty("orderNo") // D1b：字段已改名，JSON 名保留到所有端切换
    private String payGroupNo;
    /** 行号，付清登记待交付时才补（{@code OrderLineDelivery}）；没登记过的行为空，认行仍用 id */
    private String lineNo;

    private String goodsNo;
    private String skuNo;

    private String title;
    private String cover;
    private String spec;

    /** 成交单价（分）——快照，不随商品调价变动。 */
    private Long price;
    private Integer qty;
    /** Exact source quantity for measured industry lines; qty remains compatible billing-unit count. */
    private BigDecimal saleQuantity;
    private String quantityUnit;
    private String sourceComponentRef;
    private Long amount;

    private String categoryType;

    /**
     * 下单时的<b>二级类目</b>快照。
     *
     * <p>与 {@link #categoryType} 是两件事：那个只有三档（标品/生鲜/服务），
     * 而积分规则按二级类目配 —— 生鲜里蔬菜和水果的毛利就不一样。
     *
     * <p><b>快照而不是发分时现查商品</b>：商品可以改类目，改完不该让历史订单的
     * 积分口径跟着变。事后查「这单当初为什么发 30 分」要能原样复现。
     *
     * <p>存量行为空：那些单的分早就发完了。
     */
    private String categoryNo;
    /** FRESH 按重计价：下单时锁定的标称克重。 */
    private Integer nominalGram;

    /** 是否已实际称重；未称重时差价恒为 0。 */
    private Boolean weighed;

    /** 赠品行：价格为 0、不参与计价。认不出来的话，按行退款会把赠品也退钱。 */
    private Boolean isGift;

    /** Selected new-model activity, retained independently of later rule edits. */
    private String activityNo;
    /** PRICE for paid-line price reductions; GIFT for actual zero-priced gift lines. */
    private String activityBenefitType;
    /** Actual benefit of this entire line; already reflected in price/amount, never deducted twice. */
    private Long activityBenefitMinor;


    /**
     * 本行称重差价（分）：正 = 补款，负 = 退款；未称重时为 0。
     *
     * <p>差价发生在**行**上（是哪个商品称少了），子单上那列是本子单各行的汇总。
     * 只有汇总的话，用户问「差价 −3.50 是哪个商品」时客服答不上来。
     */
    private Long weighAdjustMinor;

    // 订单服务 2.0（W1）：供货门店 + 发货归属 + 已发数量。向后兼容加列，现有逻辑不读。
    private String supplyStoreNo;
    private String shipmentNo;
    private Integer shippedQty;

    /** 分摊后的本行实付（含优惠 / 积分抵扣分摊，不含运费）—— 下单时落快照（V404）。存量为 0，读时现算 */
    private Long paidShareMinor;
    /** 旧库冻结的券分摊。普通订单投影兼容无此列的库，退款显式读取整行保留旧证据。 */
    @TableField(select = false)
    private Long couponShareMinor;
    /** 已退件数（V404） */
    private Integer refundedQty;
    /** 已退金额（V404） */
    private Long refundedMinor;

    /**
     * 订单行开票资料（V692，ADR-065）：四列全空 = 旧订单行，发票来源按原规则处理。
     * {@code lineKind} SKU / CUSTOM；{@code taxClass} STANDARD / ZERO_RATED / EXEMPT，NULL = 待补；
     * {@code invoiceDataSource} GOODS（建单时按商品资料冻结）/ STORE_ITEM / FILLED（建单后补填）。
     */
    private String lineKind;
    private String taxClass;
    private String invoiceName;
    private String invoiceDataSource;

    /**
     * 订单改造 V2：行业结帐汇总行的来源批次（餐饮 {@code fnb_order_batch.batch_no}），其余为空。
     * 不随实体查询读出（{@code select = false}）：没跑发布脚本 49 的库照常查订单行；只在有值时才写入。
     */
    @TableField(select = false)
    private String sourceBatchNo;

    /** 还要交给顾客几件：买的减去已退的。备货、发货、取货都按它算，只写这一处 */
    public int remainingQty() {
        return Math.max(0, (qty == null ? 0 : qty) - (refundedQty == null ? 0 : refundedQty));
    }

    public static final String LINE_SKU = "SKU";
    public static final String LINE_CUSTOM = "CUSTOM";
}
