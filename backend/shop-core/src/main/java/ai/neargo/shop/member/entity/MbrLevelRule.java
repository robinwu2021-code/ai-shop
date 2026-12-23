package ai.neargo.shop.member.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 商家定的会员等级规则，一版一行，发布后不改。不继承公共基类：线上这张表没有 {@code deleted} 列。
 */
@Getter
@Setter
@TableName("mbr_level_rule")
public class MbrLevelRule {

    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";
    /** 单数、消费退下来就跟着降级 */
    public static final String DOWNGRADE_PERIODIC = "PERIODIC";

    /** 按什么定级，都是入会以来的累计 */
    public enum Basis { ORDER_COUNT, SPEND }

    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField(fill = FieldFill.INSERT)
    private String tenantNo;
    private String ruleNo;
    private String versionNo;
    private String entityNo;
    private String scopeType;
    private String scopeNo;
    private String status;
    /** 生效起止是 UTC 时刻 */
    private LocalDateTime effectiveFrom;
    private LocalDateTime effectiveTo;
    private String basis;
    private String currency;
    private String levelsJson;
    /** 各级权益，还没有地方用，先存空对象 */
    private String benefitsJson;
    private String downgradePolicy;
    private String publishedBy;
    private LocalDateTime publishedAt;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;
}
