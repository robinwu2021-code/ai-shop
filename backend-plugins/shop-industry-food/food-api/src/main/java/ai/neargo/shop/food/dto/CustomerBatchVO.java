package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;

/**
 * 顾客「我的先付单」的一行。{@code status} 是餐饮这边的批次状态，{@code coreStatus} 是零售订单状态
 * （与 {@link DiningOrderBatchVO#coreStatus()} 同一取值），零售暂时读不到时没有。金额是下单时确认的应付。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CustomerBatchVO(String batchNo, String storeNo, String storeName, String tableNo, String fulfillment,
        String status, String coreStatus, Long amountMinor, String currency, Instant createdAt,
        List<DiningBatchItemVO> items) {
}
