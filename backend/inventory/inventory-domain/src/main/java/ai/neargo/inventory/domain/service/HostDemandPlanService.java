package ai.neargo.inventory.domain.service;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 精确需求计划（TDD-进销存独立服务与多业态 §2.32）：餐饮订单按成品 / 配方叶子预留、受理、分配、按阶段出库、
 * 释放、补料、冲回、撤回。与商城内嵌 {@code InventoryDemandPlanPortImpl} 同一份状态机与幂等（按 operationRef，
 * 同号异参 CONFLICT）；记录字段与商城 {@code InventoryDemandPlanPort} 的记录一一对应。
 *
 * <p>业主取自凭证，{@code scope.entityNo} 必须是这个业主的宿主编号；成品叶子的 {@code itemRef} 是宿主 SKU 号，
 * 配方叶子是本服务的物料号；分支的 {@code storeNo} 是宿主门店号（库位的宿主编号）。
 */
public interface HostDemandPlanService {

    WithdrawalReceipt withdraw(String ownerId, Plan plan, String operationRef, int lifecycleVersion);

    Receipt reserve(String ownerId, Plan plan, long ttlSeconds, int lifecycleVersion);

    Receipt query(String ownerId, Scope scope);

    Receipt acceptUnpaid(String ownerId, Scope scope);

    Receipt allocatePaid(String ownerId, Scope scope);

    /** 增量：同一目标值表示「再出这么多」 */
    Receipt issue(String ownerId, Scope scope, String operationRef, String planHash, String phase,
                  List<Target> quantities);

    /** 累计：出到这么多 */
    Receipt issueTo(String ownerId, Scope scope, String operationRef, String planHash, String phase,
                    List<Target> targets);

    Receipt releaseTo(String ownerId, Scope scope, String operationRef, String planHash, List<Target> targets);

    Receipt supplement(String ownerId, Scope scope, String operationRef, String planHash, List<Target> quantities);

    default Receipt reverse(String ownerId, Scope scope, String operationRef, String originalOperationRef,
                            String planHash) {
        return reverse(ownerId, scope, operationRef, originalOperationRef, planHash, null);
    }

    /**
     * 冲回一次出库。{@code loss} 为空 = 原料回到库存（可回售）；不为空 = 报损：
     * 原出库冲回后同量记一张报损出库单（{@code SCRAP}，带原因与操作人），可用量与计划进度都不回（TDD §2.35）。
     */
    Receipt reverse(String ownerId, Scope scope, String operationRef, String originalOperationRef, String planHash,
                    Loss loss);

    /** 报损冲回：原因码（进出库单 {@code reason_code}）与操作人 */
    record Loss(String reasonCode, String actorNo) {
    }

    /** 每次出库的分批增量（存 {@code inv_demand_operation.delta_snapshot}，冲回与生产回执读它） */
    record Delta(String leafRef, BigDecimal qty, String item, String location, Long unitCost, String currency,
                 String batchNo, String lotRef, String ledgerRef) {
    }

    record Scope(String tenantNo, String entityNo, String externalRef) {
    }

    record Leaf(String leafRef, String itemRef, BigDecimal quantity, String unit, String definitionHash,
                @JsonInclude(JsonInclude.Include.NON_NULL) String sourceKind,
                @JsonInclude(JsonInclude.Include.NON_NULL) String sourceSkuNo) {
    }

    record Branch(String sourceComponentRef, String fulfillmentRef, String storeNo, String kind,
                  BigDecimal quantity, String unit, List<Leaf> leaves, String recipeRevisionNo) {
    }

    record Plan(Scope scope, String planNo, String planHash, List<Branch> branches) {
    }

    record Target(String leafRef, BigDecimal cumulativeQty) {
    }

    record Progress(String leafRef, String sourceComponentRef, String fulfillmentRef, String kind, String itemRef,
                    BigDecimal originalQty, BigDecimal issuedQty, BigDecimal releasedQty, String unit,
                    String definitionHash, String documentNo, String ledgerRef, Long costMinor, String currency,
                    String valuationStatus) {
    }

    record Receipt(Scope scope, String planNo, String planHash, String status, int lifecycleVersion,
                   Instant expiresAt, List<Progress> lines) {
    }

    enum WithdrawalStatus {
        WITHDRAWN_ABSENT,
        WITHDRAWN_RESERVED,
        ALREADY_WITHDRAWN,
        ALREADY_EXPIRED
    }

    record WithdrawalReceipt(Scope scope, String planNo, String planHash, String operationRef,
                             WithdrawalStatus status, String receiptRef) {
    }
}
