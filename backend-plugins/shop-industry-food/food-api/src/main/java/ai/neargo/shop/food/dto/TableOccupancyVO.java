package ai.neargo.shop.food.dto;

import java.time.Instant;

/**
 * 桌台的一段占用。
 *
 * @param sourceKind CHECK 预点单（先吃后付）、PREPAY 先付后吃
 * @param sourceNo 预点单编号，或先付的第一张批次编号
 * @param partySize 占座数；先付不问人数，是桌台座位数
 * @param endReason CLEARED 清台、MOVED 换桌或并桌、RELEASED 放台、EXPIRED 用餐时长到了、COMPENSATED 没开成或没付；进行中为空
 * @param movedFrom 先付换桌换过来的那一次；不是换来的为空
 * @param movedTo 先付换桌换走的那一次；没换走的为空。与新桌那段的 {@code movedFrom} 是同一个操作号
 */
public record TableOccupancyVO(String tableNo, String sourceKind, String sourceNo, Integer partySize,
        Instant startedAt, Instant endedAt, String endReason, Move movedFrom, Move movedTo) {
    /**
     * @param tableNo 对方那张桌：{@code movedFrom} 里是原桌，{@code movedTo} 里是新桌
     * @param operatorNo 谁换的
     */
    public record Move(String operationNo, String tableNo, Instant movedAt, String operatorNo) {
    }
}
