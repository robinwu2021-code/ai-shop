package ai.neargo.shop.platform.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Phones;
import ai.neargo.shop.platform.MarketPhonePolicyService;
import ai.neargo.shop.spi.notify.SmsRouting;
import ai.neargo.shop.spi.pay.MarketPort;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 「只登记不校验」不再是开关：大陆实例按大陆手机号校验并以手机号识别店主，其余市场只登记（与原默认值相同）。
 * 短信相关两项从路由表推出，不再读市场策略设置（TDD-短信按号码区号路由 §2.4、§6）。
 */
@Service
public class MarketPhonePolicyServiceImpl implements MarketPhonePolicyService {
    /** 只给页面展示区号用；短信路由不读它 */
    private static final Map<String, String> CALLING_PREFIXES =
            Map.of("CN", "+86", "TW", "+886", "HK", "+852", "SG", "+65", "AE", "+971", "SA", "+966");

    private final MarketPort markets;
    private final ObjectProvider<SmsRouting> routing;
    private final String defaultMarket;

    public MarketPhonePolicyServiceImpl(MarketPort markets, ObjectProvider<SmsRouting> routing,
            @Value("${shop.merchant.default-market:CN}") String defaultMarket) {
        this.markets = markets;
        this.routing = routing;
        this.defaultMarket = defaultMarket;
    }

    @Override public Policy instancePolicy() {
        return policyOf(defaultMarket, markets.find(defaultMarket).map(MarketPort.MarketBrief::enabled).orElse(false));
    }

    @Override public Policy policy(String market) {
        var row = markets.find(market).orElseThrow(() -> BizException.of(ErrorCode.NOT_FOUND));
        return policyOf(market, row.enabled());
    }

    private Policy policyOf(String market, boolean enabled) {
        String prefix = CALLING_PREFIXES.get(market);
        List<SmsRouting.Route> routes = routing.getIfAvailable() == null ? List.of() : routing.getObject().routes();
        boolean ready = prefix != null && routes.stream().anyMatch(r -> r.prefix().equals(prefix) && r.ready());
        return new Policy(market, prefix, !"CN".equals(market), ready, ready, enabled);
    }

    @Override public Policy validateContact(String market, String phone) {
        var policy = policy(market);
        if (!policy.marketEnabled()) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (!policy.recordOnly() && !Phones.valid(phone, market)) throw BizException.of(ErrorCode.BAD_REQUEST);
        return policy;
    }
}
