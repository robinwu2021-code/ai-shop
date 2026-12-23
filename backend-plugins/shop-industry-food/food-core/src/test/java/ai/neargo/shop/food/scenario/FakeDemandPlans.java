package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.Scope;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 库存服务的精确需求计划，规则照 {@code ../inventory} 的 {@code HostDemandPlanServiceImpl}：累计不能变小、出加放不能超、操作号防重。 */
final class FakeDemandPlans implements InventoryDemandPlanPort {
    final Map<String, BigDecimal> issued = new HashMap<>();
    final Map<String, BigDecimal> released = new HashMap<>();
    private final Map<String, Object> operations = new HashMap<>();
    final List<String> calls = new ArrayList<>();
    Plan plan;
    String status;
    boolean down;
    boolean shortage;
    /** 这一步（reserve / accept）做成了但回话丢了 */
    String lostReply;

    BigDecimal issued(String leaf) { return issued.getOrDefault(leaf, BigDecimal.ZERO); }

    BigDecimal released(String leaf) { return released.getOrDefault(leaf, BigDecimal.ZERO); }

    @Override public Receipt reserve(Plan p, long ttl, int lifecycle) {
        called("reserve");
        assertThat(lifecycle).isEqualTo(3);
        if (status == null) {
            if (shortage) throw BizException.of(ErrorCode.CONFLICT);
            plan = p;
            status = "HELD";
        }
        return reply();
    }

    @Override public Receipt acceptUnpaid(Scope scope) {
        called("accept");
        if (!List.of("HELD", "ACCEPTED_UNPAID").contains(status)) throw BizException.of(ErrorCode.CONFLICT);
        status = "ACCEPTED_UNPAID";
        return reply();
    }

    @Override public WithdrawalReceipt withdraw(Plan p, String op, int lifecycle) {
        called("withdraw");
        if ("ACCEPTED_UNPAID".equals(status)) throw BizException.of(ErrorCode.CONFLICT);
        plan = p;
        status = "WITHDRAWN";
        return new WithdrawalReceipt(p.scope(), p.planNo(), p.planHash(), op, WithdrawalStatus.WITHDRAWN_RESERVED, "R");
    }

    @Override public Receipt query(Scope scope) {
        called("query");
        return receipt();
    }

    @Override public Receipt issueTo(Scope scope, String op, String hash, String phase, List<Target> targets) {
        called("issue");
        assertThat(phase).isEqualTo("HANDOVER");
        return change(issued, released, op, targets, true);
    }

    @Override public Receipt releaseTo(Scope scope, String op, String hash, List<Target> targets) {
        called("release");
        return change(released, issued, op, targets, false);
    }

    private Receipt change(Map<String, BigDecimal> own, Map<String, BigDecimal> other, String op, List<Target> targets,
            boolean issue) {
        assertThat(op).matches("[0-9a-f]{64}");
        if (operations.containsKey(op)) {
            assertThat(operations.get(op)).isEqualTo(targets);
            return receipt();
        }
        for (var branch : plan.branches())
            for (var leaf : branch.leaves())
                for (var target : targets) {
                    if (!leaf.leafRef().equals(target.leafRef())) continue;
                    if (issue) assertThat(InventoryDemandPlanFacts.sourceKind(branch, leaf)).isEqualTo("FINISHED_SKU");
                    var before = own.getOrDefault(leaf.leafRef(), BigDecimal.ZERO);
                    if (target.cumulativeQty().compareTo(before) < 0 || target.cumulativeQty()
                            .add(other.getOrDefault(leaf.leafRef(), BigDecimal.ZERO)).compareTo(leaf.quantity()) > 0)
                        throw BizException.of(ErrorCode.CONFLICT);
                    own.put(leaf.leafRef(), target.cumulativeQty());
                }
        operations.put(op, targets);
        return receipt();
    }

    private void called(String call) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).as("不在事务里调库存").isFalse();
        calls.add(call);
        if (down) throw new IllegalStateException("inventory down");
    }

    private Receipt reply() {
        if (calls.getLast().equals(lostReply)) throw new IllegalStateException("reply lost");
        return receipt();
    }

    private Receipt receipt() {
        return new Receipt(plan == null ? null : plan.scope(), plan == null ? null : plan.planNo(),
                plan == null ? null : plan.planHash(), status == null ? "ABSENT" : status, 3, Instant.now(), List.of());
    }

    @Override public Receipt allocatePaid(Scope scope) { throw new UnsupportedOperationException(); }
    @Override public Receipt issue(Scope s, String o, String h, String p, List<Target> q) { throw new UnsupportedOperationException(); }
    @Override public Receipt supplement(Scope s, String o, String h, List<Target> q) { throw new UnsupportedOperationException(); }
    @Override public Receipt reverse(Scope s, String o, String r, String h) { throw new UnsupportedOperationException(); }
}
