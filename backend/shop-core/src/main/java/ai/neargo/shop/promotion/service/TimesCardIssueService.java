package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.TimesCardModels.TimesCardIssueFailureVO;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

/** 付清了却没发出去的次卡：给商家看、让商家重试，以及定时补发。记录就是 {@code ent_grant} 里状态为 EXCEPTION 的行。 */
public interface TimesCardIssueService {

    /**
     * 还没发出去的，新的在前，最多 200 条。
     *
     * @param storeNos 只看这几家店；null = 全部
     */
    List<TimesCardIssueFailureVO> failures(String entityNo, Collection<String> storeNos);

    /**
     * 按订单现状再发一次，返回处理后的样子。已补发、已退款的原样返回，不会多发。
     *
     * @param storeNos 只能处理这几家店的；null = 全部
     */
    TimesCardIssueFailureVO retry(String entityNo, Collection<String> storeNos, String issueNo);

    /**
     * 补发：这段时间付清而没对齐的单，加上以前没发出去的，逐单按订单现状对齐。重复跑不多发。
     *
     * @param limit 两类各最多处理多少单，剩下的下一轮接着做
     */
    Reissued reissue(Instant paidFrom, Instant paidTo, int limit);

    /**
     * @param tried  处理了多少单
     * @param failed 其中出错的单数；没有买家、没绑次卡的不算出错，记录里看得到
     */
    record Reissued(int tried, int failed) {
    }
}
