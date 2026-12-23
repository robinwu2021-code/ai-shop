package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/** 退菜操作记录（交易库）：和退菜单写在同一个事务，同一张退菜单、同一动作、同一请求只有一行。 */
@Getter
@Setter
@TableName("fnb_return_action")
public class FnbReturnAction extends BaseEntity {
    private String entityNo;
    private String storeNo;
    private String operationNo;
    private String returnNo;
    private String action;
    private String requestNo;
    private String requestHash;
    private String resultHash;
    private String operatorNo;
    private String reason;
}
