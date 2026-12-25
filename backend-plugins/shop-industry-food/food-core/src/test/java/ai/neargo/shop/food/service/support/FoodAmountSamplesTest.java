package ai.neargo.shop.food.service.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.DiningManualDiscount;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import java.util.ArrayList;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 日结分摊与人工折扣。期望值是换公共组件之前的真实输出，改了就是改历史金额。 */
class FoodAmountSamplesTest {

    @Test
    void aDayKeepsTheShareItAlwaysHad() {
        assertThat(share(100, Set.of("B0"), 1, 1, 1)).isEqualTo(33);
        assertThat(share(100, Set.of("B2"), 1, 1, 1)).isEqualTo(34);
        assertThat(share(100, Set.of("B0", "B2"), 1, 1, 1)).isEqualTo(67);
        assertThat(share(-100, Set.of("B1", "B2"), 1, 1, 1)).isEqualTo(-67);
        assertThat(share(101, Set.of("B1"), 150, 150, 0)).isEqualTo(51);
        assertThat(share(101, Set.of("B2"), 150, 150, 0)).as("末尾是 0 的那批").isZero();
        assertThat(share(999, Set.of("B1", "B2"), 500, -200, 700)).isEqualTo(500);
        assertThat(share(500, Set.of("B0"), 300, -300)).as("合计为 0 没有依据可摊").isZero();
        assertThat(share(500, Set.of(), 300, 200)).as("没有这天的批次").isZero();
    }

    @Test
    void aPercentageTakesOffWhatItAlwaysDid() {
        assertThat(percent(4_500, 9_000, 1)).isEqualTo(450);
        assertThat(percent(3_333, 8_500, 1)).as("应付四舍五入到分").isEqualTo(500);
        assertThat(percent(1_005, 9_500, 1)).isEqualTo(50);
        assertThat(percent(12_345, 8_800, 100)).as("台币减额向下取整元").isEqualTo(1_400);
        assertThat(percent(4_500, 8_500, 100)).isEqualTo(600);
        assertThat(percent(12_345, 8_800, 10)).isEqualTo(1_480);
        assertThat(percent(200, 5_000, 1)).as("刚好剩 1 元").isEqualTo(100);
        assertThat(percent(199, 5_000, 1)).as("应付 99.5 分进成 1 元").isEqualTo(99);
        assertThatThrownBy(() -> percent(198, 5_000, 1)).as("不到 1 元").isInstanceOf(BizException.class);
        assertThatThrownBy(() -> percent(500, 9_000, 100)).as("减额不到一个步长").isInstanceOf(BizException.class);
        assertThat(ManualDiscounts.off(new DiningManualDiscount("AMOUNT", 450L, null, "熟客"), 4_500, 0, "TWD", 100))
                .as("按金额减").isEqualTo(400);
    }

    private static long percent(long goods, int payableRateBp, long step) {
        return ManualDiscounts.off(new DiningManualDiscount("PERCENT", null, payableRateBp, "熟客"), goods, 0,
                step == 1 ? "CNY" : "TWD", step);
    }

    private static long share(long total, Set<String> mine, long... batches) {
        var items = new ArrayList<FnbSettlementItem>();
        for (int i = 0; i < batches.length; i++) {
            var item = new FnbSettlementItem();
            item.setScopeKey("CHECK:C1:B" + i);
            item.setDueAmount(batches[i]);
            items.add(item);
        }
        return BusinessDayFacts.share(total, items, mine);
    }
}
