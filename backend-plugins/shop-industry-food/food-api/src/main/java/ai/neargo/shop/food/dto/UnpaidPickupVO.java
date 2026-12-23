package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * 一张没收清的店员后付外带。
 *
 * @param subOrderNo   零售门店订单号，取餐码从它的订单详情看
 * @param dueMinor     没收的钱；零售这会儿读不到时为空
 * @param pickedUp     餐已经取走
 * @param settlementNo 正在收款的结帐单；没在收款为空
 * @param release      没收款就交餐的那次放行；没有为空
 */
public record UnpaidPickupVO(String batchNo, long version, String orderNo, String subOrderNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String partyName, Long dueMinor, String currency,
        Instant createdAt, boolean pickedUp, @JsonInclude(JsonInclude.Include.NON_NULL) String settlementNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) Release release) {
    public record Release(String operatorNo, Instant at, String reason, long unpaidMinor) {
    }

    /** 作废的结果；{@code unpaidMinor} 是作废时没收的钱 */
    public record Cancelled(String batchNo, String operationNo, long unpaidMinor, String currency) {
    }

    /**
     * {@code batch/get} 里一张后付外带收款的现状。
     *
     * @param dueMinor 还没收的钱，收清或作废后为 0
     */
    public record Payment(boolean collected, long dueMinor, String currency, boolean pickedUp, boolean writtenOff,
            @JsonInclude(JsonInclude.Include.NON_NULL) String settlementNo) {
    }
}
