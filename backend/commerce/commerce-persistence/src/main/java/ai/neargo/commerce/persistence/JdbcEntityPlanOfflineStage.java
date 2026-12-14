package ai.neargo.commerce.persistence;

import ai.neargo.commerce.api.mall.*;
import ai.neargo.commerce.api.offline.OfflinePurchaseFacade.*;
import ai.neargo.commerce.api.port.*;
import ai.neargo.commerce.core.offline.OfflineRepository.*;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Persists entity-workflow input before any cash or entitlement action. Replay returns the original
 * record.
 */
public final class JdbcEntityPlanOfflineStage {
  private final JdbcCommerceUnitOfWork tx;
  private final JdbcTemplate db;
  private final tools.jackson.databind.json.JsonMapper json =
      tools.jackson.databind.json.JsonMapper.builder().build();
  private final JdbcMallOfflineRepository records;

  public JdbcEntityPlanOfflineStage(DataSource mall) {
    this.tx = new JdbcCommerceUnitOfWork(mall, new DataSourceTransactionManager(mall));
    this.db = new JdbcTemplate(mall);
    this.records = new JdbcMallOfflineRepository(mall);
  }

  private static MallException invalid() {
    return new MallException("INVALID_STATE");
  }

  private <T> T locked(OrderQuery q, boolean allowQuote, Supplier<T> work) {
    return tx.required(
        () -> {
          var stage =
              db.query(
                  """
                  SELECT stage FROM mall_order WHERE tenant_no=? AND store_no=? AND order_no=?
                  AND pricing_policy_version='entity-plan-cash-v1' FOR UPDATE
                  """,
                  (r, i) -> r.getString(1),
                  q.store().tenantNo(),
                  q.store().storeNo(),
                  q.orderNo());
          if (stage.size() != 1) throw new MallException("NOT_FOUND");
          if (!"ORDERED".equals(stage.getFirst())
              && !(allowQuote && Set.of("QUOTE", "QUOTE_EXPIRED").contains(stage.getFirst())))
            throw invalid();
          return work.get();
        });
  }

  private boolean confirming(OrderQuery q) {
    return records.actions(q.store().tenantNo(), q.orderNo()).stream()
        .anyMatch(a -> "CONFIRM".equals(a.kind()) && !"REJECTED".equals(a.status()));
  }

  public boolean reserve(Evidence evidence) {
    var scope = evidence.scope();
    return locked(
        new OrderQuery(scope.store(), scope.orderNo()),
        "RECONCILIATION".equals(scope.purpose()),
        () -> {
          records.reserve(evidence);
          return true;
        });
  }

  public Claim submit(ClaimCommand c, String principal, long at, boolean open) {
    var q = c.order();
    var tenant = q.store().tenantNo();
    return locked(
        q,
        false,
        () -> {
          var prior = records.claim(tenant, q.orderNo(), c.claimNo());
          if (prior.isPresent()) {
            var row = prior.get();
            if (!row.command().equals(c) || !principal.equals(row.submitterNo())) throw invalid();
            return row;
          }
          if (!open
              || confirming(q)
              || records.claims(tenant, q.orderNo()).stream()
                  .anyMatch(row -> Set.of("SUBMITTED", "REVIEWING").contains(row.status())))
            throw invalid();
          var row = new Claim(c, principal, at, "SUBMITTED", null, null);
          records.saveClaim(row);
          return row;
        });
  }

  public Claim decline(OrderQuery q, String claim, String reason, String principal) {
    return locked(
        q,
        false,
        () -> {
          var row =
              records
                  .claim(q.store().tenantNo(), q.orderNo(), claim)
                  .orElseThrow(() -> new MallException("NOT_FOUND"));
          if ("DECLINED".equals(row.status())
              && reason.equals(row.reason())
              && principal.equals(row.reviewer())) return row;
          if (!"SUBMITTED".equals(row.status())) throw invalid();
          var after = row.reviewed("DECLINED", principal, reason);
          records.saveClaim(after);
          return after;
        });
  }

  private void verifyPayment(OrderQuery q, PaymentIntentCommand payment, boolean allowUnissued) {
    var originals =
        db.query(
            """
SELECT request_snapshot->'$.payment' FROM mall_payment_ref WHERE tenant_no=? AND order_no=?
AND payment_business_type='PLATFORM_MALL'
""",
            (r, i) -> json.readValue(r.getString(1), PaymentIntentCommand.class),
            q.store().tenantNo(),
            q.orderNo());
    if (allowUnissued && originals.isEmpty()) return;
    if (originals.size() != 1 || !originals.getFirst().equals(payment))
      throw new MallException("PAYMENT_ORIGINAL_UNPROVEN");
  }

  public boolean confirm(
      ReviewCommand c, PaymentIntentCommand payment, String principal, long at, boolean open) {
    var q = c.order();
    var tenant = q.store().tenantNo();
    if (!q.orderNo().equals(payment.orderNo()) || !q.store().tenantNo().equals(payment.tenantNo()))
      throw invalid();
    return locked(
        q,
        false,
        () -> {
          verifyPayment(q, payment, false);
          var prior = records.action(tenant, q.orderNo(), c.actionNo());
          if (prior.isPresent()) {
            if (!c.equals(prior.get().review()) || !principal.equals(prior.get().operatorNo()))
              throw invalid();
            return true;
          }
          if (!open || confirming(q)) throw invalid();
          if (c.claimNo() == null
              && records.claims(tenant, q.orderNo()).stream()
                  .anyMatch(row -> "SUBMITTED".equals(row.status()))) throw invalid();
          if (c.claimNo() != null) {
            var claim =
                records
                    .claim(tenant, q.orderNo(), c.claimNo())
                    .filter(row -> "SUBMITTED".equals(row.status()))
                    .orElseThrow(JdbcEntityPlanOfflineStage::invalid);
            records.saveClaim(claim.reviewed("REVIEWING", principal, c.reason()));
          }
          records.saveAction(
              new Action(
                  c.actionNo(), "CONFIRM", q, principal, at, c, null, payment, "ACCEPTED", null));
          return true;
        });
  }

  public Action stageVoid(
      VoidCommand c, PaymentIntentCommand payment, String principal, long at, boolean closed) {
    var q = c.order();
    if (!q.orderNo().equals(payment.orderNo()) || !q.store().tenantNo().equals(payment.tenantNo()))
      throw invalid();
    return locked(
        q,
        closed,
        () -> {
          verifyPayment(q, payment, closed);
          var prior = records.action(q.store().tenantNo(), q.orderNo(), c.actionNo());
          if (prior.isPresent()) {
            var saved = prior.get().reconciliation();
            if (saved == null
                || !principal.equals(prior.get().operatorNo())
                || !Objects.equals(c.reconciliationReference(), saved.reconciliationReference())
                || !Objects.equals(c.evidenceKey(), saved.evidenceKey())
                || !Objects.equals(c.reason(), saved.reason())) throw invalid();
            return prior.get();
          }
          var row =
              new Action(
                  c.actionNo(),
                  "VOID",
                  q,
                  principal,
                  at,
                  null,
                  c,
                  payment,
                  closed ? "APPLIED" : "ACCEPTED",
                  null);
          records.saveAction(row);
          return row;
        });
  }
}
