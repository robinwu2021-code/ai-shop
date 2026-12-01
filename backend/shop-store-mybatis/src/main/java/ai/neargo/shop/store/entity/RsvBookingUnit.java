package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 占用的资源时段单元：占了哪个资源的哪一段
 *
 * <p>表 {@code rsv_booking_unit}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_booking_unit")
public class RsvBookingUnit extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 占用单元编号，业务唯一 */
    private String unitNo;

    /** 所属预约占用编号（rsv_booking） */
    private String holdNo;

    /** 门店编号 */
    private String storeNo;

    /** 占用的资源编号（技师、房间、设备或桌台）；门店级产能占用为空 */
    private String resourceNo;

    /** 占用的时段容量编号 */
    private String bucketNo;

    /** 所占时段开始（冗余自时段，便于按资源查日程） */
    private LocalDateTime startAt;

    /** 所占时段结束 */
    private LocalDateTime endAt;

    /** 占用份数（正整数） */
    private Integer qty;

    /** 对应来源单上的服务行或使用组 */
    private String sourceLineRef;

    /** 单元状态：HELD 预留 / CONFIRMED 确认 / CONSUMED 已使用 / RELEASED 已释放 */
    private String status;

    /** 实际释放时间 */
    private LocalDateTime releasedAt;

    /** 实际使用（核销）时间 */
    private LocalDateTime consumedAt;
}
