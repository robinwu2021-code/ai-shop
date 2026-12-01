package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 时段容量：某个资源某个时段还能约几个
 *
 * <p>表 {@code rsv_resource_bucket}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_resource_bucket")
public class RsvResourceBucket extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 时段容量编号，业务唯一 */
    private String bucketNo;

    /** 资源编号；门店级出餐产能时段为空 */
    private String resourceNo;

    /** 门店编号（门店级产能时段必填） */
    private String storeNo;

    /** 时段开始（UTC） */
    private LocalDateTime startAt;

    /** 时段结束（UTC，不含） */
    private LocalDateTime endAt;

    /** 该时段的下单截止时刻（餐饮预订出餐用） */
    private LocalDateTime orderCutoffAt;

    /** 该时段计划出餐或发出时刻 */
    private LocalDateTime dispatchAt;

    /** 容量计量单位：SLOT 次 / ORDER 单 / PORTION 份 */
    private String unit;

    /** 时段容量上限 */
    private Integer capacity;

    /** 已预留未确认的数量 */
    private Integer heldQty;

    /** 已确认占用的数量 */
    private Integer confirmedQty;

    /** 实际正在使用的数量 */
    private Integer occupiedQty;

    /** 清洁整理中的数量（用后暂不可约） */
    private Integer cleaningQty;

    /** 时段状态：OPEN 可约 / CLOSED 已关闭 */
    private String status;
}
