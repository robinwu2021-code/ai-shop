package ai.neargo.shop.promotion.service;

import ai.neargo.shop.promotion.dto.RechargeIntentCreate;
import ai.neargo.shop.promotion.dto.RechargeIntentPlan;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.SourceRef;
import ai.neargo.shop.spi.promotion.ActivityParticipationPort.ReserveActivity;
import java.util.List;

public interface RechargeIntentService {
    RechargeIntentPlan begin(EntitlementContext context, String entityNo, RechargeIntentCreate command, String key);
    RechargeIntentPlan find(String tenantNo, String intentNo);
    RechargeIntentPlan byRechargeNo(String tenantNo, String rechargeNo);
    /** Pending originals after the cursor, oldest first. Pointers only: recovery reloads the durable plan itself. */
    List<PendingRecharge> pendingAfter(String tenantNo, long afterId, int limit);
    void markSettled(EntitlementContext context, String intentNo);
    void validateParticipation(EntitlementContext context, ReserveActivity command);
    void requireSource(RechargeIntentPlan plan, SourceRef source);

    record PendingRecharge(long cursorId, String entityNo, String operatorNo, String rechargeNo) { }
}
