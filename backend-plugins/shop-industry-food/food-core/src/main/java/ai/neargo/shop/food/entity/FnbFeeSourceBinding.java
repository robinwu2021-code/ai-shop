package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** 附加费绑定（行业库）：门店或某张桌收哪条附加费规则。金额、比例、税别都在零售。 */
@Getter
@Setter
@TableName("fnb_fee_source_binding")
public class FnbFeeSourceBinding extends BaseEntity {
    /** 全店 */
    public static final String STORE = "*";

    private String entityNo;
    private String storeNo;
    private String bindingNo;
    /** {@link #STORE}，或等于 checkNo */
    private String bindingScope;
    /** 只收这张桌时才有 */
    private String checkNo;
    private String ruleNo;
    /** 绑定时的规则版本；整桌结帐按现行版本算，只作记录 */
    private String revisionNo;
    private String kind;
    private String unit;
    /** 打包费每单收几个 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal packageQuantity;
    /** 锅底挂在哪几道菜上（JSON 数组，购物车行号） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String basisSourceRefs;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String waiverEvidence;
    /** 某张桌设为 false 表示这桌不收全店的这一项 */
    private Boolean enabled;
}
