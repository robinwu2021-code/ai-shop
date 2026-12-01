package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 资源：可以被预约的东西——技师、房间、设备、桌台
 *
 * <p>表 {@code rsv_resource}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_resource")
public class RsvResource extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 资源编号，业务唯一 */
    private String resourceNo;

    /** 物理资源所在门店；人员（STAFF）可跨店，为空 */
    private String storeNo;

    /** 资源类型：STAFF 人员（技师）/ ROOM 房间 / SEAT 座位或桌台 / DEVICE 设备 */
    private String resourceType;

    /** STAFF 类型对应的人员编号 */
    private String personnelNo;

    /** 资源名称 */
    private String name;

    /** 同一时段可并发占用的上限 */
    private Integer capacity;

    /** 资源状态：ACTIVE 可约 / SUSPENDED 暂停 */
    private String status;

    /** 当前未定结束时间的独占占用（指向 rsv_booking 的占用号），如桌台开台未结束 */
    private String openOccupationNo;
}
