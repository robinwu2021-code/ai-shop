package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Restaurant draft persisted in the original frozen V1 table. */
@Getter
@Setter
@TableName("fnb_check_cart")
public class FnbCheckCart extends BaseEntity {
    private String entityNo;
    private String cartNo;
    private String storeNo;
    private String checkNo;
    /** 桌台编号：只有先付店扫码、能用共用桌车的会话建车时才填；同一张桌同时只有一辆没关的（唯一键在库里） */
    private String tableNo;
    private String sessionNo;
    private String status;
    /** 锁住这辆车的下单请求；没在下单时为空 */
    private String submitRequestKey;
    private String buyerNo;
    private String orderSource;
    private String fulfillment;
    private LocalDateTime scheduledAt;
}
