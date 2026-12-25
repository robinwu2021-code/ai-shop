package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 桌台的一段占用。
 *
 * @param sourceKind CHECK 预点单（先吃后付）、PREPAY 先付后吃
 * @param sourceNo 预点单编号，或先付的第一张批次编号
 * @param partySize 用餐人数，取预点单上现在的；先付不问人数，为空
 * @param seats 占座数；整桌占用时是桌台座位数
 * @param endReason CLEARED 清台、MOVED 换桌、拼桌或帐单并到别桌、RELEASED 放台、EXPIRED 用餐时长到了、COMPENSATED 没成：预点单是没开成，先付是没付款；进行中为空
 * @param movedFrom 换桌、拼桌过来的那一次；不是换来的为空
 * @param movedTo 换桌、拼桌换走的那一次；没换走的、帐单并到别桌的为空。与新桌那段的 {@code movedFrom} 是同一个操作号
 */
public record TableOccupancyVO(String tableNo, String sourceKind, String sourceNo, Integer partySize, Integer seats,
        Instant startedAt, Instant endedAt, String endReason, Move movedFrom, Move movedTo) {
    /** 换桌：离开原桌，坐到新桌。 */
    public static final String TRANSFER = "TRANSFER";
    /** 拼桌：原桌还坐着，再加几张桌。 */
    public static final String COMBINE_TABLES = "COMBINE_TABLES";

    /**
     * @param tableNo 对方那张桌：{@code movedFrom} 里是原桌，{@code movedTo} 里是新桌；不止一张时为空，看 {@code tableNos}
     * @param operatorNo 谁换的
     * @param operatorName 姓名在读的时候查；查不到就没有，页面显示编号
     * @param kind {@link #TRANSFER} 或 {@link #COMBINE_TABLES}
     * @param tableNos 对方全部的桌；拼桌时含原来那张
     */
    public record Move(String operationNo, String tableNo, Instant movedAt, String operatorNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String operatorName, String kind, List<String> tableNos) {
        private Move withNames(Map<String, String> names) {
            return new Move(operationNo, tableNo, movedAt, operatorNo,
                    operatorNo == null ? null : names.get(operatorNo), kind, tableNos);
        }
    }

    public TableOccupancyVO withNames(Map<String, String> names) {
        return new TableOccupancyVO(tableNo, sourceKind, sourceNo, partySize, seats, startedAt, endedAt, endReason,
                movedFrom == null ? null : movedFrom.withNames(names),
                movedTo == null ? null : movedTo.withNames(names));
    }
}
