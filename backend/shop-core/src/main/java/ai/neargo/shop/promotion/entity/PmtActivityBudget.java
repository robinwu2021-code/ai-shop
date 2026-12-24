package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.util.UUID;
import lombok.Getter;
import lombok.Setter;

/** 额度的总量行（每个活动或券模板一行）：数量上限与已用、预算与已用、每人限量。 */
@Getter
@Setter
@TableName("pmt_quota")
public class PmtActivityBudget extends BaseEntity {
    public static final String TEMPLATE = "TEMPLATE";

    private String quotaNo;
    private String targetType;
    private String targetNo;
    private String quotaDimension;
    private String activityNo;
    /** 总量行固定为空串；每人一行的那种见 {@link PmtActivityParticipant} */
    private String userNo;
    private String currency;
    private Long quotaLimit;
    private Long quotaHeld;
    private Long quotaUsed;
    private Long budgetLimitAmount;
    private Long budgetHeldAmount;
    private Long budgetUsedAmount;
    private Integer perUserLimit;

    public static PmtActivityBudget forActivity(String activityNo) {
        var row = total("ACTIVITY", activityNo);
        row.setActivityNo(activityNo);
        return row;
    }

    /** 券模板的发行量、每人限领与预算；没有活动号 */
    public static PmtActivityBudget forTemplate(String templateNo) {
        return total(TEMPLATE, templateNo);
    }

    /** 总量行。表上这些列没有默认值，用户号与各计数都要写明，留空就锁不到这一行 */
    private static PmtActivityBudget total(String targetType, String targetNo) {
        var row = new PmtActivityBudget();
        row.setQuotaNo(UUID.randomUUID().toString().replace("-", ""));
        row.setTargetType(targetType);
        row.setTargetNo(targetNo);
        row.setQuotaDimension("TOTAL");
        row.setUserNo("");
        row.setQuotaHeld(0L);
        row.setQuotaUsed(0L);
        row.setBudgetHeldAmount(0L);
        row.setBudgetUsedAmount(0L);
        return row;
    }

    /** 一个人领这张券的计数；上限看总量行 */
    public static PmtActivityBudget forTemplateUser(String templateNo, String userNo) {
        var row = forTemplate(templateNo);
        row.setQuotaDimension("PER_USER");
        row.setUserNo(userNo);
        return row;
    }
}
