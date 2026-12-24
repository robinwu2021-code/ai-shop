package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.ActivityActor;
import java.time.Instant;
import java.util.List;

/** 活动效果，全部从使用记录实时算：订单优惠、券抵扣按币种分开，权益使用只有次数。已退回的不算。 */
public interface ActivityMarketingSummaryService {
    default Summary summarize(ActivityActor actor, String storeNo, Instant from, Instant to) {
        return summarize(actor, storeNo, null, from, to);
    }
    Summary summarize(ActivityActor actor, String storeNo, String activityNo, Instant from, Instant to);
    record Metric(String effectKind,String currency,Long amountMinor,long eventCount,Long units) {
        public Metric(String effectKind,String currency,long amountMinor,long eventCount) {
            this(effectKind,currency,amountMinor,eventCount,null);
        }
    }
    record Summary(Instant from, Instant to, List<Metric> metrics) {
        public Summary { metrics = List.copyOf(metrics); }
    }
}
