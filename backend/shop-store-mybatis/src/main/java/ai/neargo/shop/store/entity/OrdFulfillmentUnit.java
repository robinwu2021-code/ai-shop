package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 履约单元：一个订单行里可以单独交付的一份，记是否已交付；进度由它汇总
 *
 * <p>表 {@code ord_fulfillment_unit}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_fulfillment_unit")
public class OrdFulfillmentUnit extends BaseEntity {

    /** 履约单元编号 */
    private String unitNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 所属行业：RETAIL、FOOD、BEAUTY */
    private String caller;

    /** 生成订单的结账操作号 */
    private String sourceOperationNo;

    /** 所属支付单号 */
    private String payGroupNo;

    /** 所属商家订单号 */
    private String storeOrderNo;

    /** 来源订单行号 */
    private String sourceLineNo;

    /** 订单行（ord_item.id） */
    private Long orderItemId;

    /** 本单元是该行的第几份 */
    private Integer unitOrdinal;

    /** 该行共拆成几份 */
    private Integer orderedUnits;

    /** 本单元数量 */
    private Integer quantity;

    /** 单位 */
    private String uom;

    /** 服务任务编号 */
    private String taskNo;

    /** 所属到店单（服务工单）号 */
    private String workOrderNo;

    /** 来源行与本单元的绑定编号 */
    private String bindingNo;

    /** 绑定版本 */
    private Long bindingRevision;

    /** 状态：PENDING 待交付、DOING 进行中、DONE 已交付、VOIDED 已撤销（合法未做）、BLOCKED 受阻 */
    private String state;

    /** 当前执行记录编号（ord_execution） */
    private String currentExecutionNo;

    /** 当前是第几次执行尝试 */
    private Integer attemptNo;

    /** 来源类型：STORE_ORDER 门店订单、SERVICE_USE 卡项服务使用 */
    private String sourceKind;

    /** 套餐组成项引用（按组成项交付时） */
    private String sourceComponentRef;

    /** 服务/商品 SKU 编号 */
    private String skuNo;

    /** 服务执行定义版本 */
    private String definitionVersionNo;

    /** 来源预约项目行 */
    private String appointmentItemNo;

    /** 已完成数量 */
    private BigDecimal doneQty;

    /** 合法未做而撤销的数量 */
    private BigDecimal voidedQty;

    /** 开始时间 */
    private LocalDateTime startedAt;

    /** 完成时间 */
    private LocalDateTime finishedAt;

    /** 冻结的执行内容（项目名、时长、要求） */
    private String executionSnapshot;

    /** 受阻原因码 */
    private String failureCode;
}
