package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.mall.OrderQuery;
import ai.neargo.commerce.api.offline.OfflinePurchaseFacade;
import ai.neargo.commerce.api.port.*;
import ai.neargo.commerce.core.offline.OfflineRepository;
import ai.neargo.commerce.persistence.*;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.plan.EntityPlanOfflineRecords;
import ai.neargo.shop.merchant.plan.EntityPlanPurchaseService.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

final class ShopEntityPlanOfflineRecords implements EntityPlanOfflineRecords {
  private static final String TENANT = "MAIN";
  private final JdbcTemplate db;
  private final ObjectMapper json;
  private final JdbcEntityPlanOfflineStage stage;
  private final EntityPlanMallRoute route;
  private final java.util.function.Consumer<String> resumeWorkflow;

  ShopEntityPlanOfflineRecords(JdbcTemplate db, ObjectMapper json, EntityPlanMallRoute route,
      java.util.function.Consumer<String> resumeWorkflow) {
    this.db=db;
    this.json=json;
    this.route=route;
    this.resumeWorkflow=resumeWorkflow;
    stage=new JdbcEntityPlanOfflineStage(Objects.requireNonNull(db.getDataSource()));
  }

  private <T> T run(String no,String operation,Map<String,Object> command,Class<T> type,Supplier<T> local) {
    var body=new HashMap<String,Object>(command);
    body.put("orderNo",no);
    try {
      if(route==null) return local.get();
      return route.run(route.order(no),null,operation,body,type,local);
    } catch(ai.neargo.commerce.api.mall.MallException e) {
      if("INVALID_STATE".equals(e.code())) throw BizException.of(ErrorCode.BAD_REQUEST);
      if("NOT_FOUND".equals(e.code())) throw BizException.of(ErrorCode.NOT_FOUND);
      throw e;
    }
  }

  private static String principal(Actor a) {
    return a.operator() ? a.userNo() : ShopMallIdentity.buyerKey(a.subjectKind(), a.userNo());
  }

  public PrivateEvidencePort.Scope scope(Actor a, String store, String no, String purpose) {
    return new PrivateEvidencePort.Scope(
        new StoreRef(TENANT, store),
        a.entityNo(),
        no,
        a.operator() ? SubjectKind.OPERATOR : SubjectKind.ACCOUNT,
        principal(a),
        purpose);
  }

  public void reserve(PrivateEvidencePort.Scope scope, String key, long at) {
    var evidence=new OfflineRepository.Evidence(key,scope,at);
    run(scope.orderNo(),"evidence",Map.of("evidence",evidence),Boolean.class,()->stage.reserve(evidence));
  }

  public PrivateEvidencePort.Scope evidence(String order, String key) {
    return db
        .query(
            "SELECT scope_snapshot FROM mall_offline_evidence WHERE tenant_no=? AND order_no=? AND"
                + " asset_key=?",
            (r, i) -> json.readValue(r.getString(1), OfflineRepository.Evidence.class).scope(),
            TENANT,
            order,
            key)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private ClaimView view(OfflineRepository.Claim row) {
    var c = row.command();
    return new ClaimView(
        c.claimNo(),
        row.status(),
        new Claim(
            c.claimNo(),
            c.declaredAmount(),
            c.declaredPaidAt(),
            c.bankReference(),
            c.evidenceKeys().isEmpty() ? null : c.evidenceKeys().getFirst()),
        row.view().reviewNote());
  }

  public List<ClaimView> claims(Actor a, String no) {
    String sql =
        "SELECT action_snapshot FROM mall_offline_payment WHERE tenant_no=? AND order_no=? AND"
            + " record_type='CLAIM'";
    var args = new ArrayList<Object>(List.of(TENANT, no));
    if (!a.operator()) {
      sql += " AND operator_no=?";
      args.add(principal(a));
    }
    return db.query(
        sql + " ORDER BY action_no",
        (r, i) -> view(json.readValue(r.getString(1), OfflineRepository.Claim.class)),
        args.toArray());
  }

  public Map<String, PaymentState> states(List<String> orders) {
    var result = new HashMap<String, PaymentState>();
    if (orders.isEmpty()) return result;
    String sql =
        "SELECT order_no,record_type,status,kind,action_no FROM mall_offline_payment WHERE tenant_no='MAIN' AND"
            + " order_no IN ("
            + String.join(",", Collections.nCopies(orders.size(), "?"))
            + ") AND (record_type='CLAIM' OR kind='CONFIRM' OR (kind='VOID' AND status<>'REJECTED'))"
            + " ORDER BY (status='SUBMITTED') DESC, created_at DESC,action_no DESC";
    db.query(
        sql,
        (org.springframework.jdbc.core.RowCallbackHandler)
            r -> {
              var no = r.getString(1);
              var prev = result.getOrDefault(no, new PaymentState(null, null, null));
              if ("CLAIM".equals(r.getString(2)) && prev.claim() == null)
                result.put(no, new PaymentState(r.getString(3), prev.action(),prev.voidNo()));
              if ("CONFIRM".equals(r.getString(4)) && prev.action() == null)
                result.put(no, new PaymentState(prev.claim(), r.getString(3),prev.voidNo()));
              if ("VOID".equals(r.getString(4)) && prev.voidNo()==null)
                result.put(no,new PaymentState(prev.claim(),prev.action(),r.getString(5)));
            },
        orders.toArray());
    return result;
  }

  public List<ActionView> actions(String no) {
    return actionViews(no, "CONFIRM");
  }

  public List<ActionView> voidActions(String no) {
    return actionViews(no, "VOID");
  }

  private List<ActionView> actionViews(String no, String kind) {
    return db.query(
        "SELECT action_no,status,payment_no,COALESCE(failure_code,review_note) FROM"
            + " mall_offline_payment WHERE tenant_no=? AND order_no=? AND record_type='ACTION' AND"
            + " kind=? ORDER BY created_at,action_no",
        (r, i) -> new ActionView(r.getString(1), r.getString(2), r.getString(3), r.getString(4)),
        TENANT,
        no,
        kind);
  }

  public ClaimView submit(Actor a, String store, String no, Claim c, long at, boolean open) {
    var cmd =
        new OfflinePurchaseFacade.ClaimCommand(
            new OrderQuery(new StoreRef(TENANT, store), no),
            c.claimNo(),
            c.amount(),
            c.paidAt(),
            c.bankReference(),
            List.of(c.evidenceKey()));
    String principal=principal(a);
    return view(run(no,"submit",Map.of("claim",cmd,"operator",principal,"at",at,"open",open),
        OfflineRepository.Claim.class,()->stage.submit(cmd,principal,at,open)));
  }

  public ClaimView decline(Actor a, String no, String claim, String reason) {
    String principal=principal(a);
    var scope=route==null ? db.queryForObject("SELECT store_no FROM mall_order WHERE tenant_no=? AND order_no=?",String.class,TENANT,no) : route.order(no).store();
    var q=new OrderQuery(new StoreRef(TENANT,scope),no);
    return view(run(no,"decline",Map.of("claimNo",claim,"reason",reason,"operator",principal),
        OfflineRepository.Claim.class,()->stage.decline(q,claim,reason,principal)));
  }

  public void accept(
      Actor a, String store, PaymentIntentCommand payment, Confirm c, long at, boolean open) {
    var no = payment.orderNo();
    var target = new OrderQuery(new StoreRef(TENANT, store), no);
    var review =
        new OfflinePurchaseFacade.ReviewCommand(
            target,
            c.actionNo(),
            c.claimNo(),
            c.amount(),
            c.paidAt(),
            payment.platformMerchantNo(),
            c.bankReference(),
            c.evidenceKey(),
            false,
            c.reason());
    String principal=principal(a);
    run(no,"confirm",Map.of("review",review,"payment",payment,"operator",principal,"at",at,"open",open),
        Boolean.class,()->stage.confirm(review,payment,principal,at,open));
  }

  public SavedVoid latestVoid(String no) {
    return db
        .query(
            "SELECT action_snapshot FROM mall_offline_payment WHERE tenant_no=? AND order_no=? AND"
                + " record_type='ACTION' AND kind='VOID' AND status IN ('ACCEPTED','APPLIED') ORDER"
                + " BY created_at DESC,action_no DESC LIMIT 1",
            (r, i) -> {
              var action = json.readValue(r.getString(1), OfflineRepository.Action.class);
              var c = action.reconciliation();
              return new SavedVoid(
                  new VoidCommand(
                      c.actionNo(), c.reconciliationReference(), c.evidenceKey(), c.reason()),
                  action.operatorNo(),
                  action.acceptedAt(),
                  c.unmatchedDispositions());
            },
            TENANT,
            no)
        .stream()
        .findFirst()
        .orElse(null);
  }

  private ActionView checkedVoid(
      OfflineRepository.Action action, String operator, VoidCommand command) {
    var saved = action.reconciliation();
    if (saved == null
        || !operator.equals(action.operatorNo())
        || !command.reference().equals(saved.reconciliationReference())
        || !command.evidenceKey().equals(saved.evidenceKey())
        || !command.reason().equals(saved.reason())) throw BizException.of(ErrorCode.BAD_REQUEST);
    return new ActionView(
        action.actionNo(),
        action.status(),
        action.paymentNo(),
        action.rejection() == null ? saved.reason() : action.rejection());
  }

  public ActionView findVoid(String no, String operator, VoidCommand command) {
    return db
        .query(
            "SELECT action_snapshot FROM mall_offline_payment WHERE tenant_no=? AND order_no=? AND"
                + " record_type='ACTION' AND action_no=?",
            (r, i) ->
                checkedVoid(
                    json.readValue(r.getString(1), OfflineRepository.Action.class),
                    operator,
                    command),
            TENANT,
            no,
            command.actionNo())
        .stream()
        .findFirst()
        .orElse(null);
  }

  public ActionView stageVoid(
      String store,
      PaymentIntentCommand payment,
      String operator,
      long at,
      VoidCommand command,
      Map<String, String> dispositions,
      boolean alreadyClosed) {
    String no = payment.orderNo();
    var target=new OrderQuery(new StoreRef(TENANT,store),no);
    var c=new OfflinePurchaseFacade.VoidCommand(target,command.actionNo(),command.reference(),command.reason(),
        command.evidenceKey(),dispositions);
    var saved=run(no,"void",Map.of("reconciliation",c,"payment",payment,"operator",operator,"at",at,"closed",alreadyClosed),
        OfflineRepository.Action.class,()->stage.stageVoid(c,payment,operator,at,alreadyClosed));
    return checkedVoid(saved,operator,command);
  }

  public void resume(String no) {
    resumeWorkflow.accept(no);
  }
}
