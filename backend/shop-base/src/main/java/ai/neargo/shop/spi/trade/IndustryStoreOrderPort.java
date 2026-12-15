package ai.neargo.shop.spi.trade;

import java.util.List;

/**
 * 行业结帐建门店订单（订单改造 V2，调用链 §2.2 第 3 步）：餐饮后付一桌结帐时把所有加菜合成一张门店订单，
 * 之后刷卡、扫码、付款链接、现金都走通用的门店订单收款（C3–C5、C8），行业不再有自己的收款路径。
 *
 * <p>嵌入部署直接调核心；餐饮独立部署经 {@link IndustryStoreOrderInternalApi}（{@code POST /internal/trade/store-orders}）。
 * 同一门店同一 {@code clientOrderNo} 只建一张，再送回原单（餐饮用结帐单号）。
 */
public interface IndustryStoreOrderPort {

    /**
     * 一行汇总后的商品。
     *
     * @param sourceBatchNo 来源批次（{@code ord_item.source_batch_no}）
     * @param skuNo         商品 SKU；空 = 费用行（按 {@code name} 记自订行）
     * @param amountMinor   行金额（已扣退菜、优惠），{@code quantity} 只作显示
     */
    record Line(String sourceBatchNo, String skuNo, String name, int quantity, long amountMinor) { }

    /**
     * @param caller        行业：{@code FOOD}
     * @param fulfillment   履约方式：餐饮后付堂食 {@code DINE_IN}
     * @param discountMinor 整单优惠（≥ 0）：行合计 − 应收
     */
    record CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
            String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor) {
        public CreateCommand {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /**
     * @param storeOrderNo 门店订单号
     * @param status       AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED（门店销售单的对外状态）
     */
    record View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
            long paidMinor) { }

    View create(CreateCommand command);

    View get(String entityNo, String storeNo, String storeOrderNo);
}
