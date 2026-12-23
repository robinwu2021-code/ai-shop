package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ListReq;

/** 要店员处理的点单异常：没进厨房的批次、缺货停做却没退成钱的菜。 */
public interface OrderExceptionService {
    PageData<ExceptionVO> list(String entity, String store, ListReq request);

    /** 同一处理重复提交回原结果；已经用别的方式处理过的回冲突。 */
    ExceptionVO handle(String entity, String store, String actor, HandleReq request);

    /** 恢复任务每轮调用：把受理超过一小时还没有出品单的批次记下来，返回新记的条数。 */
    int recordOverdue(int limit);

    /**
     * 门店订单退了一笔款：不是餐饮退菜发起的，就记一条给店员决定停做还是照做；不自动停厨房。
     * 事件里的单号是渠道的，和餐饮记的退款单号对不上，所以按金额认：{@code refundedTotal}（这张单累计已退）
     * 减去餐饮发起的和已记过的，还有剩才算。分不清时回冲突，由事件重投再认一次。
     */
    void recordRefund(String entity, String store, String storeOrderNo, String refundNo, long refundedTotal,
            String currency);
}
