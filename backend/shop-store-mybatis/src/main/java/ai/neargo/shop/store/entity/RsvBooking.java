package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 一次预约占用：为哪张预约单或到店单占的、是否当前有效；预留、确认、释放是它的状态
 *
 * <p>表 {@code rsv_booking}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_booking")
public class RsvBooking extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 预约占用编号，业务唯一 */
    private String holdNo;

    /** 业务门店编号 */
    private String storeNo;

    /** 为哪类单占的：APPOINTMENT 预约单 / CHECK 到店单（开台台账） */
    private String sourceType;

    /** 预约单号或到店单号 */
    private String sourceNo;

    /** 是否为该单当前有效的占用：1 当前 / 0 已被改约替换或终止；同一来源单至多一条为 1 */
    private Integer isCurrent;

    /** 占用状态：HELD 已预留 / CONFIRMED 已确认 / IN_USE 使用中 / FINISHED 已结束 / RELEASED 已释放 / EXPIRED 预留过期 */
    private String status;

    /** 预留过期方式：LOCAL_TTL 到点自动释放 / SOURCE_COORDINATED 由来源单决定 */
    private String expirationPolicy;

    /** 预留截止时刻，确认后保留原值 */
    private LocalDateTime expiresAt;

    /** 占用方式：EXCLUSIVE 独占 / SHARED 拼用（如拼桌） */
    private String sharingMode;

    /** 占用座位数（桌台占用时填） */
    private Integer seats;

    /** 改约时被替换的旧占用编号 */
    private String replacesHoldNo;

    /** 改约后接替本占用的新占用编号 */
    private String replacedByHoldNo;

    /** 实际开始使用时间（到店开始服务或开台） */
    private LocalDateTime executionStartedAt;

    /** 实际结束使用时间 */
    private LocalDateTime endedAt;

    /** 终止原因：CANCELLED 取消 / RESCHEDULED 改约 / NO_SHOW 未到店 / EXPIRED 超时 / REJECTED 资源不可用 */
    private String terminationReason;

    /** 实际终止时刻 */
    private LocalDateTime terminatedAt;

    /** 当前占用的仲裁键：当前行等于来源编号，否则为空（取代 mch_booking_owner）（生成列，只读） */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String currentKey;
}
