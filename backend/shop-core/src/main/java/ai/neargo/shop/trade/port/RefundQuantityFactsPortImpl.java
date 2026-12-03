package ai.neargo.shop.trade.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.RefundQuantityFactsPort;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import ai.neargo.shop.trade.order.refund.service.CanonicalRefundExecutionJournal;
import ai.neargo.common.data.scope.DataScopeContext;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Projects persisted successful plans through their owner using the caller's existing Core transaction. */
@Component
public final class RefundQuantityFactsPortImpl implements RefundQuantityFactsPort {
    private final ObjectMapper json;
    private final CanonicalRefundExecutionJournal journal;

    public RefundQuantityFactsPortImpl(ObjectMapper json, CanonicalRefundExecutionJournal journal) {
        this.json = json;
        this.journal = journal;
    }

    @Override
    public List<Fact> succeeded(String tenantNo, String subOrderNo, Instant through, List<String> processed) {
        return DataScopeContext.executeWithoutScope(
                () -> journal.succeeded(tenantNo, subOrderNo, through.toEpochMilli(), processed).stream()
                        .map(row -> fact(row.getExecutionNo(), subOrderNo, row.getPlanJson(), row.getSucceededAt()))
                        .toList());
    }

    private Fact fact(String executionNo, String subOrderNo, String planJson, long succeededAt) {
        var plan = json.readValue(planJson, RefundPlan.class);
        if (!subOrderNo.equals(plan.subOrderNo())) throw BizException.of(ErrorCode.CONFLICT);
        var lines = plan.lines().stream().map(line -> new LineQuantity(line.itemId(), line.qty())).toList();
        return new Fact(executionNo, plan.subOrderNo(), lines, succeededAt);
    }
}
