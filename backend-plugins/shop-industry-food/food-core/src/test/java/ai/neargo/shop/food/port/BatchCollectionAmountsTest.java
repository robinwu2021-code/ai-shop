package ai.neargo.shop.food.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.food.entity.FnbSettlementItem;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 一张结帐单的钱怎么摊到各批。期望值是换公共组件之前的真实输出，改了就是改历史金额。 */
class BatchCollectionAmountsTest {

    @Test
    void eachBatchKeepsTheAmountItAlwaysHad() {
        assertThat(amounts(100, 1, 1, 1)).containsExactly(33L, 33L, 34L);
        assertThat(amounts(-100, 1, 1, 1)).containsExactly(-33L, -33L, -34L);
        assertThat(amounts(4_000, 3_000, 1_500)).containsExactly(2_666L, 1_334L);
        assertThat(amounts(101, 150, 150, 0)).as("末尾是 0 的那批").containsExactly(50L, 51L, 0L);
        assertThat(amounts(999, 500, -200, 700)).as("有负数的批").containsExactly(499L, -200L, 700L);
        assertThat(amounts(500, 0, 0)).as("合计为 0 没有依据可摊").containsExactly(0L, 0L);
        assertThat(amounts(500, 300, -300)).containsExactly(0L, 0L);
        assertThat(amounts(0, 300, 200)).containsExactly(0L, 0L);
        assertThat(amounts(500)).isEmpty();
    }

    private static List<Long> amounts(long due, long... batches) {
        var items = new ArrayList<FnbSettlementItem>();
        for (int i = 0; i < batches.length; i++) {
            var item = new FnbSettlementItem();
            item.setCheckNo("C1");
            item.setScopeKey("CHECK:C1:B" + i);
            item.setDueAmount(batches[i]);
            items.add(item);
        }
        var byBatch = IndustryBatchCollectionPortImpl.amounts(due, items);
        assertThat(byBatch).hasSize(batches.length);
        return items.stream().map(item -> byBatch.get(item.getScopeKey().substring("CHECK:C1:".length()))).toList();
    }
}
