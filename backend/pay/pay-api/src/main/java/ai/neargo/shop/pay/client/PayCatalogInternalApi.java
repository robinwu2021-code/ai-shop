package ai.neargo.shop.pay.client;

import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/**
 * near-pay v2 的渠道目录只读口（near-pay {@code InternalCatalogController}，提交 09d1f3d8）。
 *
 * <p>实例级目录，没有门店维度；内部令牌鉴权，走内部入口白名单。回包是裸 JSON（不套 {@link PortResult} 也不套门户壳）：
 * 未知地区 400、没有该渠道 404、令牌不对 401。
 */
public interface PayCatalogInternalApi {

    String CHANNELS = "/internal/pay/v2/catalog/channels";

    /** @param market 地区码；{@code null} = 全部地区 */
    @GetExchange(CHANNELS)
    List<CatalogChannel> channels(@RequestParam(value = "market", required = false) String market);

    @GetExchange(CHANNELS + "/{channelCode}")
    CatalogChannel channel(@PathVariable("channelCode") String channelCode);

    /**
     * @param enabled    运营已开
     * @param payable    已开 + 有适配器 + 至少一个启用产品
     * @param currencies 启用产品上启用的币种；没有为空，不兜底
     * @param payMethods 启用产品支付方式的并集
     */
    record CatalogChannel(String channelCode, String name, String market, String channelType, String status,
                          boolean enabled, boolean payable, Integer sortNo, List<String> currencies,
                          List<String> payMethods, List<CatalogProduct> products) {
    }

    record CatalogProduct(String productCode, String displayName, String tradeMode, List<String> payMethods,
                          List<String> currencies) {
    }
}
