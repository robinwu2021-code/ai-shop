package ai.neargo.shop.trade.order.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.Setter;

/** 售后行（V404）：一张售后单退的是哪几行、各几件、各多少钱。 */
@Getter
@Setter
@TableName("ord_after_sale_item")
public class OrdAfterSaleItem extends BaseEntity {

    /** 退回来能再卖，加回库存 */
    public static final String RESTOCK = "RESTOCK";
    /** 退回来不能再卖，不加回库存 */
    public static final String LOSS = "LOSS";

    private String afterSaleNo;
    @JsonProperty("subOrderNo") // D1b：字段已改名，JSON 名保留到所有端切换
    private String storeOrderNo;
    /** 订单行 ord_item.id */
    private Long itemId;
    private Integer qty;
    /** 本行本次退款额（商家核定 / 协商后按比例分回） */
    private Long refundMinor;
    /** 此次结案实际退件对应的原券优惠。 */
    private Long couponReturnMinor;
    /** 收到退货时定的去向：{@link #RESTOCK} 或 {@link #LOSS}；空 = 没有逐件定过 */
    private String disposition;
}
