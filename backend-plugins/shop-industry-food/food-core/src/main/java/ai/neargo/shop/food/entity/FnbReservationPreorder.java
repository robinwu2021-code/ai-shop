package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 预约单预点的菜（行业库）。存菜、转单走 {@code FoodBusinessOperationsMapper}；送厨列表不加载点菜快照。 */
@Getter
@Setter
@TableName("fnb_reservation_preorder")
public class FnbReservationPreorder extends BaseEntity {
    private String entityNo;
    private String storeNo;
    private String preorderNo;
    private String reservationNo;
    private String activeReservationNo;
    private LocalDateTime cutoffAt;
    @com.baomidou.mybatisplus.annotation.TableField(select = false)
    private String selectionSnapshot;
    private String status;
    private String cartNo;
    private String batchNo;
    private String prepareActor;
    private String convertActor;
    private String conversionHash;
    private String conversionRequest;
    /** 自动送厨试过几次 */
    private Integer sendAttempts;
    /** 下次最早什么时候再试（UTC）；正在送的这一次也靠它占住。空 = 还没试过 */
    private LocalDateTime sendNextAt;
    private String sendError;
}
