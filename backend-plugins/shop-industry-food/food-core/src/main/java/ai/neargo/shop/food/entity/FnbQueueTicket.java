package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** Reception queue source fact, distinct from order pickup numbers and table occupancy. */
@Getter
@Setter
@TableName("fnb_queue_ticket")
public class FnbQueueTicket extends BaseEntity {
    private String entityNo;
    private String ticketNo;
    /** 短号，如 A01；同店同营业日不重复。上线前取的号为空 */
    private String displayNo;
    private String storeNo;
    private LocalDate businessDate;
    private Integer partySize;
    private String contactRef;
    private String status;
    /** 第一次叫号的时间；再叫不改 */
    private LocalDateTime calledAt;
    /** 叫过几次，含第一次 */
    private Integer callCount;
    private LocalDateTime lastCalledAt;
    private String checkNo;
    private String requestKey;
    private String requestHash;
    private String seatRequest;
    private String seatActorNo;
    private String seatRequestHash;
}
