package ai.neargo.shop.support;

import ai.neargo.shop.pay.client.PayCatalogInternalApi;
import java.util.List;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.http.HttpStatus;

/**
 * 进程内的假 near-pay：渠道目录（{@code /internal/pay/v2/catalog/channels}）。
 *
 * <p>测试没有 near-pay 进程，这里顶替 HTTP 客户端，{@code RemotePayChannelMasterPort} 照常走。目录内容就是删支付域之前
 * 测试库的通道种子：WECHAT / ALIPAY 运营开着、限 CN、网关没装配（不可付）；TEST 开着、不限地区、可付 —— 下单收银
 * 只剩 TEST 可选，与原先「开着的 ∩ 有网关的」一致。没有的渠道按 near-pay 回 404。
 */
@Primary
@Component
public class FakeNearPayCatalog implements PayCatalogInternalApi {

    static final List<CatalogChannel> CHANNELS = List.of(
            channel("WECHAT", "微信支付", "CN", true, false, 1, List.of("CNY"), List.of("JSAPI", "APP", "H5", "NATIVE")),
            channel("ALIPAY", "支付宝", "CN", true, false, 2, List.of("CNY"), List.of("JSAPI", "APP", "H5")),
            channel("TEST", "测试渠道", null, true, true, 3, List.of("CNY"), List.of("TEST_PAY")),
            channel("NEWEBPAY", "蓝新金流", "TW", false, false, 4, List.of("TWD"), List.of("CARD_ONLINE", "ATM", "CVS")),
            channel("LINEPAY", "LINE Pay", "TW", false, false, 5, List.of("TWD"), List.of("LINE_PAY")));

    @Override
    public List<CatalogChannel> channels(String market) {
        return CHANNELS.stream()
                .filter(c -> market == null || c.market() == null || c.market().equals(market))
                .toList();
    }

    @Override
    public CatalogChannel channel(String channelCode) {
        return CHANNELS.stream().filter(c -> c.channelCode().equals(channelCode)).findFirst()
                .orElseThrow(() -> HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));
    }

    private static CatalogChannel channel(String code, String name, String market, boolean enabled, boolean payable,
                                          int sort, List<String> currencies, List<String> methods) {
        return new CatalogChannel(code, name, market, "ONLINE", enabled ? "ENABLED" : "DISABLED", enabled, payable,
                sort, currencies, methods, List.of());
    }
}
