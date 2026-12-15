package ai.neargo.shop.trade.service;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 订单页查询（订单改造 Q1、Q4，调用链 §5.1、§5.4）：门店订单 › 订单、线上订单两个页面，每个标签一条 SQL，游标翻页、不 COUNT(*)。
 * 门店订单（{@code STORE}）按结帐时间排，线上（{@code ONLINE}、{@code PLATFORM}）按下单时间排。
 */
public interface OrderPageQueryService {

    /**
     * @param orderChannels 必填：STORE，或 ONLINE / PLATFORM（可同时给）
     * @param payStates     门店订单标签：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID
     * @param progresses    线上订单标签：NEW、PREPARING、READY_PICKUP、READY_SHIP、READY_COURIER、DELIVERING、DONE、CANCELLED
     * @param caller        行业：RETAIL（连同空值的存量单）、FOOD、BEAUTY；空 = 不分
     */
    record Query(List<String> orderChannels, List<String> payStates, List<String> progresses, LocalDate from,
                 LocalDate to, String caller, String cursor, int size) { }

    /**
     * 一行。{@code itemSummary} 是第一件商品名，{@code itemCount} 是件数合计；{@code cardLast4} 有刷卡收款时才有（取最近一笔）。
     * 时间都是毫秒。
     */
    record Row(String orderNo, String storeOrderNo, String payGroupNo, String storeNo, String orderChannel,
               String caller, String status, String payState, String progress, String paySummary, String fulfillment,
               long payAmount, long refundedMinor, String currency, String itemSummary, int itemCount,
               String cardLast4, Long checkoutAt, long createdAt, Long paidAt) { }

    record Page(List<Row> items, String nextCursor) { }

    /** {@code storeNos} 为空集合时一行都不给；为 null 时不按门店过滤（属主看全部门店） */
    Page page(String merchantNo, Collection<String> storeNos, Query query);

    /** 标签计数：门店订单按 payState、线上按 progress 分组（同一组条件，不含游标和本维度自身的筛选） */
    Map<String, Long> summary(String merchantNo, Collection<String> storeNos, Query query);
}
