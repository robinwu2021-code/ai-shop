package ai.neargo.shop.promotion.port;

import ai.neargo.shop.promotion.service.ActivityPricingService;
import ai.neargo.shop.spi.marketing.ActivityRefusal;
import ai.neargo.shop.spi.marketing.PosActivityPort;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class PosActivityPortImpl implements PosActivityPort {
    private final ActivityPricingService pricing;

    public PosActivityPortImpl(ActivityPricingService pricing) {
        this.pricing = pricing;
    }

    @Override
    public Set<String> itemOffers(String tenant, List<String> activityNos) {
        return pricing.itemOffers(tenant, activityNos);
    }

    @Override
    public Use apply(String tenant, String entity, String store, String orderNo, String subOrderNo,
            String userNo, String currency, String activityNo, long expectedMinor, List<Line> lines) {
        return pricing.apply(tenant, entity, store, orderNo, subOrderNo, userNo, currency, activityNo, expectedMinor, lines);
    }

    @Override
    public void cancel(String orderNo) {
        pricing.release(orderNo);
    }

    @Override
    public Offer evaluate(String tenant, String entity, String store, String userNo, String currency,
            String activityNo, List<Line> lines) {
        return pricing.evaluate(tenant, entity, store, userNo, currency, activityNo, lines);
    }

    @Override
    public ActivityRefusal refusal(String tenant, String entity, String store, String userNo, String currency,
            String activityNo, List<Line> lines) {
        return pricing.refusal(tenant, entity, store, userNo, currency, activityNo, lines);
    }

    @Override
    public List<String> running(String tenant, String entity, String store) {
        return pricing.running(tenant, entity, store);
    }

    @Override
    public List<String> limitedPrices(String tenant, String entity, String store) {
        return pricing.limitedPrices(tenant, entity, store);
    }

    @Override
    public List<OnlineOffer> onlineOffers(Shopper shopper, List<Line> lines) {
        return pricing.onlineOffers(shopper, lines);
    }

    @Override
    public Use applyOnline(Shopper shopper, String payGroupNo, String storeOrderNo, String activityNo, long expectedMinor,
            List<Line> lines) {
        return pricing.applyOnline(shopper, payGroupNo, storeOrderNo, activityNo, expectedMinor, lines);
    }
}
