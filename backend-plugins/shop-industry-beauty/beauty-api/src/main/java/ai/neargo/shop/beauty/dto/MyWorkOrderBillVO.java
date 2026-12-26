package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 顾客看自己的服务单账单（TDD-美业顾客自助付款与加项确认 §2.2）。金额是最小货币单位，{@code null} 是现在不知道，不是 0。
 *
 * @param revision 服务单版本，付款时原样带回
 * @param items 各项；{@code amountMinor} 只供显示，要付多少看 {@code dueMinor}（还没结的项目优惠不分到行上）
 * @param dueMinor 顾客现在能付的，付款时原样带回
 * @param paidMinor 收进来的合计，退款不减
 * @param blockReason 要到柜台付、或暂时查不到的原因；{@code PAYABLE} 时有值，是另有项目要到柜台结
 * @param proposal 等这位顾客确认的加项；没有、或这个账号只能帮忙付款时为空
 * @param dueWithProposalMinor 加了以后一共要付多少；{@code dueMinor} 不知道时为空
 * @param storeName 门店名；暂时查不到为空
 * @param timezone 门店时区，时刻按它显示；没有为空
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyWorkOrderBillVO(String workOrderNo, long revision, String currency, List<Item> items, Long dueMinor,
        long paidMinor, long refundedMinor, String payState, String blockReason,
        ItemProposalVO proposal, Long dueWithProposalMinor, String storeName, String timezone) {
    /** 能付。 */
    public static final String PAYABLE = "PAYABLE";
    /** 正在建单、取消，或结果还不明：继续查，不要再付。 */
    public static final String PROCESSING = "PROCESSING";
    /** 都付清了。 */
    public static final String PAID = "PAID";
    /** 没有要付的：免费补做、都退了。 */
    public static final String NONE = "NONE";
    /** 要到柜台付。 */
    public static final String STAFF_ONLY = "STAFF_ONLY";

    public MyWorkOrderBillVO(String workOrderNo, long revision, String currency, List<Item> items, Long dueMinor,
            long paidMinor, long refundedMinor, String payState, String blockReason) {
        this(workOrderNo, revision, currency, items, dueMinor, paidMinor, refundedMinor, payState, blockReason, null,
                null, null, null);
    }

    public MyWorkOrderBillVO {
        items = List.copyOf(items);
    }

    /**
     * @param name 暂时查不到为空
     * @param state {@link #UNPAID}、{@link #PROCESSING}、{@link #PAID}、{@link #REFUNDED}、{@link #FREE}
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Item(String skuNo, String name, int quantity, Long amountMinor, String state) {
        public static final String UNPAID = "UNPAID";
        public static final String PROCESSING = "PROCESSING";
        public static final String PAID = "PAID";
        /** 这一行整个退了。 */
        public static final String REFUNDED = "REFUNDED";
        /** 免费补做的那一项。 */
        public static final String FREE = "FREE";
    }
}
