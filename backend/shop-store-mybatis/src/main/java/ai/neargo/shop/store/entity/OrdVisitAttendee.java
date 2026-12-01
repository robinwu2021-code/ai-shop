package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 同行人：一张到店单上的每个人或每个座位，成人或儿童；可以先只有座位标签、没有具体的人
 *
 * <p>表 {@code ord_visit_attendee}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_visit_attendee")
public class OrdVisitAttendee extends BaseEntity {

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 同行人编号 */
    private String attendeeNo;

    /** 所属到店单号 */
    private String checkNo;

    /** 座位号 */
    private String seatNo;

    /** 座位标签（如 1 号位、A 座），可先于具体的人存在 */
    private String label;

    /** 临时顾客引用 */
    private String guestRef;

    /** 已识别为平台用户时的用户编号 */
    private String userNo;

    /** 人员类别：ADULT 成人、CHILD 儿童、INFANT 婴幼儿、SENIOR 长者 */
    private String personClass;

    /** 本人使用的会员卡/权益卡编号（卡在会员营销库） */
    private String memberCardNo;

    /** 状态：WAIT 待入场、IN 在场、LEFT 已离场、VOID 已作废 */
    private String status;

    /** 已入场次数（自助餐按次限制） */
    private Integer entryCount;

    /** 入场时间 */
    private LocalDateTime enteredAt;

    /** 离场时间 */
    private LocalDateTime leftAt;
}
