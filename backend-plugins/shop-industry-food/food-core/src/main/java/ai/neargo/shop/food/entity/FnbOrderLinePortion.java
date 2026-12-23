package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** 菜品行分出的一份（行业库）：各自归一桌、各自能赠送。没分过的菜没有行。 */
@Getter
@Setter
@TableName("fnb_order_line_portion")
public class FnbOrderLinePortion extends BaseEntity {
    public static final String ACTIVE = "ACTIVE";
    /** 又拆过，已换成新的两份 */
    public static final String REPLACED = "REPLACED";

    private String entityNo;
    private String storeNo;
    private String portionNo;
    private String batchNo;
    private String foodLineNo;
    /** 现在归哪张预点单 */
    private String checkNo;
    /** 分出来时还剩的件数；之后退掉的不减 */
    private BigDecimal qty;
    private Long lineAmount;
    private String currency;
    private String status;
    private String fromPortionNo;
    private String operationNo;
}
