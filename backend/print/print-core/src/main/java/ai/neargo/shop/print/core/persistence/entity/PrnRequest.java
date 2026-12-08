package ai.neargo.shop.print.core.persistence.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印请求：一次“该打”的需求，包括因为没配打印机而没打成的。用类型区分两种：正式打印、模拟打印（不出纸，只验证模板与路由，记预期与实际结果）
 *
 * <p>表 {@code prn_request}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_request")
public class PrnRequest {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户号 */
    private String tenantNo;

    /** 所属经营主体号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String entityNo;

    /** 门店号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storeNo;

    /** 打印请求号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requestNo;

    /** 请求类型：LIVE 正式打印 / SIMULATION 模拟打印（不出纸，只验证模板与路由） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requestType;

    /** 发起模拟的操作号（模拟时有值） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String operationNo;

    /** 订单号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String orderNo;

    /** 子订单号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String subOrderNo;

    /** 来源业务类型 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String bizType;

    /** 来源业务单号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String bizNo;

    /** 来源业务单版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String bizRevision;

    /** 打印场景 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String scene;

    /** 触发时点 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String triggerType;

    /** 来源引用：打印事实编号、类型、单号、版本、快照引用；模拟时为样例 SAMPLE / 任务 JOB / 事实 FACT 的引用 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sourceRef;

    /** 规范业务触发身份摘要，同一业务触发只产生一个请求 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String triggerKey;

    /** 业务事实发生时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime sourceOccurredAt;

    /** 当时场景策略的标识 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String policyVersionNo;

    /** 冻结的当时场景策略内容 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String policySnapshot;

    /** 伴随导出 PDF 的策略，默认关闭 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String outputOptions;

    /** 冻结的来源数据快照；模拟时为输入样例 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sourceSnapshot;

    /** 来源快照摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sourceSnapshotHash;

    /** 模拟用样例编码 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String fixtureCode;

    /** 模拟用样例版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String fixtureVersion;

    /** 模拟时模板选取过程快照（候选、选中版本、降级记录） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String templateResolutionSnapshot;

    /** 模拟产出的文档与布局（带模拟水印），不可变 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String documentSnapshots;

    /** 模拟的预期结果（应打到哪几台、几份） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String expectedResults;

    /** 模拟的实际结果 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String actualResults;

    /** 状态：PENDING 待处理 / BLOCKED 受阻（如没配打印机）/ GENERATED 已生成批次 / CANCELLED 已取消 / SKIPPED 按策略跳过；模拟另有 RUNNING 执行中 / PASSED 通过 / FAILED 不通过 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 受阻原因码，如 NO_PRINTER 未配置打印机 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String blockCode;

    /** 模拟执行最近一次错误码 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastErrorCode;

    /** 受阻时下次检查时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime nextCheckAt;

    /** 过此时刻仍未打成则不再自动打 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime deadlineAt;

    /** 取消时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime cancelledAt;

    /** 模拟完成时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime finishedAt;

    /** 乐观锁版本号，每次修改加 1；接口契约里的 expectedRevision 比的就是它 */
    @Version
    private Long version;

    /** 创建时间 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    /** 创建人 */
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;

    /** 更新时间，每次修改自动更新 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    /** 更新人 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;
}
