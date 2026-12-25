package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 顾客看自己的一笔预约：清单每行与详情同一个形状（TDD-美业顾客预约后端补齐 §2）。
 *
 * @param storeName        暂时查不到为空
 * @param address          门店地址；没填或暂时查不到为空
 * @param storePhone       门店的对外电话；没填或暂时查不到为空
 * @param items            当前安排的每一项，含到店后加的；作废的不在里面
 * @param priceMinor       各项价格合计，免费补做的算 0；没排定的为空。建了门店订单的，应付以 payment 为准
 * @param currency         暂时查不到为空
 * @param timezone         约的时候记下的门店时区；早期没记的为空
 * @param paymentState     {@link AppointmentSummaryVO#UNPAID} 等三种；已取消、爽约的为空
 * @param availableActions 现在能做的：{@link #CHANGE}、{@link #CANCEL}、{@link #PAY}；提交时仍会再判
 * @param cancelUntil      在这之前可以自己取消；门店不让自己取消、或不是已确认的预约为空
 * @param cancelBlockedReason 已确认但现在不能自己取消的明细码，与真的去取消时报的相同；能取消为空
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyBookingVO(String storeNo, String storeName, String address, String storePhone,
        OffsetDateTime startAt, OffsetDateTime endAt,
        List<AppointmentSummaryVO.Item> items, Long priceMinor, String currency, String timezone,
        String paymentState, List<String> availableActions, OffsetDateTime cancelUntil, String cancelBlockedReason) {
    /** 改时间、技师或项目。 */
    public static final String CHANGE = "CHANGE";
    /** 自己取消。 */
    public static final String CANCEL = "CANCEL";
    /** 线上付。 */
    public static final String PAY = "PAY";
}
