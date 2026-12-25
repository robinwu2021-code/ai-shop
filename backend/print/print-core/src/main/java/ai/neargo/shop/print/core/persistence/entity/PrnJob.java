package ai.neargo.shop.print.core.persistence.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印任务：一个批次里发到某台打印机的一张单，含渲染后的内容
 *
 * <p>表 {@code prn_job}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_job")
public class PrnJob extends BaseEntity {

    /** 所属经营主体号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String entityNo;

    /** 门店号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storeNo;

    /** 打印任务号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String jobNo;

    /** 所属打印请求号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requestNo;

    /** 所属批次号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String batchNo;

    /** 任务类型：INITIAL 初打 / REPRINT 补打 / EXTRA 加印 / VOID 作废单 / TEST 测试页 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String jobKind;

    /** 打印场景 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String scene;

    /** 目标打印机编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String printerNo;

    /** 旧版目标设备号（与打印机编号同义，历史数据用） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String deviceNo;

    /** 分单号，如后厨按档口拆单 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String partNo;

    /** 第几份 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer copyIndex;

    /** 批次内文档身份 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String documentKey;

    /** 命中的路由规则键 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String routeRuleKey;

    /** 路由目标键 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String targetKey;

    /** 是否必打：1 必须成功 / 0 尽力而为 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer required;

    /** 使用的模板编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String templateNo;

    /** 使用的模板版本；内置兜底时为空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String templateVersionNo;

    /** 渲染器版本，内置兜底时标识内置版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rendererVersion;

    /** 打印文档快照（交给打印端口的文档） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String documentSnapshot;

    /** 业务方冻结的富文档 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String richDocumentSnapshot;

    /** 渲染后的打印内容 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String renderedContent;

    /** 冻结的纸宽、可打印宽、边距、DPI 与字体版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String layoutProfileSnapshot;

    /** 已排版页面与分段，导出或补打不重新分页 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String layoutSnapshot;

    /** 模板选取快照：场景、变体、选择方式、固定版本、候选与降级记录 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String templateResolutionSnapshot;

    /** 渲染所用业务数据快照 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String payloadSnapshot;

    /** 文档内容摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String documentHash;

    /** 命中路由快照 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String routeSnapshot;

    /** 优先级 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer priority;

    /** 在该打印机上的排队顺序号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long printerSequence;

    /** 任务状态：PENDING 待投递 / SENDING 投递中 / SUBMITTED 已提交 / PRINTED 已打印 / FAILED 失败 / UNKNOWN 结果未知 / CANCELLED 已取消 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 投递阶段细分，如等待打印机空闲、等待回执 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String deliveryStage;

    /** 当前投递记录号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String currentAttemptNo;

    /** 累计投递次数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer attemptCount;

    /** 已自动重试次数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer retryCount;

    /** 最多自动重试次数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer maxRetryCount;

    /** 下次重试时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime nextRetryAt;

    /** 截止时刻，过时不再自动打 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime deadlineAt;

    /** 结果证据级别：DEVICE_CONFIRMED 设备确认 / PROVIDER_CONFIRMED 服务商确认 / MANUAL_CONFIRMED 人工确认 / QUEUE_ACCEPTED 本机打印队列已收下 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String resultEvidence;

    /** 确认打印成功时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime confirmedAt;

    /** 最近错误码 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastErrorCode;

    /** 最近错误摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastErrorSummary;

    /** 补打时对应的原任务号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String originalJobNo;

    /** 直接上级任务号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String parentJobNo;

    /** 最初那张任务号：初打指向自身，补打后代指向原始票 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rootJobNo;

    /** 失败处置状态：OPEN 待处置 / REPLACED 已由补打覆盖 / ABANDONED 已放弃 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String resolutionStatus;

    /** 覆盖本任务的补打任务号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String replacementJobNo;

    /** 补打原因 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String reprintReason;

    /** 发起人 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requestedBy;

    /** 请求取消时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime cancelRequestedAt;

    /** 放行执行时刻（排在前面的任务处理完后放行） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime executionReleasedAt;

    /** 结束时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime finishedAt;
}
