package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.pay.MarketPort.MarketBrief;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 行业试算用哪个市场、哪种币种：只看门店主体所属的市场，不设默认市场（TDD-零售行业端口放开）。
 * 没有市场、市场未启用、小数位不是 2 都拒绝 —— 猜一个市场会把金额标成另一种币。
 */
@Component
public class PricingMarketPolicy {
    /** 试算、税额与收款目前只核对过两位小数的币种 */
    private static final int SUPPORTED_SCALE = 2;

    private final MerchantQueryPort merchants;
    private final MarketPort markets;

    public PricingMarketPolicy(MerchantQueryPort merchants, MarketPort markets) {
        this.merchants = merchants;
        this.markets = markets;
    }

    public MarketBrief require(String entityNo) {
        return Optional.ofNullable(merchants.marketOf(entityNo)).flatMap(markets::find)
                .filter(m -> m.enabled() && m.currencyScale() == SUPPORTED_SCALE)
                .orElseThrow(() -> BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }
}
