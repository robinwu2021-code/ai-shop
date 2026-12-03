package ai.neargo.shop.spi.notify;

import java.util.List;
import java.util.Optional;

/** 短信路由的查询面：准入（能不能发）与运营端展示都问它，不问市场。实现在 shop-notify 的路由网关 */
public interface SmsRouting {

    /** 号码路由到的、且已就绪（凭证已配或模拟模式）的渠道；空 = 不能发 */
    Optional<String> readyChannelOf(String phone);

    List<Route> routes();

    /** {@code ready}：这个渠道在本部署可用（真实渠道凭证已配，或 shop.sms.stub=true） */
    record Route(String prefix, String channel, boolean ready) {
    }
}
