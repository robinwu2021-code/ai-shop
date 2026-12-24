package ai.neargo.shop.trade.order.refund.policy;

import ai.neargo.shop.common.ProportionalShares;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 行实付分摊（TDD-订单状态机 AC19 / AC20）。 */
class LineSharesTest {

    @Test
    void largeLineDiscountsRetainEveryMinorUnit() {
        assertThat(LineShares.allocate(4_000_000_001L, new long[]{3_000_000_000L, 2_000_000_000L}))
                .containsExactly(2_400_000_001L, 1_600_000_000L);
    }

    @Test
    @DisplayName("★★★ Σ 份额恰等于总额 —— 三行等权 100 元分不尽，零头不丢")
    void sumIsExact() {
        long[] s = LineShares.allocate(10000L, new long[]{1, 1, 1});
        assertThat(LongStream.of(s).sum()).isEqualTo(10000L);
        assertThat(s).containsExactly(3334L, 3333L, 3333L);
    }

    @Test
    @DisplayName("★★★ 台币按整元摊：余数给小数部分大的行，一样大给前面的行；Σ 恰等于总额")
    void wholeDollarShares() {
        assertThat(LineShares.allocate(20000L, new long[]{9900, 9900, 9900}, 100)).containsExactly(6700L, 6700L, 6600L);
        // 1000 按 7500 : 3300 : 3400 分是 528、232、239：剩两元，先给小数部分最大的
        assertThat(LineShares.allocate(1000L, new long[]{7500, 3300, 3400}, 100)).containsExactly(500L, 200L, 300L);
        assertThat(LineShares.allocate(200L, new long[]{100, 100, 100}, 100)).containsExactly(100L, 100L, 0L);
        assertThat(LineShares.allocate(500L, new long[]{0, 1000, 0}, 100)).containsExactly(0L, 500L, 0L);
    }

    @Test
    @DisplayName("★★ 行金额本身带零头：不超过这一行的金额，整元摊不下的零头补在还有余地的行上")
    void sharesNeverExceedAnOddLine() {
        assertThat(LineShares.allocate(100L, new long[]{50, 50}, 100)).containsExactly(50L, 50L);
        assertThat(LineShares.allocate(10100L, new long[]{5050, 5050}, 100)).containsExactly(5050L, 5050L);
        assertThat(LineShares.allocate(4600L, new long[]{4222, 555}, 100)).containsExactly(4100L, 500L);
        assertThatThrownBy(() -> LineShares.allocate(200L, new long[]{100, 50}, 100))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("★★ 已经摊好的份额收到整元：合计不变，每份动不到一元；合计带零头的不动")
    void existingSharesComeToWholeDollars() {
        assertThat(ProportionalShares.toStep(new long[]{783, 217}, 100)).containsExactly(800L, 200L);
        assertThat(ProportionalShares.toStep(new long[]{800, 0, 200}, 100)).containsExactly(800L, 0L, 200L);
        assertThat(ProportionalShares.toStep(new long[]{250, 250}, 100)).containsExactly(300L, 200L);
        assertThat(ProportionalShares.toStep(new long[]{238, 95}, 100)).containsExactly(238L, 95L);
        assertThat(ProportionalShares.toStep(new long[]{783, 217}, 1)).containsExactly(783L, 217L);
    }

    @Test
    @DisplayName("★★ 随机一千组：合计不差、不超过行金额、整元进整元出；有角分的币种与原来的摊法相同")
    void anyCartAddsUp() {
        var random = new Random(20261223);
        for (int n = 0; n < 1000; n++) {
            boolean whole = n % 2 == 0;
            long[] amounts = random.longs(1 + random.nextInt(6), 0, 100_000)
                    .map(a -> whole ? a / 100 * 100 : a).toArray();
            long sum = LongStream.of(amounts).sum();
            long total = sum == 0 ? 0 : random.nextLong(sum + 1);
            if (whole) total = total / 100 * 100;
            long[] shares = LineShares.allocate(total, amounts, 100);
            assertThat(LongStream.of(shares).sum()).isEqualTo(total);
            for (int i = 0; i < shares.length; i++) {
                assertThat(shares[i]).isBetween(0L, amounts[i]);
                if (whole) assertThat(shares[i] % 100).isZero();
            }
            assertThat(LineShares.allocate(total, amounts, 1)).isEqualTo(LineShares.allocate(total, amounts));
        }
    }

    @Test
    @DisplayName("按权重比例：4980×2 与 5800，优惠后实付 14000")
    void proportional() {
        long[] s = LineShares.allocate(14000L, new long[]{9960L, 5800L});
        assertThat(LongStream.of(s).sum()).isEqualTo(14000L);
        // 9960/15760 × 14000 = 8847.7… → 8847 或 8848；5800 那行 5152.2…
        assertThat(s[0]).isBetween(8847L, 8848L);
    }

    @Test
    @DisplayName("权重为 0 的行（赠品）份额为 0；全部为 0 时全 0")
    void zeroWeights() {
        assertThat(LineShares.allocate(500L, new long[]{0, 1000, 0})).containsExactly(0L, 500L, 0L);
        assertThat(LineShares.allocate(500L, new long[]{0, 0})).containsExactly(0L, 0L);
    }

    @Test
    @DisplayName("总额 ≤ 0（全被积分抵完）→ 全 0")
    void nonPositiveTotal() {
        assertThat(LineShares.allocate(0L, new long[]{100, 200})).containsExactly(0L, 0L);
    }

    @Test
    @DisplayName("★★ 存量行没有快照 → 用同一算法现算；有快照 → 用快照")
    void legacyAndSnapshot() {
        OrdSubOrder sub = new OrdSubOrder();
        sub.setPayAmount(10500L);
        sub.setFreightAmount(500L);
        OrdItem a = item(1L, 6000L, 0L);
        OrdItem b = item(2L, 6000L, 0L);
        assertThat(LineShares.of(sub, List.of(a, b))).containsEntry(1L, 5000L).containsEntry(2L, 5000L);

        a.setPaidShareMinor(7000L);
        b.setPaidShareMinor(3000L);
        assertThat(LineShares.of(sub, List.of(a, b))).containsEntry(1L, 7000L).containsEntry(2L, 3000L);
    }

    private static OrdItem item(long id, long amount, long share) {
        OrdItem it = new OrdItem();
        it.setId(id);
        it.setAmount(amount);
        it.setPaidShareMinor(share);
        return it;
    }
}
