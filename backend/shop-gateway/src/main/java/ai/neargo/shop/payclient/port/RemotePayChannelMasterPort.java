package ai.neargo.shop.payclient.port;

import ai.neargo.shop.pay.client.PayCatalogInternalApi;
import ai.neargo.shop.pay.client.PayCatalogInternalApi.CatalogChannel;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import java.util.List;
import java.util.function.Predicate;
import org.springframework.web.client.HttpClientErrorException;

/**
 * 支付通道目录走 near-pay v2 的内部只读口（TDD-主应用对接near-pay-v2 S5 第一项）。
 *
 * <p>市场码先经 {@link MarketPort} 归一（本形态固定台湾），空 = 全部地区。目录是实例级的，没有门店维度：
 * 收银台要显示门店实际能用的方式，仍应按门店查（D3）。
 */
public class RemotePayChannelMasterPort implements PayChannelMasterPort {

    private final PayCatalogInternalApi catalog;
    private final MarketPort markets;

    public RemotePayChannelMasterPort(PayCatalogInternalApi catalog, MarketPort markets) {
        this.catalog = catalog;
        this.markets = markets;
    }

    @Override
    public List<String> enabledChannels(String market) {
        return codes(market, CatalogChannel::enabled);
    }

    @Override
    public List<String> payableChannels(String market) {
        return codes(market, CatalogChannel::payable);
    }

    /** 恰好一个币种才算记账币种；没有或多个都给 null，不兜底 */
    @Override
    public String currencyOf(String payChannel) {
        CatalogChannel c = channel(payChannel);
        return c == null || c.currencies() == null || c.currencies().size() != 1 ? null : c.currencies().get(0);
    }

    @Override
    public List<String> payMethodsOf(String payChannel) {
        CatalogChannel c = channel(payChannel);
        return c == null || c.payMethods() == null ? List.of() : c.payMethods();
    }

    @Override
    public List<ChannelBrief> enabledBriefs(String market) {
        return list(market).stream().filter(CatalogChannel::enabled)
                .map(c -> new ChannelBrief(c.channelCode(), c.name(), true,
                        c.payMethods() == null ? List.of() : c.payMethods()))
                .toList();
    }

    private List<String> codes(String market, Predicate<CatalogChannel> keep) {
        return list(market).stream().filter(keep).map(CatalogChannel::channelCode).toList();
    }

    private List<CatalogChannel> list(String market) {
        String m = market == null || market.isBlank() ? null
                : markets.find(market).map(MarketPort.MarketBrief::market).orElse(null);
        List<CatalogChannel> rows = ServiceCalls.call(ServiceName.PAY, () -> catalog.channels(m));
        return rows == null ? List.of() : rows;
    }

    /** 没有这个渠道（404）给 null；其他失败照常抛 */
    private CatalogChannel channel(String payChannel) {
        if (payChannel == null || payChannel.isBlank()) return null;
        return ServiceCalls.call(ServiceName.PAY, () -> {
            try {
                return catalog.channel(payChannel);
            } catch (HttpClientErrorException.NotFound e) {
                return null;
            }
        });
    }
}
