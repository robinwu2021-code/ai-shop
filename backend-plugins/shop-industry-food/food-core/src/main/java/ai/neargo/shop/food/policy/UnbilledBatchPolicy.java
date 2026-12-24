package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import tools.jackson.databind.ObjectMapper;

/**
 * 哪些批次不建零售订单：先吃后付、堂食、挂在预点单上，而且写批次时门店设定里开了
 * {@link StoreTradingOptions#POSTPAY_DEFER_RETAIL_ORDER}。看的是冻结在批次上的门店设定，
 * 所以中途改开关不会让同一个批次走到一半换走法。
 */
public final class UnbilledBatchPolicy {
    private UnbilledBatchPolicy() {}

    public static boolean matches(FnbOrderBatch batch, ObjectMapper json) {
        if (!"POSTPAY".equals(batch.getPayMode()) || !"DINE_IN".equals(batch.getFulfillment())
                || batch.getCheckNo() == null || batch.getFrozenRequest() == null) return false;
        for (var capability : json.readTree(batch.getFrozenRequest()).path("policy").path("capabilities"))
            if (StoreTradingOptions.POSTPAY_DEFER_RETAIL_ORDER.equals(capability.asString())) return true;
        return false;
    }
}
