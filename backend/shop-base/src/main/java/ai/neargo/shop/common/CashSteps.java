package ai.neargo.shop.common;

import ai.neargo.shop.spi.pay.MarketPort;
import org.springframework.stereotype.Component;

/**
 * 一个币种收得到的最小一笔是多少（{@link CashStepPolicy}），小数位取市场配置。算价、收款、退款手里只有币种时问这里，
 * 不自己判币种、不自己写 100（TDD-试算与报价统一 §3.1）。near-pay 收款与退款对台币只收整元，也是这个步长。
 */
@Component
public class CashSteps {

    private final MarketPort markets;

    public CashSteps(MarketPort markets) {
        this.markets = markets;
    }

    /** 没有市场用这个币种时不限步长，与 {@link CashStepPolicy} 对没登记的币种同一口径 */
    public long of(String currency) {
        return markets.all().stream().filter(m -> m.currency().equals(currency)).findFirst()
                .map(m -> CashStepPolicy.step(currency, m.currencyScale())).orElse(1L);
    }

    /** 这笔钱收得到、退得出：金额落在步长上 */
    public boolean onStep(long amountMinor, String currency) {
        return amountMinor % of(currency) == 0;
    }
}
