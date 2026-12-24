package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 赠菜记录（行业库）：赠了哪一份、免了多少、谁赠谁授权。撤销后留作历史。 */
@Getter
@Setter
@TableName("fnb_line_gift")
public class FnbLineGift extends BaseEntity {
    public static final String ACTIVE = "ACTIVE";
    public static final String REVOKED = "REVOKED";

    private String entityNo;
    private String storeNo;
    private String giftNo;
    /** 赠送时在哪张预点单上 */
    private String checkNo;
    private String batchNo;
    private String foodLineNo;
    private String portionNo;
    /** 有效时等于 portionNo，撤销后为空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String activePortionNo;
    private LocalDate businessDate;
    private BigDecimal qty;
    private Long giftAmount;
    private String currency;
    private String reason;
    private String operatorNo;
    private String approverNo;
    private String grantNo;
    private String operationNo;
    private String status;
    private String revokedBy;
    private LocalDateTime revokedAt;
    private String revokeReason;
    private String revokeApproverNo;
}
