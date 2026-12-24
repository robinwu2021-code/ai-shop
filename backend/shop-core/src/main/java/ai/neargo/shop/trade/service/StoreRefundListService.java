package ai.neargo.shop.trade.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 门店退款单列表（TDD-Pocket只读数据补充 §7.2）。只读本库，不向渠道回查；要最新结果时查那一笔的进度。
 */
public interface StoreRefundListService {

    /**
     * 按发起时间倒序，游标翻页，不计总数。
     *
     * @param states 空 = 全部；取值见 {@link ai.neargo.shop.trade.payment.StoreRefundCodes.State}
     * @param from   发起日期，门店市场的日期，含当天；空 = 今天。{@code to} 同，跨度上限与收款列表相同
     */
    record Query(List<String> states, LocalDate from, LocalDate to, String cursor, int size) { }

    /**
     * 一次退款里的一笔（退到哪笔收款）。{@code kind}、{@code paymentMethod} 与 {@link StoreOrderRefundService.Leg} 相同。
     *
     * @param failMessage 失败原因，按请求语言给店员看的话；没失败为空
     */
    record Leg(String kind, String paymentMethod, String payOrderNo, long amountMinor, String state, String failCode,
               String failMessage) { }

    /**
     * 一次退款。时间是毫秒。
     *
     * @param origin       从哪来，决定去哪里查进度，见 {@link ai.neargo.shop.trade.payment.StoreRefundCodes.Origin}
     * @param storeOrderNo 没有挂订单的线下收款退回时为空
     * @param afterSaleNo  替售后退的才有
     * @param amountMinor  各笔合计，失败的也算在内
     * @param state        各笔里最要紧的一个
     * @param operatorNo   经手人员工号；在支付那边退的可能没有
     * @param operatorName 在店里的显示名，没填过为空
     * @param finishedAt   全部有结果的时间；还没结束为空
     */
    record Row(String refundNo, String origin, String storeOrderNo, String afterSaleNo, long amountMinor, String currency,
               String state, String operatorNo, String operatorName, long requestedAt, Long finishedAt, List<Leg> legs) { }

    record Page(List<Row> items, String nextCursor) { }

    Page page(String entityNo, String storeNo, Query query);

    /** 一笔 near-pay 退款退的是哪张门店订单、哪笔支付 */
    record PaySource(String storeOrderNo, String payOrderNo) { }

    /** 按 near-pay 退款单号查；不属于门店订单的不在结果里 */
    Map<String, PaySource> paySources(String entityNo, Collection<String> refundNos);
}
