package ai.neargo.shop.merchant.entity;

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
 * 商家登录凭证：每个登录人手机、Email、密码各至多一行；手机 / Email 在 {@link #scopeKey} 内唯一。
 * 不做逻辑删除（删即物理删），所以不继承带 {@code deleted} 的 BaseEntity。
 */
@Getter
@Setter
@TableName("mch_login_credential")
public class MchLoginCredential {
    public static final String PHONE = "PHONE";
    public static final String EMAIL = "EMAIL";
    public static final String PASSWORD = "PASSWORD";
    /** 全局登录人（老板）的查重范围 */
    public static final String GLOBAL = "*";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String tenantNo;
    private String loginNo;
    private String scopeKey;
    private String credType;
    private String credValue;
    /** 库里的生成列（手机 / Email 才有值），应用只读 */
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String lookupValue;
    /** 换号后要清回空（未验证），所以更新时空值也写 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime verifiedAt;
    @Version
    private Long version;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;

    public boolean verified() { return verifiedAt != null; }
}
