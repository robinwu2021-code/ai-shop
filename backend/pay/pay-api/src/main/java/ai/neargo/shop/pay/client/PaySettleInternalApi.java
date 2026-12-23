package ai.neargo.shop.pay.client;

import java.util.List;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * near-pay 结算内部接口：销户前查未结事实（near-pay docs/api/资金与销户查询接口-2026-12-23.md §3）。
 *
 * <p>调用方头由 PAY 的按服务拦截器统一加。业务拒绝走 {@link PortResult}，查询失败是 HTTP 5xx；两种都不能销户。
 */
public interface PaySettleInternalApi {

    String UNSETTLED_FACTS = PaymentInternalPaths.PREFIX + "/settle/unsettled-facts";
    /** 一次最多查多少个主体 */
    int MAX_ENTITIES = 100;

    String FOUND = "FOUND";
    /** near-pay 没有这个主体的商家；{@code canClose} 为 null，要由本系统确认它从没开通过收款 */
    String NOT_FOUND = "NOT_FOUND";

    @PostExchange(UNSETTLED_FACTS)
    PortResult<UnsettledFacts> unsettledFacts(@RequestBody UnsettledReq req);

    /** @param sourceScope 与来源申请支付服务时用的相同 */
    record UnsettledReq(String sourceScope, List<String> entityNos) {
    }

    record UnsettledFacts(long asOf, List<EntityFacts> items) {
    }

    /**
     * @param canClose 只有 true 才能销户
     * @param notices  只提示，不影响销户
     */
    record EntityFacts(String entityNo, String status, List<String> merchantNos, Boolean canClose, List<Fact> blockers,
                       List<Fact> notices) {
    }

    /** 同一个 {@code code} 可能有几条；代收的几条会说到同一笔钱，金额不能相加 */
    record Fact(String code, String merchantNo, String fundsPath, String currency, int count, Long amountMinor) {
    }
}
