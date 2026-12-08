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
 * 路由规则：一版路由里的每条规则，按顺序：什么条件、打到哪台、用哪个模板、几份。取代原来版本行上那一段规则内容
 *
 * <p>表 {@code prn_route_rule}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_route_rule")
public class PrnRouteRule {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 属于哪份路由 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String routeNo;

    /** 路由的哪一版 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer versionNo;

    /** 规则的先后顺序，按顺序匹配 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer ruleSeq;

    /** 按什么匹配：ALL 全部 / CATEGORY 分类 / STATION 工位 / ORDER_SOURCE 下单来源 / FULFILLMENT 履约方式 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String conditionType;

    /** 匹配的值 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String conditionValue;

    /** 打到哪台打印机 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String printerNo;

    /** 这台不可用时的备用打印机 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String backupPrinterNo;

    /** 用哪个模板 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String templateNo;

    /** 打几份 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer copies;

    /** 是否启用 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer enabled;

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
