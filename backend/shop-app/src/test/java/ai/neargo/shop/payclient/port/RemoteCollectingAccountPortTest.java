package ai.neargo.shop.payclient.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.pay.client.PayBizInternalApi;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccount;
import ai.neargo.shop.pay.client.PayBizInternalApi.EntityChannelAccounts;
import ai.neargo.shop.pay.client.PortResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/** TDD-门店收款就绪改问near-pay P1–P4：独立部署时，门店能否收款以 near-pay 的主体渠道账户为准。 */
class RemoteCollectingAccountPortTest {

    private final PayBizInternalApi api = mock(PayBizInternalApi.class);
    private final RemoteCollectingAccountPort port = new RemoteCollectingAccountPort(api);

    private static EntityChannelAccount account(String no, String channelStatus, String accountStatus) {
        return new EntityChannelAccount(no, "NEWEBPAY", "藍新", false, channelStatus, "MS1", accountStatus,
                "VERIFIED", null, List.of());
    }

    @Test
    void onlyAccountsWithEnabledChannelAndActiveAccountCanCollect() {
        when(api.entityChannelAccounts("MUME1", "MAIN")).thenReturn(PortResult.ok(new EntityChannelAccounts("MUME1", "PM9",
                List.of(account("PAY-LIVE", "ENABLED", "ACTIVE"), account("PAY-CHANNEL-OFF", "PENDING", "ACTIVE"),
                        account("PAY-UNVERIFIED", "ENABLED", "UNVERIFIED"), account("PAY-SUSPENDED", "ENABLED", "SUSPENDED")))));

        assertThat(port.livePayMerchantNos("MUME1")).containsExactly("PAY-LIVE");
        verify(api).entityChannelAccounts("MUME1", "MAIN");
    }

    @Test
    void entityWithoutPaymentMerchantCannotCollectAndDoesNotFallBackToLegacyTable() {
        when(api.entityChannelAccounts("MUME2", "MAIN")).thenReturn(PortResult.ok(new EntityChannelAccounts("MUME2", null, List.of())));

        assertThat(port.livePayMerchantNos("MUME2")).isEmpty();
    }

    @Test
    void paymentRejectionIsNotTurnedIntoCannotCollect() {
        when(api.entityChannelAccounts("MUME3", "MAIN")).thenReturn(PortResult.rejected(ErrorCode.FORBIDDEN.name(), List.of()));

        assertThatThrownBy(() -> port.livePayMerchantNos("MUME3")).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.FORBIDDEN);
    }
}
