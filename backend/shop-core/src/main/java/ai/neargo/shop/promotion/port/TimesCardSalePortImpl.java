package ai.neargo.shop.promotion.port;

import ai.neargo.shop.promotion.service.TimesCardSaleService;
import ai.neargo.shop.spi.marketing.TimesCardSalePort;
import java.util.Collection;
import java.util.Map;
import org.springframework.stereotype.Component;

/** 给交易域用的次卡售卖出口，逻辑在 {@link TimesCardSaleService}。 */
@Component
public class TimesCardSalePortImpl implements TimesCardSalePort {

    private final TimesCardSaleService cards;

    public TimesCardSalePortImpl(TimesCardSaleService cards) {
        this.cards = cards;
    }

    @Override
    public void requireSellable(String entityNo, Collection<String> skuNos, boolean buyerKnown) {
        cards.requireSellable(entityNo, skuNos, buyerKnown);
    }

    @Override
    public void requireDefined(String entityNo, Collection<String> skuNos) {
        cards.requireDefined(entityNo, skuNos);
    }

    @Override
    public void hold(String storeOrderNo) {
        cards.hold(storeOrderNo);
    }

    @Override
    public void requireRefundable(String storeOrderNo, Map<String, Integer> lines) {
        cards.requireRefundable(storeOrderNo, lines);
    }
}
