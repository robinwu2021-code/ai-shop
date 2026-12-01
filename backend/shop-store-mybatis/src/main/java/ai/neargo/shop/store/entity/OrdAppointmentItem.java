package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 预约内容：预约的内容
 *
 * <p>表 {@code ord_appointment_item}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_appointment_item")
public class OrdAppointmentItem extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 预约项目行编号 */
    private String appointmentItemNo;

    /** 所属预约单号 */
    private String appointmentNo;

    /** 服务项目或预点菜品的 SKU 编号 */
    private String skuNo;

    /** 服务项目执行定义的版本号 */
    private String definitionVersionNo;

    /** 数量 */
    private BigDecimal qty;

    /** 单位 */
    private String uom;

    /** 服务先后顺序 */
    private Integer sequenceNo;

    /** 顾客指定的服务人员编号 */
    private String requestedPersonnelNo;

    /** 受理时的项目名称、时长等快照 */
    private String executionSnapshot;

    /** 行类型：SERVICE 服务项目、PREORDER_DISH 预点菜品 */
    private String itemKind;

    /** 状态：DRAFT 草稿、CONFIRMED 已确认、CONVERTED 已转成订单、CANCELLED 已取消 */
    private String status;

    /** 可修改截止时间 */
    private LocalDateTime cutoffAt;

    /** 预点菜品的规格、口味选择快照 */
    private String selectionSnapshot;

    /** 到店后转成的商家订单号 */
    private String subOrderNo;
}
