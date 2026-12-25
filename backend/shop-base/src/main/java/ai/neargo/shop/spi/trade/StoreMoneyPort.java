package ai.neargo.shop.spi.trade;

import java.time.Instant;
import java.util.Set;

/**
 * 一家店一段时间内的门店订单收了多少、退了多少（TDD-门店收款合计只读查询）。只读。行业日结用它列出不归自己的那部分钱。
 *
 * <p>嵌入部署直接调核心；行业独立部署经 {@link StoreMoneyInternalApi}。
 */
public interface StoreMoneyPort {

    /** 没有收也没有退时三个数都是 0。查不了一定抛错；门店不属于这个主体回 {@code NOT_FOUND} */
    Money summary(Query query);

    /**
     * @param from            含
     * @param to              不含
     * @param excludedCallers 这些行业的单不算（{@code ord_store_order.caller}）；没写行业的旧单按零售
     */
    record Query(String entityNo, String storeNo, String currency, Instant from, Instant to,
            Set<String> excludedCallers) {
        public Query {
            excludedCallers = excludedCallers == null ? Set.of() : Set.copyOf(excludedCallers);
        }
    }

    /**
     * 储值充值不算；重复付、取消后才到账、多付的部分，收和退回都不算。
     *
     * @param orderCount     收过钱的单有几张，一张分几次付算一张
     * @param collectedMinor 实收，不减退款
     * @param refundedMinor  这段时间退出去的，正数，不看原来哪天卖的
     */
    record Money(long orderCount, long collectedMinor, long refundedMinor) { }
}
