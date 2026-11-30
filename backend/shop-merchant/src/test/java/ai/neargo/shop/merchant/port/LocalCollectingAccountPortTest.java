package ai.neargo.shop.merchant.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.merchant.paymerchant.CollectingMerchants;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TDD-门店收款就绪改问near-pay P5：进程内部署照旧读本地收款商户，只取有收款号的已开通行。 */
class LocalCollectingAccountPortTest {

    private static MchPaymentMerchant active(String payMerchantNo) {
        var row = new MchPaymentMerchant();
        row.setPayMerchantNo(payMerchantNo);
        return row;
    }

    @Test
    void activeLocalRowsWithPayMerchantNoCanCollect() {
        var merchants = mock(CollectingMerchants.class);
        when(merchants.active("MUME1")).thenReturn(List.of(active("PAY-1"), active(null), active(" "), active("PAY-2")));

        assertThat(new LocalCollectingAccountPort(merchants).livePayMerchantNos("MUME1"))
                .containsExactlyInAnyOrder("PAY-1", "PAY-2");
    }
}
