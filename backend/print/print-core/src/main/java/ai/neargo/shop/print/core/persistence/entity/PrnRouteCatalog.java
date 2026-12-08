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
 * 打印路由：门店某个场景的路由集；每行一版，含有序的规则——什么条件、打到哪台、用哪个模板、几份
 *
 * <p>表 {@code prn_route_catalog}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_route_catalog")
public class PrnRouteCatalog {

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

    /** 路由集编号，跨版本不变 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String routeNo;

    /** 打印场景 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String scene;

    /** 版本号，同一路由集从 1 递增 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer versionNo;

    /** 版本状态：DRAFT 草稿 / ACTIVE 生效 / DISABLED 停用 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 本版生效时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime effectiveFrom;

    /** 本版失效时刻；空表示一直有效 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime effectiveTo;

    /** 发布时刻，发布后规则不可再改 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime publishedAt;

    /** 有序路由规则：每条含稳定规则键、匹配条件、目标打印机或工作站、模板及份数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String rules;

    /** 规则内容摘要 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String contentHash;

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
