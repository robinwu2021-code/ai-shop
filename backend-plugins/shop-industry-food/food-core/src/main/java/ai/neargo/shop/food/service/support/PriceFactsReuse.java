package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.dto.DiningPriceFacts;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 一次报价或送单里，同一辆车取过的价格事实接着用。零售在核对报价、建意图、占库存前后会反复来问，
 * 每问一次都要读两遍整份菜单。
 *
 * <p>只在 {@link #during} 的范围内、本线程里有效，不跨请求。零售来要扣料清单时调 {@link #renew}：
 * 占库存之后、落单之前的最后核对因此一定重新读，价格、停售、限量、版本变了照样拒绝。
 */
public final class PriceFactsReuse {
    private static final ThreadLocal<Map<List<Object>, DiningPriceFacts>> SEEN = new ThreadLocal<>();

    private PriceFactsReuse() { }

    public static <T> T during(Supplier<T> work) {
        var outer = SEEN.get();
        SEEN.set(new HashMap<>());
        try {
            return work.get();
        } finally {
            if (outer == null) SEEN.remove();
            else SEEN.set(outer);
        }
    }

    public static DiningPriceFacts once(List<Object> key, Supplier<DiningPriceFacts> read) {
        var seen = SEEN.get();
        if (seen == null) return read.get();
        var known = seen.get(key);
        if (known == null) seen.put(key, known = read.get());
        return known;
    }

    /** 之前取过的不再用，下一次重新读。 */
    public static void renew() {
        var seen = SEEN.get();
        if (seen != null) seen.clear();
    }

    /** 这次请求剩下的部分每次都重新读。 */
    public static void stop() {
        SEEN.remove();
    }
}
