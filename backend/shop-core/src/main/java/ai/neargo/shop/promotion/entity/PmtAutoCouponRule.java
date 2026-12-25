package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 自动发券规则（会员营销库）：每个主体每种最多一条。
 *
 * <p>不存已发张数：发放记录的来源单号就是规则号，数那边。
 */
@Getter
@Setter
@TableName("pmt_auto_coupon_rule")
public class PmtAutoCouponRule extends BaseEntity {

    private String ruleNo;
    private String entityNo;
    /** 取值见 {@code AutoCouponTrigger} */
    private String triggerType;
    private String couponNo;
    /** 上次下单后满几天；生日规则为空 */
    private Integer idleDays;
    private Integer totalLimit;
    private Integer enabled;
    /** 进度：会员表主键扫到哪了，0 = 从头 */
    private Long scanAfterId;
    /** 上次处理的时间（UTC），久没处理的先处理。与 {@code lastError} 同一句写入，所以也是出错的时间 */
    private LocalDateTime scannedAt;
    /** 最近一次发不出去的原因码，发成后清空 */
    private String lastError;
}
