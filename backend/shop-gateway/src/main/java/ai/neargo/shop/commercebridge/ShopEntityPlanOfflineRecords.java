package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.common.SubjectKind;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.mall.OrderQuery;
import ai.neargo.commerce.api.offline.OfflinePurchaseFacade;
import ai.neargo.commerce.api.port.PaymentIntentCommand;
import ai.neargo.commerce.api.port.PrivateEvidencePort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.plan.EntityPlanOfflineRecords;
import ai.neargo.shop.merchant.plan.EntityPlanPurchaseService.*;

import java.util.*;

/** Offline payment documents of entity purchases. The merchant domain has checked the caller; visibility is applied here. */
final class ShopEntityPlanOfflineRecords implements EntityPlanOfflineRecords {
    private static final String TENANT = "MAIN";

    /** Stored documents as platstore returns them; only the fields used here. */
    private record Evidence(String assetKey, PrivateEvidencePort.Scope scope, long createdAt) {}
    private record StoredClaim(OfflinePurchaseFacade.ClaimCommand command, String status, String reason) {}
    private record StoredAction(String actionNo, String operatorNo, long acceptedAt, String status, String paymentNo,
            String rejection, OfflinePurchaseFacade.VoidCommand reconciliation) {}
    private record EvidenceRow(String assetKey, Evidence scope) {}
    private record ClaimRow(String operatorNo, StoredClaim snapshot) {}
    private record ActionRow(String actionNo, String kind, String status, String paymentNo, String note, StoredAction snapshot) {}
    private record Records(List<EvidenceRow> evidence, List<ClaimRow> claims, List<ActionRow> actions) {}

    private final EntityPlanMall mall;

    ShopEntityPlanOfflineRecords(EntityPlanMall mall) { this.mall = mall; }

    private Records records(String order) {
        return mall.query("records", Map.of("orderNo", order), Records.class);
    }

    private <T> T run(String no, String operation, Map<String, Object> command, Class<T> type) {
        try {
            return mall.run(mall.order(no), operation, command, type);
        } catch (MallException e) {
            if ("INVALID_STATE".equals(e.code())) throw BizException.of(ErrorCode.BAD_REQUEST);
            if ("NOT_FOUND".equals(e.code())) throw BizException.of(ErrorCode.NOT_FOUND);
            throw e;
        }
    }

    private static String principal(Actor a) {
        return a.operator() ? a.userNo() : ShopMallIdentity.buyerKey(a.subjectKind(), a.userNo());
    }

    private static OrderQuery target(String store, String no) {
        return new OrderQuery(new StoreRef(TENANT, store), no);
    }

    public PrivateEvidencePort.Scope scope(Actor a, String store, String no, String purpose) {
        return new PrivateEvidencePort.Scope(new StoreRef(TENANT, store), a.entityNo(), no,
                a.operator() ? SubjectKind.OPERATOR : SubjectKind.ACCOUNT, principal(a), purpose);
    }

    public void reserve(PrivateEvidencePort.Scope scope, String key, long at) {
        run(scope.orderNo(), "evidence", Map.of("evidence", new Evidence(key, scope, at)), Boolean.class);
    }

    public PrivateEvidencePort.Scope evidence(String order, String key) {
        return records(order).evidence().stream().filter(e -> key.equals(e.assetKey())).findFirst()
                .map(e -> e.scope().scope()).orElse(null);
    }

    /** The reviewer's note is shown only when it explains a refusal. */
    private static ClaimView view(StoredClaim row) {
        var c = row.command();
        boolean explained = "DECLINED".equals(row.status()) || "MISMATCHED".equals(row.status());
        return new ClaimView(c.claimNo(), row.status(), new Claim(c.claimNo(), c.declaredAmount(), c.declaredPaidAt(),
                c.bankReference(), c.evidenceKeys().isEmpty() ? null : c.evidenceKeys().getFirst()),
                explained ? row.reason() : null);
    }

    public List<ClaimView> claims(Actor a, String no) {
        return records(no).claims().stream().filter(c -> a.operator() || principal(a).equals(c.operatorNo()))
                .map(c -> view(c.snapshot())).toList();
    }

    public Map<String, PaymentState> states(List<String> orders) {
        var result = new HashMap<String, PaymentState>();
        for (int from = 0; from < orders.size(); from += 500)
            mall.query("states", Map.of("orderNos", orders.subList(from, Math.min(orders.size(), from + 500))))
                    .properties().forEach(e -> result.put(e.getKey(), mall.read(e.getValue(), PaymentState.class)));
        return result;
    }

    public List<ActionView> actions(String no) { return actions(no, "CONFIRM"); }

    public List<ActionView> voidActions(String no) { return actions(no, "VOID"); }

    private List<ActionView> actions(String no, String kind) {
        return records(no).actions().stream().filter(a -> kind.equals(a.kind()))
                .map(a -> new ActionView(a.actionNo(), a.status(), a.paymentNo(), a.note())).toList();
    }

    public ClaimView submit(Actor a, String store, String no, Claim c, long at, boolean open) {
        var claim = new OfflinePurchaseFacade.ClaimCommand(target(store, no), c.claimNo(), c.amount(), c.paidAt(),
                c.bankReference(), List.of(c.evidenceKey()));
        return view(run(no, "submit", Map.of("claim", claim, "operator", principal(a), "at", at, "open", open), StoredClaim.class));
    }

    public ClaimView decline(Actor a, String no, String claim, String reason) {
        return view(run(no, "decline", Map.of("claimNo", claim, "reason", reason, "operator", principal(a)), StoredClaim.class));
    }

    public void accept(Actor a, String store, PaymentIntentCommand payment, Confirm c, long at, boolean open) {
        var review = new OfflinePurchaseFacade.ReviewCommand(target(store, payment.orderNo()), c.actionNo(), c.claimNo(),
                c.amount(), c.paidAt(), payment.platformMerchantNo(), c.bankReference(), c.evidenceKey(), false, c.reason());
        run(payment.orderNo(), "confirm", Map.of("review", review, "payment", payment, "operator", principal(a),
                "at", at, "open", open), Boolean.class);
    }

    public SavedVoid latestVoid(String no) {
        // Rows arrive oldest first.
        return records(no).actions().reversed().stream()
                .filter(a -> "VOID".equals(a.kind()) && Set.of("ACCEPTED", "APPLIED").contains(a.status())).findFirst()
                .map(a -> {
                    var c = a.snapshot().reconciliation();
                    return new SavedVoid(new VoidCommand(c.actionNo(), c.reconciliationReference(), c.evidenceKey(), c.reason()),
                            a.snapshot().operatorNo(), a.snapshot().acceptedAt(), c.unmatchedDispositions());
                }).orElse(null);
    }

    private static ActionView checkedVoid(StoredAction action, String operator, VoidCommand command) {
        var saved = action.reconciliation();
        if (saved == null || !operator.equals(action.operatorNo())
                || !command.reference().equals(saved.reconciliationReference())
                || !command.evidenceKey().equals(saved.evidenceKey())
                || !command.reason().equals(saved.reason())) throw BizException.of(ErrorCode.BAD_REQUEST);
        return new ActionView(action.actionNo(), action.status(), action.paymentNo(),
                action.rejection() == null ? saved.reason() : action.rejection());
    }

    public ActionView findVoid(String no, String operator, VoidCommand command) {
        return records(no).actions().stream().filter(a -> command.actionNo().equals(a.actionNo())).findFirst()
                .map(a -> checkedVoid(a.snapshot(), operator, command)).orElse(null);
    }

    public ActionView stageVoid(String store, PaymentIntentCommand payment, String operator, long at, VoidCommand command,
            Map<String, String> dispositions, boolean alreadyClosed) {
        var c = new OfflinePurchaseFacade.VoidCommand(target(store, payment.orderNo()), command.actionNo(), command.reference(),
                command.reason(), command.evidenceKey(), dispositions);
        return checkedVoid(run(payment.orderNo(), "void", Map.of("reconciliation", c, "payment", payment, "operator", operator,
                "at", at, "closed", alreadyClosed), StoredAction.class), operator, command);
    }

    public void resume(String no) { run(no, "resume", Map.of(), Boolean.class); }
}
