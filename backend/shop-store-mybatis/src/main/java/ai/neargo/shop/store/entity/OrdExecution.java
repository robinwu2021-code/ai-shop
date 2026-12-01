package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 执行：谁（人或工位）在什么时候做了哪一份，开始、完成、凭据
 *
 * <p>表 {@code ord_execution}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_execution")
public class OrdExecution extends BaseEntity {

    /** 执行记录编号 */
    private String executionNo;

    /** 所执行的履约单元编号 */
    private String unitNo;

    /** 商家主体编号 */
    private String entityNo;

    /** 门店编号 */
    private String storeNo;

    /** 第几次执行尝试 */
    private Integer attemptNo;

    /** 资源（库存、耗材）放行编号 */
    private String grantNo;

    /** 本次执行数量 */
    private Integer quantity;

    /** 单位 */
    private String uom;

    /** 状态：PREPARED 已准备、DOING 执行中、DONE 已完成、VOIDED 已撤销、SUSPENDED 已暂停、FAILED 失败 */
    private String state;

    /** 商家代客收款声明编号（无线上支付时的服务受理依据） */
    private String declarationNo;

    /** 顾客确认服务完成的凭据编号 */
    private String confirmationNo;

    /** 撤销、暂停或失败的原因码 */
    private String reasonCode;

    /** 执行者类型：PERSON 人员、STATION 工位（档口、出品口） */
    private String executorType;

    /** 执行者编号：人员编号或工位编号 */
    private String executorNo;

    /** 执行环节：MAKE 制作、ASSEMBLE 组装、PACK 打包、SERVE 上菜、SERVICE 服务 */
    private String taskRole;

    /** 厨房下达单号 */
    private String ticketNo;

    /** 制作中数量 */
    private BigDecimal makingQty;

    /** 已出品数量 */
    private BigDecimal readyQty;

    /** 已上菜数量 */
    private BigDecimal servedQty;

    /** 撤销数量 */
    private BigDecimal voidQty;

    /** 所属到店单（服务工单）号 */
    private String workOrderNo;

    /** 开始执行时间 */
    private LocalDateTime startedAt;

    /** 完成时间 */
    private LocalDateTime finishedAt;

    /** 完成凭据引用（签字、照片等文件地址） */
    private String evidenceRef;

    /** 执行来源：ORDER 订单、MANUAL 手工受理 */
    private String sourceType;

    /** 来源编号 */
    private String sourceNo;
}
