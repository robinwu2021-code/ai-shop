package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

/** 服务工单；保存本域事实，公共人员/资源/资金仅保存引用。 */
@Getter
@Setter
@TableName("bty_work_order")
public class BtyWorkOrder extends BaseEntity {
    /** 开单时的服务范围版本；之后加项每次加一。 */
    public static final long OPENING_SCOPE = 1L;
    /** 工单状态（TDD-美业服务执行开工完工 §2.2）：OPEN → IN_SERVICE → SERVICE_FINISHED（同时冻结范围）→ CLOSED；没开过工、任务全部退款作废：OPEN → VOIDED（同时冻结范围）。 */
    public static final String OPEN = "OPEN";
    public static final String IN_SERVICE = "IN_SERVICE";
    public static final String SERVICE_FINISHED = "FINISHED";
    public static final String CLOSED = "CLOSED";
    public static final String VOIDED = "VOIDED";
    /** 还能加项、开工、改任务的工单状态。 */
    public static final List<String> WORKING = List.of(OPEN, IN_SERVICE);
    /** 同上，供注解 SQL 用：{@code status IN (${@...BtyWorkOrder@WORKING_SQL})}。 */
    public static final String WORKING_SQL = "'" + OPEN + "','" + IN_SERVICE + "'";
    /** 还能加商品、出账：没关单、没作废。 */
    public boolean billable() {
        return WORKING.contains(status) || SERVICE_FINISHED.equals(status);
    }

    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 工单号。 */
    private String workOrderNo;
    /** 门店。 */
    private String storeNo;
    /** 来源预约。 */
    private String appointmentNo;
    /** 可信客户。 */
    private String customerRef;
    /** OPEN等。 */
    private String status;
    /** 服务范围版本。 */
    private Long scopeRevision;
    /** 关闭检查冻结。 */
    private Boolean scopeFrozen;
    /** 实际开始。 */
    private LocalDateTime startedAt;
    /** 范围完工。 */
    private LocalDateTime finishedAt;
    /** 关闭。 */
    private LocalDateTime closedAt;
    // 原工单上下文（B-3 并入，一对一、只在开单时写一次）；旧工单没有上下文，这几列为空
    /** 开单身份类型：USER 或 GUEST。 */
    private String identityKind;
    /** 开单身份引用（用户号或访客号）。 */
    private String identityRef;
    /** 开单的接待操作号。 */
    private String sourceReceptionOperationNo;
    /** 开单时的预约安排版本。 */
    private Long appointmentArrangementRevision;
    /** 开单冻结的服务范围（JSON）。 */
    private String frozenScope;
    /** 随单买的商品（JSON，见 {@code WorkOrderGoods}）；没有为空。 */
    private String goods;
    /** 最近一次改工单（撤单撤项、改商品、关单）的幂等键摘要：同键重放按它核对。 */
    private String actionKeyHash;
    /** 最近一次改工单的参数摘要。 */
    private String actionHash;
}
