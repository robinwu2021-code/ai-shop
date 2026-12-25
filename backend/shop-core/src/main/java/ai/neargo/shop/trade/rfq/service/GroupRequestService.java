package ai.neargo.shop.trade.rfq.service;

import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.OpsQuoteVO;
import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.QuoteRevisionVO;
import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.QuoteVO;
import ai.neargo.shop.trade.rfq.dto.GroupRequestVOs.RequestVO;

import java.util.List;

/**
 * 求团与报价（[API 清单 §2.8 / §3.8]）。列表与详情游客可看 —— 分享出去的链接要能打开。
 * 拼团在 {@code promotion} 包，两者没有共用的表。
 */
public interface GroupRequestService {

    /** 求团：发起人确认收货，需求单收口 */
    RequestVO confirmRequest(String requestNo);

    RequestVO createRequest(CreateRequestCommand cmd);

    List<RequestVO> requestList();

    RequestVO requestDetail(String requestNo);

    /** +1 / 取消。**是意向不是订单**。 */
    RequestVO toggleInterest(String requestNo);

    List<QuoteVO> quotes(String requestNo);

    /** 发起人选定报价 → **锁价**（ADR-003）。 */
    RequestVO choose(String requestNo, String quoteNo);

    /** 改价公示（C 端读）。 */
    List<QuoteRevisionVO> priceHistory(String requestNo);

    List<RequestVO> pool();

    QuoteVO quote(String merchantNo, String requestNo, QuoteCommand cmd);

    QuoteVO revise(String merchantNo, String quoteNo, QuoteCommand cmd);

    // ---------------------------------------------------------------- 平台侧（P-8.2）

    /**
     * 所有需求单（平台视角，不按用户过滤）。
     *
     * <p>{@link #requestList()} 按当前登录者过滤——只看自己的；
     * 这一条是运营端全量视图：哪个邻居在等什么货、报价到了哪一步。
     *
     * @param status  为空给全部；传 {@code COLLECTING} / {@code QUOTED} / {@code CLOSED}
     * @param keyword 需求单号 / 标题 / 发起人昵称，可空
     */
    List<RequestVO> opsDemands(String status, String keyword);

    /**
     * 平台报价列表。**不按 merchantNo 过滤**——平台要看到所有商家的报价。
     *
     * @param status  为空给全部；传 {@code BREACH} 就是毁约档
     * @param keyword 报价单号 / 需求标题 / 商家名，可空
     */
    List<OpsQuoteVO> opsQuotes(String status, String keyword);

    /**
     * 平台改价（P-8.2.4）。留痕走与商家改价同一条路径，公示的是同一份价格历史。
     *
     * <p>为什么平台要能改价：报价写错一位数（12.00 打成 1.20）而商家联系不上时，
     * 用户已经按错价下了单。撤回整条报价会让已下单的人莫名其妙，改价+留痕才说得清。
     */
    QuoteVO opsRevisePrice(String quoteNo, long unitPriceMinor, String reason, String operatorNo);

    /**
     * 判定毁约（P-8.2.5）。报价置 {@code BREACH}，<b>同时写一条商家违规</b>，
     * 计入 {@code breach_count} —— 那个数字直接公示在报价卡上（ADR-003）。
     *
     * <p>不可撤销：毁约判定影响商家准入，要撤只能走申诉流程另开一条记录，
     * 而不是把这条抹掉。抹得掉的处置等于没有处置。
     */
    QuoteVO markBreach(String quoteNo, String detail, String operatorNo);

    record CreateRequestCommand(String title, String description, List<String> images,
                                int expectCount, int days) {
    }

    record QuoteCommand(long unitPriceMinor, int minQty, String note, int validDays) {
    }

    /**
     * 这家店<b>还能报价</b>的求团需求数（工作台待办）。
     *
     * <p>「还能」有两层：需求本身仍在收集/已有报价（{@code COLLECTING}/{@code QUOTED}），
     * 且**这家店还没报过**。不排掉自己已报的，商家会看到一个永远降不下去的待办 ——
     * 他每报一单，那个数字纹丝不动。
     */
    int quotableCount(String merchantNo);
}
