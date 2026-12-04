package ai.neargo.inventory.domain.service;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 生产扣料（TDD-进销存独立服务与多业态 §2.32）：餐饮出品 / 重做 / 报损 / 补料按原始事件号过账，
 * 同事件同内容回放原回执、异内容 CONFLICT；查询不建单据。与商城内嵌 {@code InventoryProductionPortImpl} 同一份语义，
 * 字段与商城 {@code InventoryProductionPort} 的记录一一对应。
 *
 * <p>不带计划凭证：按门店库位直接过一张生产 / 报损出库单。带计划凭证：从精确计划的配方叶子出库（{@link HostDemandPlanService}）。
 */
public interface HostProductionService {

    Receipt consume(String ownerId, Command command);

    /** {@code ABSENT}：没过过账（不是失败） */
    Receipt query(String ownerId, Command command);

    /** 只冲回带计划凭证的扣料 */
    Receipt reverse(String ownerId, Reverse reversal);

    record Line(String itemRef, BigDecimal quantity, String unit, String definitionHash) {
    }

    record Command(String entityNo, String storeNo, String eventNo, String purpose, Instant occurredAt,
                   List<Line> lines, @JsonInclude(JsonInclude.Include.NON_NULL) PlanProof planProof) {
    }

    record SourceLeaf(String leafRef, BigDecimal quantity) {
    }

    record PlanProof(HostDemandPlanService.Scope scope, String planHash, String sourceComponentRef,
                     List<SourceLeaf> leaves) {
    }

    record Reverse(Command original, String reverseEventNo, String reason,
                   @JsonInclude(JsonInclude.Include.NON_NULL) String disposition,
                   @JsonInclude(JsonInclude.Include.NON_NULL) String reasonCode,
                   @JsonInclude(JsonInclude.Include.NON_NULL) String actorNo) {
    }

    record IssuedLine(String leafRef, String itemRef, BigDecimal quantity, String unit, String documentNo,
                      String ledgerRef, Long costMinor, String currency, String batchNo, String valuationStatus) {
    }

    record Receipt(String eventNo, String requestHash, String status, String documentNo, List<Line> lines,
                   Long costMinor, String currency, List<IssuedLine> issuedLines) {
    }
}
