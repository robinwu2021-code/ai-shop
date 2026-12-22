package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;

/** 可独立执行服务任务；保存本域事实，公共人员/资源/资金仅保存引用。 */
@Getter
@Setter
@TableName("bty_service_task")
public class BtyServiceTask extends BaseEntity {
    /** 任务状态（TDD-美业服务执行开工完工 §2.2）：PENDING → IN_SERVICE ⇄ PAUSED → DONE；开工前可 VOIDED。 */
    public static final String PENDING = "PENDING";
    public static final String IN_SERVICE = "IN_SERVICE";
    public static final String PAUSED = "PAUSED";
    public static final String DONE = "DONE";
    public static final String VOIDED = "VOIDED";
    /** 还没了结：没开工、服务中、暂停。 */
    public static final Set<String> UNFINISHED = Set.of(PENDING, IN_SERVICE, PAUSED);
    /** 还没做完的任务状态，供注解 SQL 用：{@code status IN (${@...BtyServiceTask@UNFINISHED_SQL})}。 */
    public static final String UNFINISHED_SQL = "'" + PENDING + "','" + IN_SERVICE + "','" + PAUSED + "'";
    /** 不是任务状态：送审投影里「还在向零售建单」的状态短值。 */
    public static final String SOURCE_PENDING = "TO_SOURCE";
    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 任务号。 */
    private String taskNo;
    /** 工单。 */
    private String workOrderNo;
    /** 创建范围版本。 */
    private Long scopeRevision;
    /** 规格。 */
    private String skuNo;
    /** 规则。 */
    private String definitionVersionNo;
    /** 预约项目行。 */
    private String appointmentItemNo;
    /** 承诺数量。 */
    private BigDecimal qty;
    /** 已做。 */
    private BigDecimal doneQty;
    /** 合法未做撤销。 */
    private BigDecimal voidedQty;
    /** 单位。 */
    private String uom;
    /** PENDING等。 */
    private String status;
    /** 当前来源绑定版本指针。 */
    private Long bindingRevision;
    /** 开始。 */
    private LocalDateTime startedAt;
    /** 完工。 */
    private LocalDateTime finishedAt;
    /** 冻结执行内容。 */
    private String executionSnapshot;
    /** 最近一次执行动作的幂等键摘要：同键重放按它核对。 */
    private String actionKeyHash;
    /** 最近一次执行动作的参数摘要。 */
    private String actionHash;
}
