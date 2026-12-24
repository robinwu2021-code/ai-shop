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
     * 门店订单退成了一笔款：不是餐饮退菜发起的就记一条。整单已退完的，自动停掉还没开始做的菜，停完这条就算处理好了；
     * 只退了一部分钱说不清是哪几份，留给店员。还分不清是谁退的先存下来，由 {@link #recheckRefunds} 再认。
     * 会向零售查询，不能在事务里调。
     *
     * @param refundNo 这一笔钱的单号，渠道给的
     * @param refundMinor 这一笔的金额
     * @param refundedTotal 这张单累计已退，含这一笔
     * @param refundOrderNo 这笔钱属于零售的哪一次退款，用它认是不是餐饮自己发起的；为空时按金额认
     */
    void recordRefund(String entity, String store, String storeOrderNo, String refundNo, long refundMinor,
            long refundedTotal, String currency, String refundOrderNo);

    /** 恢复任务每轮调用：直接退款还开着、那张单已经退完的，再停一次没做的菜。返回了结了几张单。 */
    int stopRefunded(int limit);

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
