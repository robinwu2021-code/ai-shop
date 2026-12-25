package ai.neargo.shop.promotion.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 自动发券规则的入参与返回。 */
public final class AutoCouponModels {

    private AutoCouponModels() {
    }

    /**
     * @param days       上次下单后满几天；生日规则不填
     * @param totalLimit 一共最多发几张，发够就停
     */
    public record AutoCouponSaveCmd(@NotNull AutoCouponTrigger triggerType, @NotBlank @Size(max = 32) String couponNo,
                                    @Min(1) @Max(3650) Integer days,
                                    @NotNull @Min(1) @Max(1_000_000) Integer totalLimit, @NotNull Boolean enabled) {

        @AssertTrue
        public boolean isDaysGiven() {
            return triggerType == AutoCouponTrigger.BIRTHDAY || days != null;
        }
    }

    /**
     * @param issuedCount 这条规则发出去的张数
     * @param lastError   最近一轮发不出去的原因码，取值见 TDD-会员营销走查后补齐 §2.3；正常时为空
     * @param lastErrorAt 那一轮是什么时候（毫秒）；正常时为空
     */
    public record AutoCouponVO(String ruleNo, AutoCouponTrigger triggerType, String couponNo, Integer days,
                               int totalLimit, boolean enabled, long issuedCount, String lastError,
                               Long lastErrorAt) {
    }
}
