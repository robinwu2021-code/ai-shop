package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 履约单：一张商家订单的一次交付，类型有发货、自提、堂食、服务
 *
 * <p>表 {@code ord_fulfillment}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_fulfillment")
public class OrdFulfillment extends BaseEntity {

    /** 履约单号 */
    private String fulfillmentNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 履约门店编号 */
    private String storeNo;

    /** 所属支付单号 */
    private String payGroupNo;

    /** 所属商家订单号 */
    private String storeOrderNo;

    /** 履约来源：SELF 自有、MEITUAN 等外部渠道 */
    private String sourceSystem;

    /** 触发履约的来源类型：SUB_ORDER 商家订单、VISIT 到店单、SERVICE_USE 卡项服务 */
    private String sourceType;

    /** 触发履约的来源编号 */
    private String sourceNo;

    /** 来源单据版本 */
    private Long sourceVersion;

    /** 办理交付的操作员编号（发货人、核销人） */
    private String actorNo;

    /** 核销码的摘要，用于校验顾客出示的码，不存明文 */
    private String verifyCodeHash;

    /** 状态：PENDING 待交付、DOING 交付中（已发货/出餐中）、DELIVERED 已交付、FAILED 失败、CANCELLED 已取消 */
    private String status;

    /** 交付时库存扣减回执 */
    private String inventoryReceiptJson;

    /** 失败原因码 */
    private String errorCode;

    /** 履约类型：EXPRESS 发货、SELF_DELIVERY 自送、PICKUP 门店自提、GROUP_PICKUP 邻里自提、DINE_IN 堂食上齐、SERVICE 服务完成 */
    private String fulfillmentKind;

    /** 交付指令快照（交付哪些行、多少数量） */
    private String commandSnapshot;

    /** 外部平台的配送/履约单号 */
    private String externalFulfillmentRef;

    /** 外部平台回传的履约阶段：ACCEPTED 接单、RIDER_ASSIGNED 骑手已接、PICKED 已取货、DELIVERED 已送达 */
    private String stage;

    /** 骑手/轨迹凭据引用 */
    private String riderRef;

    /** 快递公司编码 */
    private String expressCompany;

    /** 快递单号 */
    private String expressNo;

    /** 自提点编号 */
    private String pickupNo;

    /** 自提点名称快照（如 3 幢老王家） */
    private String pickupName;

    /** 自提点地址快照 */
    private String pickupAddress;

    /** 约定取货时段 */
    private String pickupTimeSlot;

    /** 货品到达自提点（批次签收）时间，签收前不许核销 */
    private LocalDateTime arrivedAt;

    /** 核销方式：CODE 取货码、SCAN 扫码、MANUAL 人工确认、PROXY 代核销 */
    private String verifyType;

    /** 核销人编号 */
    private String verifiedBy;

    /** 实际交付完成时间 */
    private LocalDateTime deliveredAt;

    /** 渠道履约证据（原渠道履约关联与证据账本） */
    private String evidenceJson;
}
