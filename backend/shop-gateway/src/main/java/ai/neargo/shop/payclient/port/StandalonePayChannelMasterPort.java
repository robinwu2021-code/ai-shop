package ai.neargo.shop.payclient.port;

import ai.neargo.shop.payclient.nearpay.NearPayCapability;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;

import java.util.List;

/**
 * 独立支付形态下的支付通道目录：通道主数据在 near-pay 库，near-pay 还没有「通道目录」接口，本形态下线
 * （TDD-主应用只用独立支付服务 §1.1）。收银台列可付通道会因此报「本形态不可用」。
 */
public class StandalonePayChannelMasterPort implements PayChannelMasterPort {

    @Override public List<String> enabledChannels(String market) { throw NearPayCapability.CHANNEL_CATALOG.unavailable(); }
    @Override public List<String> payableChannels(String market) { throw NearPayCapability.CHANNEL_CATALOG.unavailable(); }
    @Override public String currencyOf(String payChannel) { throw NearPayCapability.CHANNEL_CATALOG.unavailable(); }
    @Override public List<String> payMethodsOf(String payChannel) { throw NearPayCapability.CHANNEL_CATALOG.unavailable(); }
    @Override public List<ChannelBrief> enabledBriefs(String market) { throw NearPayCapability.CHANNEL_CATALOG.unavailable(); }
}
