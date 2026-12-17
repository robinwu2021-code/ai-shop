package ai.neargo.shop.trade.order.machine.aftersale;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class AfterSaleStatusTest {

    /** 新增状态必须在这里归到「进行中」或「已结束」，否则失败 */
    @Test
    void everyStatusIsEitherOpenOrEnded() {
        var open = List.of("APPLIED", "NEGOTIATING", "WAIT_RETURN", "RETURNING", "WAIT_RECEIPT", "REFUNDING",
                "WAIT_OFFLINE_REFUND", "OFFLINE_REFUNDED", "ARBITRATING");
        assertThat(AfterSaleStatus.ENDED).doesNotContainAnyElementsOf(open);
        assertThat(Arrays.stream(AfterSaleStatus.values()).map(Enum::name))
                .containsExactlyInAnyOrderElementsOf(java.util.stream.Stream.concat(open.stream(),
                        AfterSaleStatus.ENDED.stream()).toList());
    }

    @Test
    void theSqlListIsTheSameList() {
        assertThat(AfterSaleStatus.ENDED_SQL.replaceAll("[()' ]", "").split(","))
                .containsExactlyInAnyOrderElementsOf(AfterSaleStatus.ENDED);
    }
}
