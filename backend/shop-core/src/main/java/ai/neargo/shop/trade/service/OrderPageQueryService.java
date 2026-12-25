package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.dto.MerchantOrderFullVO;
import ai.neargo.shop.trade.dto.PaymentExceptionVO;
import ai.neargo.shop.trade.dto.ServiceDeliveryVO;
import ai.neargo.shop.trade.payment.OfflineReceiptCodes;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 订单页查询（订单改造 Q1、Q4，调用链 §5.1、§5.4）：门店订单 › 订单、线上订单两个页面，每个标签一条 SQL，游标翻页、不 COUNT(*)。
 * 门店订单（{@code STORE}）按结帐时间排，线上（{@code ONLINE}、{@code PLATFORM}）按下单时间排。
 */
public interface OrderPageQueryService {

    /** 订单列表的默认条件：堂食一桌只列结帐单，不列每次点菜；单独收过款的点菜单不进结帐单，照列。外带、外送的照列：店里按它备餐、取餐，后付外带的收款单在门店订单里另有一行 */
    String WITHOUT_DINE_BATCHES = "(order_kind <> 'DINE_BATCH' OR COALESCE(fulfillment,'') <> 'DINE_IN' OR paid_at IS NOT NULL)";

    /**
     * @param orderChannels 必填：STORE，或 ONLINE / PLATFORM（可同时给）
     * @param payStates     门店订单标签：UNPAID、PAID、PARTIAL_REFUNDED、REFUNDED、CANCELLED、PLATFORM_PAID
     * @param progresses    线上订单标签：NEW、PREPARING、READY_PICKUP、READY_SHIP、READY_COURIER、DELIVERING、DONE、CANCELLED
     * @param orderKinds    订单类型：NORMAL、QUICK_PAY、DINE_BATCH；空 = 不给快捷支付和堂食点菜单（{@link #WITHOUT_DINE_BATCHES}）
     * @param entries       收款入口：尝试表的 entry（{@link CollectionEntry}），或 CASH 现金
     * @param q             搜索：订单号（可只输后几位）、本地单号、支付单号、卡号末四码、应付金额
     * @param caller        行业：RETAIL（连同空值的存量单）、FOOD、BEAUTY；空 = 不分
     */
    record Query(List<String> orderChannels, List<String> payStates, List<String> progresses, LocalDate from,
                 LocalDate to, String caller, String cursor, int size, List<String> orderKinds, List<String> entries,
                 String q) { }

    /**
     * 一行。{@code itemSummary} 是第一件商品名，{@code itemCount} 是件数合计；{@code cardLast4} 有刷卡收款时才有（取最近一笔）。
     * 时间都是毫秒。{@code entry} 是付成的那次收款的入口（没付成取最近一次，现金为 CASH）；{@code collectState}：COLLECTING 收款中、
     * TO_CONFIRM 结果待确认；{@code refundState} 在途或失败的退款：TERMINAL_REQUIRED 待到终端执行、PROCESSING 处理中、
     * TO_CONFIRM 结果待确认、FAILED 最近一次失败。没有这些情况为空。
     *
     * @param paySummary     旧字段：已入账收款的方式，库里的词，去重后用 {@code +} 连接；分不出外接刷卡机与终端刷卡
     * @param paymentMethods 已入账收款的方式，去重；取值与订单详情的 {@code paymentMethod} 相同（线下收款是
     *                       {@link OfflineReceiptCodes#METHODS}）。没收款、没记方式的给空数组
     * @param refundedItemCount 已退几件，各行合计；按金额退、没选商品的不计
     */
    record Row(String orderNo, String storeOrderNo, String payGroupNo, String storeNo, String orderChannel,
               String caller, String status, String payState, String progress, String paySummary, String fulfillment,
               long payAmount, long refundedMinor, String currency, String itemSummary, int itemCount,
               String cardLast4, Long checkoutAt, long createdAt, Long paidAt,
               String orderKind, String remark, String operatorNo, String entry, String payOrderNo, String collectState,
               String refundState, List<String> paymentMethods, int refundedItemCount) { }

    record Page(List<Row> items, String nextCursor) { }

    /** {@code storeNos} 为空集合时一行都不给；为 null 时不按门店过滤（属主看全部门店） */
    Page page(String merchantNo, Collection<String> storeNos, Query query);

    /** 标签计数：门店订单按 payState、线上按 progress 分组（同一组条件，不含游标和本维度自身的筛选） */
    Map<String, Long> summary(String merchantNo, Collection<String> storeNos, Query query);

    // ------------------------------------------------------------------ 运营端（订单领域 G4、G7、G8）

    /**
     * 运营端一行：比商家端多商家编号与名称（下单时的快照，没有快照的给现名）。
     * {@code order.entry} 与商家端不同：建失败、被换掉的收款尝试不算，与 {@code entries} 筛选同一口径，都不算时为空。
     */
    record OpsRow(String merchantNo, String merchantName, Row order) { }

    record OpsPage(List<OpsRow> items, String nextCursor) { }

    /**
     * 运营端门店订单，按登录人的数据域过滤。跨门店没有按结帐时间的索引，所以按建单先后排（{@code cursor} 是上一页最后一行的 id）；
     * 日期仍按结帐时间筛。{@code orderKinds} 为空时给全部类型；{@code q} 只认订单号、支付单号，选了门店再认本地单号。
     */
    OpsPage opsPage(String merchantNo, String storeNo, Query query);

    record OpsItem(String lineNo, String title, String skuNo, long qty, long price, long amount, long refundedQty,
                   long refundedMinor) { }

    /** 一次收款尝试；{@code cardLast4} 只有末四码 */
    record OpsAttempt(String attemptNo, String entry, String status, long amountMinor, Long paidMinor, long refundedMinor,
                      String currency, String payOrderNo, String terminalNo, String payChannel, String paymentMethod,
                      String channelTradeNo, String cardBrand, String cardLast4, String failCode, String operatorNo,
                      Long createdAt, Long paidAt, Long settledAt, Long expireAt) { }

    /** 一行收款流水；退款为负数，{@code correctsRecordNo} 是被退的那一行；{@code method} 与 {@link Row#paymentMethods} 同一套词 */
    record OpsPayment(String recordNo, String purpose, String source, String method, String entry, long amountMinor,
                      String currency, String status, String payOrderNo, String payChannel, String exceptionReason,
                      String correctsRecordNo, String refundNo, String note, String recordedBy, Long receivedAt) { }

    /** 一次退款动作：CARD 终端执行、CASH 退现金、COLLECT 原路退 */
    record OpsRefund(String no, String kind, String status, long amountMinor, String currency, String reason,
                     String payOrderNo, String refundNo, String operatorNo, String approverNo, String failCode,
                     Long createdAt, Long settledAt) { }

    /** 一行状态记录；{@code action}、{@code params} 同商家端完整详情的操作纪录（{@link MerchantOrderFullVO.Operation}） */
    record OpsEvent(String event, String fromStatus, String status, String label, String operatorType, String operatorNo,
                    Long at, String action, Map<String, String> params) { }

    /**
     * @param deliveries        每行服务做了几份，没有登记过的给空数组
     * @param paymentExceptions 多收的付款，只供显示，不算进订单金额与收款；没有的给空数组
     */
    record OpsDetail(OpsRow order, List<OpsItem> items, List<OpsAttempt> attempts, List<OpsPayment> payments,
                     List<OpsRefund> refunds, List<OpsEvent> timeline, List<ServiceDeliveryVO> deliveries,
                     List<PaymentExceptionVO> paymentExceptions) { }

    /** 不在数据域里的单与不存在的单一样，抛 NOT_FOUND */
    OpsDetail opsDetail(String storeOrderNo);
}
