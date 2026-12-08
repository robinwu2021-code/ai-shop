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
 * 打印批次：一个请求的一次初打、补打、加印或作废；记谁发起的、针对哪个批次、用的哪版路由、应打与成功几张，以及原批次的失败是否已被这次补打覆盖。下面拆成发往各台打印机的任务
 *
 * <p>表 {@code prn_batch}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_batch")
public class PrnBatch {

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

    /** 批次号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String batchNo;

    /** 所属打印请求号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requestNo;

    /** 批次类型：INITIAL 初打 / REPRINT 补打 / EXTRA 加印 / VOID 作废单 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String batchKind;

    /** 批次生成依据：初打固定值，其余为发起补打或加印的操作号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String generationKey;

    /** 补打或加印针对的原批次号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String parentBatchNo;

    /** 本批次使用的路由集版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String routeVersionNo;

    /** 发起人（员工号）；自动初打为空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requestedBy;

    /** 批次状态：PENDING 待处理 / PROCESSING 处理中 / PARTIAL 部分成功 / ATTENTION 需人工关注 / COMPLETED 完成 / CANCELLED 已取消 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 应打张数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer expectedCount;

    /** 确认已打张数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer confirmedCount;

    /** 失败张数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer failedCount;

    /** 结果未知张数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer unknownCount;

    /** 取消张数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer cancelledCount;

    /** 原批次失败任务中已被确认补打覆盖的张数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer resolvedCount;

    /** 原批次失败是否已被覆盖：OPEN 未覆盖 / RESOLVED 已覆盖 / CANCELLED 已放弃 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String resolvedStatus;

    /** 批次完成时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime completedAt;

    /** 失败被补打覆盖的时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime resolvedAt;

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
