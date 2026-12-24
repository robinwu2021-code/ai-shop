package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 任务步骤实例；保存本域事实，公共人员/资源/资金仅保存引用。 */
@Getter
@Setter
@TableName("bty_service_step")
public class BtyServiceStep extends BaseEntity {
    /** 状态取值（零售域状态短值换值表）：只在这里写字面量，别处引用本常量。 */
    public static final String PENDING = "PENDING";
    public static final String IN_PROGRESS = "DOING";
    public static final String DONE = "DONE";
    public static final String SKIPPED = "SKIPPED";
    /** 做完或跳过，不再挡后面的步骤；供注解 SQL 用。 */
    public static final String PASSED_SQL = "'" + DONE + "','" + SKIPPED + "'";
    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 步骤号。 */
    private String stepNo;
    /** 任务。 */
    private String taskNo;
    /** 模板稳定步骤码。 */
    private String stepCode;
    /** 顺序。 */
    private Integer sequenceNo;
    /** 取值见上面的常量。 */
    private String status;
    /** 开始。 */
    private LocalDateTime startedAt;
    /** 结束。 */
    private LocalDateTime finishedAt;
    /** 非敏感执行结果。 */
    private String resultSnapshot;
}
