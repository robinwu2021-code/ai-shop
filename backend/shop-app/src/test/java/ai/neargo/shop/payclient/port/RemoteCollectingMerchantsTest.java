package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paymerchant.entity.MchPaymentMerchant;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccount;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccounts;
import ai.neargo.shop.pay.client.PortResult;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** TDD-订单售后与收款商户读对库 AC8–AC10：收款商户按主体问 near-pay。 */
class RemoteCollectingMerchantsTest {

    private final PayBizInternalApi api = mock(PayBizInternalApi.class);
    private final RemoteCollectingMerchants merchants = new RemoteCollectingMerchants(api);

    private static EntityChannelAccount account(String no, String channel, String status, String... stores) {
        return new EntityChannelAccount(no, channel, channel, false, "ENABLED", "MS-" + no, status, "VERIFIED", null, List.of(stores));
    }

    private void answers(String entity, EntityChannelAccount... accounts) {
        when(api.entityChannelAccounts(entity, "MAIN"))
                .thenReturn(PortResult.ok(new EntityChannelAccounts(entity, "PM", List.of(accounts))));
    }

    @Test
    @DisplayName("AC8 先取本店启用的账户，没有再取主体下可收款的；停用的不算")
    void storeAccountFirstThenEntityLevel() {
        answers("E1", account("P0", "NEWEBPAY", "SUSPENDED"), account("P1", "NEWEBPAY", "ACTIVE"), account("P2", "NEWEBPAY", "ACTIVE", "S2"));

        assertThat(merchants.activePayMerchantNoForStore("E1", "S2")).contains("P2");
        assertThat(merchants.activePayMerchantNoForStore("E1", "S9")).contains("P1");
        assertThat(merchants.payMerchantNos("E1")).containsExactly("P1", "P2", "P0");
        var row = merchants.activeByPayMerchantNo("E1", "P2", "NEWEBPAY").orElseThrow();
        assertThat(row.getSubMchid()).isEqualTo("MS-P2");
        assertThat(row.getVersion()).isZero();
        assertThat(merchants.firstByPayMerchantNo("E1", "P0").orElseThrow().getApplyStatus()).isEqualTo(MchPaymentMerchant.FROZEN);
    }

    @Test
    @DisplayName("AC9 批量：没有账户的主体是空列表，查不到的主体不在结果里")
    void batchKeepsUnknownApartFromNone() {
        answers("E1", account("P1", "NEWEBPAY", "ACTIVE"));
        when(api.entityChannelAccounts("E2", "MAIN")).thenReturn(PortResult.ok(new EntityChannelAccounts("E2", null, List.of())));
        assertThat(merchants.activeOf(List.of("E1", "E2"))).hasSize(2)
                .hasEntrySatisfying("E1", rows -> assertThat(rows).hasSize(1))
                .hasEntrySatisfying("E2", rows -> assertThat(rows).isEmpty());
        when(api.entityChannelAccounts("E3", "MAIN")).thenThrow(new IllegalStateException("down"));
        assertThat(merchants.activeOf(List.of("E3"))).isEmpty();
    }

    @Test
    @DisplayName("AC9 支付服务不可达：最多问一轮并行的数量，不逐个等超时")
    void outageStopsAskingTheRest() {
        when(api.entityChannelAccounts(anyString(), eq("MAIN"))).thenAnswer(i -> {
            Thread.sleep(50);
            throw new IllegalStateException("down");
        });
        assertThat(merchants.activeOf(IntStream.range(0, 100).mapToObj(i -> "E" + i).toList())).isEmpty();
        verify(api, atMost(16)).entityChannelAccounts(anyString(), eq("MAIN"));
    }

    @Test
    @DisplayName("AC10 进件看板与写入报暂不可用，不走本地库")
    void managementIsUnavailable() {
        assertThat(merchants.managedHere()).isFalse();
        assertThatThrownBy(() -> merchants.pageForOps(List.of(), null, null, List.of(), 1, 20)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.PAY_STANDALONE_UNAVAILABLE);
        assertThatThrownBy(() -> merchants.insert(new MchPaymentMerchant())).isInstanceOf(BizException.class);
    }
}
