package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 操作防重与留痕（行业库）：和业务写在同一个事务，同一对象、同一动作、同一请求只有一行。
 * 改点餐主数据的命令都写它；退菜的操作写交易库的 {@link FnbReturnAction}。
 */
@Getter
@Setter
@TableName("fnb_operation_receipt")
public class FnbOperationReceipt extends BaseEntity {
    private String entityNo;
    private String storeNo;
    private String operationNo;
    private String objectType;
    private String objectNo;
    private String action;
    private String requestNo;
    private String requestHash;
    private String resultHash;
    /** 要把原结果还给重送的请求时才存 */
    private String resultJson;
    private String operatorNo;
    private String reason;
}
