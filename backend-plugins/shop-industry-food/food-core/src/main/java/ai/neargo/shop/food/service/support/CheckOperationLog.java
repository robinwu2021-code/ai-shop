package ai.neargo.shop.food.service.support;

import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.policy.FoodCommandFingerprint;
import java.time.Clock;
import tools.jackson.databind.ObjectMapper;

/** 赠菜、合并、按份拆写进预点单的操作记录，整桌操作记录读它。 */
public record CheckOperationLog(OperationReceiptMapper receipts, ObjectMapper json, Clock clock) {
    /** 在调用方的行业库事务里写一条；{@code result} 是这个动作自己的明细 */
    public void write(String entity, String store, String actor, String checkNo, String action, String operation,
            String reason, String key, Object result) {
        var row = new FnbOperationReceipt();
        row.setTenantNo("MAIN");
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy(actor);
        row.setUpdatedBy(actor);
        row.setCreatedAt(RowTimes.local(clock.instant()));
        row.setUpdatedAt(row.getCreatedAt());
        row.setEntityNo(entity);
        row.setStoreNo(store);
        row.setOperationNo(operation);
        row.setObjectType("CHECK");
        row.setObjectNo(checkNo);
        row.setAction(action);
        row.setRequestNo(FoodCommandFingerprint.hash(key));
        row.setOperatorNo(actor);
        row.setReason(reason);
        row.setResultJson(json.writeValueAsString(result));
        receipts.insert(row);
    }
}
