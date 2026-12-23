package ai.neargo.shop.trade.support;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort;
import ai.neargo.shop.store.entity.OrdFulfillment;

/**
 * 行业单的交付写进 {@code ord_fulfillment} 时的取值。表里只记办到哪一步（{@code status}）和结果（{@code stage}），
 * 对行业插件返回的状态词由 {@link #receiptStatus} 还原。
 *
 * <p>同一张表还装自送任务（{@code DeliveryTaskCodes}），靠 {@code source_system} 分开：自送固定是 {@code SELF}，
 * 行业单是行业自己的来源。查询必须带上这个条件。
 */
public final class IndustryFulfillmentCodes {
    /** {@code status}：已受理，库存还没出 */
    public static final String PENDING = "PENDING";
    /** {@code status}：结果不明，等补做；或渠道单正在推进 */
    public static final String DOING = "DOING";
    /** {@code status}：办完了，结果看 {@code stage} */
    public static final String DELIVERED = "DELIVERED";

    /** {@code stage}：交了一部分 */
    public static final String PARTIAL = "PARTIAL";
    /** {@code stage}：全部交完，订单已完成 */
    public static final String VERIFIED = "VERIFIED";
    /** {@code stage}：全部交完，等顾客确认 */
    public static final String BUYER_CONFIRM_PENDING = IndustryFulfillmentPort.BUYER_CONFIRM_PENDING;
    /** {@code stage}：全部交给骑手 */
    public static final String HANDOVER_COMPLETE = IndustryFulfillmentPort.HANDOVER_COMPLETE;
    /** {@code stage}：渠道单的出库凭据已核对，只在推进订单状态的那个事务里出现 */
    public static final String PROOF_VALIDATED = "PROOF_VALIDATED";

    private IndustryFulfillmentCodes() {
    }

    /** 端口上的履约方式 → {@code fulfillment_kind} */
    public static String kind(String portKind) {
        return switch (portKind) {
            case Fulfillments.STORE_VERIFY -> "SERVICE";
            case "DELIVERY_HANDOVER" -> "SELF_DELIVERY";
            default -> portKind;
        };
    }

    /** 办完了，不会再变 */
    public static boolean delivered(OrdFulfillment row) {
        return DELIVERED.equals(row.getStatus());
    }

    /** 对行业插件返回的状态词 */
    public static String receiptStatus(OrdFulfillment row) {
        if (delivered(row)) return row.getStage();
        return PENDING.equals(row.getStatus()) ? "PREPARED" : "UNKNOWN";
    }
}
