package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ListReq;
import java.time.Instant;
import java.util.List;

/** 要店员处理的点单异常：没进厨房的批次、缺货停做却没退成钱的菜。 */
public interface OrderExceptionService {
    PageData<ExceptionVO> list(String entity, String store, ListReq request);

    /** 同一处理重复提交回原结果；已经用别的方式处理过的回冲突。 */
    ExceptionVO handle(String entity, String store, String actor, HandleReq request);

    /** 恢复任务每轮调用：把受理超过一小时还没有出品单的批次记下来，返回新记的条数。 */
    int recordOverdue(int limit);

    /**
     * 门店订单退成了一笔款：不是餐饮退菜发起的，就记一条给店员决定停做还是照做；不自动停厨房。
     * 事件里的单号是渠道的，和餐饮记的退款单号对不上，所以按金额认。还分不清的先存下来，由 {@link #recheckRefunds} 再认。
     * 会向零售查询，不能在事务里调。
     *
     * @param refundMinor 这一笔的金额
     * @param refundedTotal 这张单累计已退，含这一笔
     */
    void recordRefund(String entity, String store, String storeOrderNo, String refundNo, long refundMinor,
            long refundedTotal, String currency);

    /**
     * 恢复任务每轮调用：把还分不清的直接退款再认一次，返回有了结论的条数。不限时间，直到分清。
     * 每次都会问到支付渠道，所以越久隔得越开：前 2 小时每轮，之后隔 30 分钟，满 24 小时后隔 4 小时。
     */
    int recheckRefunds(int limit);

    /** 恢复任务每轮调用：转成的退菜已经撤回、驳回，异常却没来得及重新打开的，补上。返回补了几条。 */
    int reopenWithdrawn(int limit);

    /** 满 24 小时还没分清的直接退款，只给平台看。 */
    List<CheckingRefund> undecidedRefunds(String entity, String store);

    record CheckingRefund(String exceptionNo, String storeOrderNo, long refundMinor, String currency,
            Instant createdAt) {}
}
