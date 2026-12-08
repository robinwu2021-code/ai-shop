package ai.neargo.shop.print.core.persistence.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印模板：平台、主体或门店级，按场景与纸宽分；每行一版，版式内容发布后不可改
 *
 * <p>表 {@code prn_template_catalog}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_template_catalog")
public class PrnTemplateCatalog {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户号 */
    private String tenantNo;

    /** 所属经营主体号；平台级模板为空 */
    private String entityNo;

    /** 所属门店号；非门店级为空 */
    private String storeNo;

    /** 模板编号，跨版本不变 */
    private String templateNo;

    /** 模板代码，内置模板的稳定标识 */
    private String templateCode;

    /** 适用范围：PLATFORM 平台 / ENTITY:<主体号> 主体 / STORE:<门店号> 门店，不可为空 */
    private String scopeKey;

    /** 打印场景，如 ORDER_RECEIPT 顾客小票 / KITCHEN 后厨单 / LABEL 标签 */
    private String scene;

    /** 同场景的纸宽变体：STANDARD_58 58 毫米 / STANDARD_80 80 毫米 */
    private String variantCode;

    /** 模板名称 */
    private String name;

    /** 版本号，同一模板从 1 递增 */
    private Integer versionNo;

    /** 版本状态：DRAFT 草稿 / ACTIVE 生效 / DISABLED 停用 */
    private String status;

    /** 本版生效时刻 */
    private LocalDateTime effectiveFrom;

    /** 本版失效时刻；空表示一直有效 */
    private LocalDateTime effectiveTo;

    /** 发布时刻，发布后版式内容不可再改 */
    private LocalDateTime publishedAt;

    /** 版式格式，如 PRINT_DOC_V1；禁止任意脚本和裸设备指令 */
    private String format;

    /** 版式结构版本 */
    private Integer schemaVersion;

    /** 所需业务数据合同版本，须与场景载荷版本一致 */
    private Integer payloadSchemaVersion;

    /** 纸宽（毫米），须与变体一致 */
    private Integer paperWidthMm;

    /** 版式内容 */
    private String content;

    /** 版式内容摘要，核对冻结版本未被改动 */
    private String contentHash;

    /** 该版本要求的打印机能力 */
    private String compatibleCapabilities;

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
