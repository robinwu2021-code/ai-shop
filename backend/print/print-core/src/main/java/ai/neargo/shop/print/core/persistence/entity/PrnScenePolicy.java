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
 * 场景策略：门店某个场景是否自动打印、超时与重试次数、备用打印机、积压告警。不再另存版本；打印请求上本来就冻结了当时的策略内容
 *
 * <p>表 {@code prn_scene_policy}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_scene_policy")
public class PrnScenePolicy {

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

    /** 策略编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String policyNo;

    /** 打印场景 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String scene;

    /** 是否自动打印：1 是 / 0 否 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer enabled;

    /** 是否关键场景（如后厨单），关键场景失败要更强提醒：1 是 / 0 否 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer critical;

    /** 哪些业务时点触发打印，如付款成功、接单、出餐 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String triggerTypes;

    /** 主打印机不可用时的备用打印机编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String fallbackPrinterNo;

    /** 提交给打印机的超时（秒） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer submitTimeoutSeconds;

    /** 等待出纸结果的超时（秒） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer resultTimeoutSeconds;

    /** 最多重试次数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer maxRetryCount;

    /** 积压超过多少秒发告警 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer backlogAlertSeconds;

    /** 超过多少秒未打的任务视为过时不再自动打 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer staleAfterSeconds;

    /** 失败或积压时通知谁、走哪些渠道 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String notificationPolicy;

    /** 伴随导出 PDF 的默认策略 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String outputOptions;

    /** 当前策略内容摘要，打印请求冻结策略时一并记下用于对账 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String policySnapshotHash;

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
