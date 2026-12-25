package ai.neargo.shop.spi.trade;

import java.math.BigDecimal;
import java.util.List;

/**
 * 行业单付款后按行退款（TDD-餐饮付款后退菜退款）：钱走门店订单统一退款，这里只多一层「哪几行、退几件」。
 * 拒绝（超额、状态不对）作为结果回来而不是抛错：独立部署时内部接口只传得动几种通用错误码。
 */
public interface IndustryOrderRefundPort {
    String SUCCEEDED = "SUCCEEDED";
    String PROCESSING = "PROCESSING";
    String FAILED = "FAILED";
    String REFUSED = "REFUSED";

    /**
     * 门店订单的一行；{@code sourceBatchNo} 只有结帐单的行才有，{@code sourceComponentRef} 只有行业端口建的单才有。
     *
     * @param paidMinor     这一行实付（整行合计，优惠已摊）
     * @param refundedMinor 这一行按份退掉的钱；整单只按金额退的分不到行上，不在里面
     */
    record Item(long orderItemId, String sourceBatchNo, String sourceComponentRef, String skuNo, int quantity,
                int refundedQuantity, long paidMinor, long refundedMinor) { }

    record Line(long orderItemId, int quantity) { }

    /**
     * 按行退给 {@code lines}，按金额退给 {@code amountMinor}；补退失败的那部分只按金额，行上的已退数不再动。
     * 到店服务单、零售门店单可以两样一起给：按行算出的金额与 {@code amountMinor} 不一致就抛
     * {@code AFTERSALE_AMOUNT_INVALID}，一分不退。
     */
    record Command(String entityNo, String storeNo, String operatorNo, String storeOrderNo, List<Line> lines,
                   Long amountMinor, String reason, String requestKey) { }

    record Leg(String kind, String paymentMethod, String payOrderNo, long amountMinor, String outcome,
               String failCode) { }

    /**
     * {@code status}：现金要店员退给顾客也算 {@code SUCCEEDED}；要去终端刷卡退、或通道还没回结果是 {@code PROCESSING}；
     * 有一笔退不成就是 {@code FAILED}；整张没受理是 {@code REFUSED}（{@code failCode} 是错误码名）。
     */
    record View(String refundNo, String storeOrderNo, String status, long amountMinor, long failedMinor,
                String currency, List<Leg> legs, String failCode, Long refundableMinor) { }

    /** {@code cancelled} 是这个组件累计停做的数量（含以前退的），重发同一份不会多放 */
    record Release(String sourceComponentRef, BigDecimal cancelled) { }

    List<Item> items(String entityNo, String storeNo, String storeOrderNo);

    /** 按行试算，不写库、不占额度 */
    View preview(Command command);

    /** 同一请求键重放回同一次退款 */
    View refund(Command command);

    View get(String entityNo, String storeNo, String storeOrderNo, String refundNo);

    /** 没做的那几份放回库存；{@code orderNo} 是行业单的支付单号。这张单没锁过库存时什么都不做 */
    void releaseStock(String entityNo, String storeNo, String orderNo, String operationNo, List<Release> releases);

    /**
     * 后付单收款之后又退掉的份数不用再交；剩下的都交过了，单随之完成。不动钱，不动库存。
     *
     * <p>单已完成、已取消、已退款时什么都不做。正在记交付或改单时抛 {@code CONFLICT}，稍后原样再报。
     * 先付单（按已退的份数算）、外送单（等送达）、单上没有的组件抛 {@code BAD_REQUEST}。
     *
     * @param orderNo 后付点菜单的支付单号，与 {@link #releaseStock} 同一个
     * @param waived  每个组件累计不用再交几份：没交就停做的、做好没交就报损的都算，收款前退的也算；
     *                已经交给顾客又退的不算。重发、乱序都按累计数，不会多减
     */
    default void waive(String entityNo, String storeNo, String orderNo, String operatorNo, List<Release> waived) {
        throw new UnsupportedOperationException("waive");
    }
}
