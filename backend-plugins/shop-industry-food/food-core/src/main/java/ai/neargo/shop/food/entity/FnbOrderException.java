package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 要店员处理的点单异常（行业库）：同一来源一行，处理后留作历史。 */
@Getter
@Setter
@TableName("fnb_order_exception")
public class FnbOrderException extends BaseEntity {
    private String entityNo;
    private String storeNo;
    private String exceptionNo;
    private String kind;
    private String sourceNo;
    /** 后付整张结账单被退款时为空 */
    private String batchNo;
    private String checkNo;
    private String tableNo;
    private String status;
    private String detailJson;
    private String resolution;
    private String returnNo;
    private String handledBy;
    private LocalDateTime handledAt;
    private String handledReason;
}
