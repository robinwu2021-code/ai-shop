package ai.neargo.shop.file.export;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 导出文件：各模块共用。一次导出一行，记来源、生成状态、文件位置、过期时间、下载时要重新校验的敏感字段权限、文件是否已清理。打印导出 PDF、报表导出都用它
 *
 * <p>表 {@code file_export}（平台服务库 n_service，各模块共用）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("file_export")
public class FileExport {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户号 */
    private String tenantNo;

    /** 经营主体号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String entityNo;

    /** 门店号；跨门店报表为空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storeNo;

    /** 导出编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String exportNo;

    /** 发起模块：PRINT 打印 / REPORT 报表 / 其他模块 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String module;

    /** 发起人 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String actorNo;

    /** 发起请求的请求号或任务号（打印不再有操作台账，2026-12-08） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String operationNo;

    /** 导出内容身份：同一来源同一输出规格只生成一份 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String exportKey;

    /** 来源类型：JOB 打印任务 / BATCH 打印批次 / SIMULATION 模拟 / REPORT 报表查询 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sourceType;

    /** 来源编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sourceNo;

    /** 来源版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long sourceRevision;

    /** 已授权且已冻结的文档或布局引用集合与摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String sourceSnapshot;

    /** 报表导出的查询条件快照 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String querySnapshot;

    /** 发起时有权访问的门店号列表 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String authorizedStoreNos;

    /** 冻结内容所需的敏感字段权限，下载时重新校验 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String requiredDataScopes;

    /** 文件格式：PDF / XLSX / CSV */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String format;

    /** 输出规格：ORIGINAL_ROLL 原卷纸 / A4_SHEET A4 纸；报表为空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String outputProfile;

    /** 产出类别：LIVE_EXPORT 正式导出 / SIMULATION_EXPORT 模拟导出 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String artifactKind;

    /** 导出文档内容摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String documentHash;

    /** 渲染器版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rendererVersion;

    /** 字体包版本 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String fontBundleVersion;

    /** 状态：PENDING 待生成 / GENERATING 生成中 / READY 可下载 / FAILED 失败 / EXPIRED 已过期 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 存储服务商 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storageProviderCode;

    /** 存储位置配置编号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storageLocationRef;

    /** 私有文件路径，不存签名 URL */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String objectKey;

    /** 文件内容摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String contentHash;

    /** 文件类型 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String contentType;

    /** 文件大小（字节） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long fileSize;

    /** 页数（PDF） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer pageCount;

    /** 行数（报表） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long rowCount;

    /** 已重试次数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer retryCount;

    /** 下次重试时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime nextRetryAt;

    /** 最近错误码 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String lastErrorCode;

    /** 生成完成时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime readyAt;

    /** 过期时刻，过期后不可下载并清理文件 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime expiresAt;

    /** 文件已清理的时刻；失败保持空并重试 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime objectDeletedAt;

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
