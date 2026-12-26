package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Shared resource/deposit references remain references; this module does not invent hold authority. */
@Getter
@Setter
@TableName("fnb_reservation")
public class FnbReservation extends BaseEntity {
    private String entityNo;
    private String requestKey;
    private String requestHash;
    private String reservationNo;
    private String storeNo;
    private String resourceHoldNo;
    private String buyerNo;
    /** 预订人姓名（列名是早年起的） */
    private String contactRef;
    /** 可以清掉，所以空值也要写回去；更新一律是整行读出来再写 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String contactPhone;
    /** 预订备注；同电话，可以清掉 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String note;
    private Integer partySize;
    private LocalDateTime startAt;
    private LocalDateTime endAt;
    private String status;
    private String depositRef;
    /** 取消开桌后要写回空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String checkNo;
}
