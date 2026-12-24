package ai.neargo.shop.paybridge.port;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.pay.client.RemoteRefundOutcome;
import org.junit.jupiter.api.Test;

/**
 * TDD-扫码付款与退款统一 AS-3：near-pay 退款单状态 → 成功 / 失败 / 处理中，只在一处映射。
 * 原先收款码退款口认 CLOSED 为失败、商城退款口不认，同一个远端状态两处结论不同。
 */
class RemoteRefundOutcomeTest {

    @Test
    void everyRemoteStatusHasOneOutcome() {
        assertThat(RemoteRefundOutcome.of("SUCCEEDED")).isEqualTo(RemoteRefundOutcome.SUCCEEDED);
        for (String failed : new String[] {"FAILED", "REJECTED", "CLOSED"}) {
            assertThat(RemoteRefundOutcome.of(failed)).as(failed).isEqualTo(RemoteRefundOutcome.FAILED);
        }
        for (String pending : new String[] {"REQUESTED", "PROCESSING", "PENDING_REVIEW", "ACCEPTED", "", null}) {
            assertThat(RemoteRefundOutcome.of(pending)).as(String.valueOf(pending)).isEqualTo(RemoteRefundOutcome.PROCESSING);
        }
    }

    @Test
    void collectionRefundPortAndLateReturnUseTheSameMapping() {
        assertThat(StoreOrderCollectionRefunds.status("CLOSED")).isEqualTo("FAILED");
        assertThat(StoreOrderCollectionRefunds.status("REQUESTED")).isEqualTo("PROCESSING");
    }
}
