package ai.neargo.shop.payclient.port;

import ai.neargo.shop.payclient.nearpay.NearPayCapability;
import ai.neargo.shop.spi.settle.PlatformSubsidySettlementPort;
import org.springframework.stereotype.Component;

/** near-pay 还没有接收平台补贴的接口（契约见「对接说明-near-pay结算单平台补贴项」）；接通时换成远程调用。 */
@Component
public class StandalonePlatformSubsidyPort implements PlatformSubsidySettlementPort {

    @Override
    public void submit(SubsidyEntry entry) {
        throw NearPayCapability.SETTLEMENT.unavailable("平台补贴进结算单");
    }
}
