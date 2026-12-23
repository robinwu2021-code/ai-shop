package ai.neargo.shop.trade;

import static ai.neargo.shop.trade.policy.ManualPriceLimit.DIRECT;
import static ai.neargo.shop.trade.policy.ManualPriceLimit.NEEDS_APPROVAL;
import static ai.neargo.shop.trade.policy.ManualPriceLimit.REJECTED;
import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.entity.OrdManualPricePolicy;
import ai.neargo.shop.trade.policy.ManualPriceLimit;
import org.junit.jupiter.api.Test;

class ManualPriceLimitTest {
    /** 员工自己能减 NT$100，最多减 NT$500，实付不低于七折 */
    @Test
    void withinTheSelfLimitPassesBeyondItNeedsTheOwnerAndTheCeilingBindsEveryone() {
        assertThat(judge(10_000, 200_000, false)).isEqualTo(DIRECT);
        assertThat(judge(10_100, 200_000, false)).isEqualTo(NEEDS_APPROVAL);
        assertThat(judge(10_100, 200_000, true)).isEqualTo(DIRECT);
        assertThat(judge(50_100, 200_000, true)).isEqualTo(REJECTED);
        // 减到 0 元：NT$50 的单全减，低于七折，店主也不行
        assertThat(judge(5_000, 5_000, true)).isEqualTo(REJECTED);
        assertThat(judge(1_500, 5_000, false)).isEqualTo(DIRECT);
        assertThat(judge(0, 5_000, true)).isEqualTo(REJECTED);
    }

    @Test
    void aDisabledPolicyAllowsNothing() {
        var policy = policy();
        policy.setEnabled(false);
        assertThat(ManualPriceLimit.judge(policy, 100, 5_000, true)).isEqualTo(REJECTED);
    }

    private static ManualPriceLimit judge(long discount, long base, boolean owner) {
        return ManualPriceLimit.judge(policy(), discount, base, owner);
    }

    private static OrdManualPricePolicy policy() {
        var policy = new OrdManualPricePolicy();
        policy.setEnabled(true);
        policy.setSelfLimitMinor(10_000L);
        policy.setMaxLimitMinor(50_000L);
        policy.setMinPayableRateBp(7_000);
        return policy;
    }
}
