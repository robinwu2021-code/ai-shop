package ai.neargo.shop.spi.trade;

import java.util.List;

/**
 * 行业结帐建门店订单（订单改造 V2，调用链 §2.2 第 3 步）：餐饮后付一桌结帐时把所有加菜合成一张门店订单，美业送审、
 * H5 预约线上付把一批服务建成一张门店订单（TDD-美业结账改走零售门店订单），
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
     * @param caller        行业：{@code FOOD}、{@code BEAUTY}（允许的履约方式与行价规则见零售的行业策略表）
     * @param fulfillment   履约方式：餐饮后付堂食 {@code DINE_IN}；美业到店服务 {@code STORE_VERIFY}
     * @param discountMinor 整单优惠（≥ 0）：行合计 − 应收
     * @param memberNo      柜台会员号（可空）：同零售收银，换成会员的 userNo 记为订单买家，不是本店会员回 NOT_FOUND
     * @param buyerUserNo   顾客自己下单（H5）的 userNo（可空）：直接记为订单买家。与 {@code memberNo} 至多给一个
     */
    record CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
            String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor,
            String memberNo, String buyerUserNo) {
        public CreateCommand {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }

        /** 没有买家（餐饮整桌结帐） */
        public CreateCommand(String entityNo, String storeNo, String operatorNo, String caller, String fulfillment,
                String clientOrderNo, String idempotencyKey, String currency, List<Line> lines, long discountMinor) {
            this(entityNo, storeNo, operatorNo, caller, fulfillment, clientOrderNo, idempotencyKey, currency, lines,
                    discountMinor, null, null);
        }
    }

    /**
     * @param storeOrderNo 门店订单号
     * @param status       AWAITING_PAYMENT / PAID / CANCELLED / REFUNDED（门店销售单的对外状态）
     * @param paidMinor    收进来的合计，退款不减
     * @param refundedMinor 退成的累计；净收 = {@code paidMinor − refundedMinor}
     */
    record View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
            long paidMinor, long refundedMinor) {
        /** 没退过款 */
        public View(String storeOrderNo, String clientOrderNo, String status, String currency, long totalMinor,
                long paidMinor) {
            this(storeOrderNo, clientOrderNo, status, currency, totalMinor, paidMinor, 0);
        }

        /** 对外状态：已建单、未付清。 */
        public static final String AWAITING_PAYMENT = "AWAITING_PAYMENT";
        /** 对外状态：已付清。 */
        public static final String PAID = "PAID";
        /** 对外状态：已取消。 */
        public static final String CANCELLED = "CANCELLED";
        /** 对外状态：已全额退款。 */
        public static final String REFUNDED = "REFUNDED";
    }

    View create(CreateCommand command);

    View get(String entityNo, String storeNo, String storeOrderNo);

    /**
     * 取消没付款的单（美业预约改项目、取消、爽约）：同门店订单的取消 —— 已取消的原样返回；已付、部分付款、收款进行中的拒绝
     * （{@code STORE_ORDER_STATE_INVALID} / {@code STORE_ORDER_COLLECTION_PENDING} / {@code STORE_ORDER_TERMINAL_PAYMENT_IN_PROGRESS}）。
     *
     * @param operatorNo 操作人；没有店员（H5、定时任务）记 {@code SYSTEM}
     */
    View cancel(String entityNo, String storeNo, String operatorNo, String storeOrderNo, String reason);
}
