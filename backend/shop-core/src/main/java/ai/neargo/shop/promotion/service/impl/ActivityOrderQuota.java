package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.entity.PmtActivityReservation;
import ai.neargo.shop.promotion.entity.PmtApply;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityReservationMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ApplyMapper;
import ai.neargo.shop.promotion.mapper.UnifiedOrderActivityAccountingMapper;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Order-side activity capacity (total budget and per-person count) in the member-marketing library.
 *
 * <p>Order commit runs in the main transaction, and the capacity counters live in another database when the
 * member-marketing module is bound to its own datasource, so the two cannot share one transaction. Capacity is
 * therefore taken in its own member-marketing transaction and recorded in a reservation ledger keyed by
 * sub-order and activity: every operation is idempotent, a rolled-back order releases what it took, and
 * {@link #recoverPending} settles the window where the process dies between the two commits. When the module
 * shares the main datasource the work joins the caller's transaction and needs none of that.
 */
@Component
public class ActivityOrderQuota {
    public static final String TYPE = "ORDER_ACT";
    private static final Logger log = LoggerFactory.getLogger(ActivityOrderQuota.class);
    private static final int HOLD_MINUTES = 30;

    /** One discount taken from one sub-order. */
    public record Request(String tenantNo, String activityNo, String versionNo, String userNo, String orderNo,
                          String subOrderNo, String entityNo, String storeNo, String currency, long amountMinor) {}

    private final PmtActivityBudgetMapper budgets;
    private final PmtActivityParticipantMapper people;
    private final UnifiedOrderActivityAccountingMapper accounting;
    private final PmtActivityReservationMapper reservations;
    private final ApplyMapper applies;
    private final PlatformTransactionManager memberTx;
    private final boolean shared;
    private final TransactionTemplate joined;
    private final TransactionTemplate isolated;

    public ActivityOrderQuota(PmtActivityBudgetMapper budgets, PmtActivityParticipantMapper people,
            UnifiedOrderActivityAccountingMapper accounting, PmtActivityReservationMapper reservations,
            ApplyMapper applies,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx,
            @Qualifier("transactionManager") PlatformTransactionManager mainTx) {
        this.budgets = budgets; this.people = people; this.accounting = accounting;
        this.reservations = reservations; this.applies = applies; this.memberTx = memberTx;
        this.shared = memberTx == mainTx;
        this.joined = new TransactionTemplate(memberTx);
        this.isolated = new TransactionTemplate(memberTx);
        this.isolated.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** True when member-marketing and the order share one transaction manager, so row locks and rollback are shared. */
    public boolean sharesOrderTransaction() { return shared; }

    public static String sourceKey(Request r) {
        return ActivityCommandDeduplicator.hash(String.join("|", r.tenantNo(), r.activityNo(), r.subOrderNo()));
    }

    /** Takes one unit and {@code amountMinor}; replaying the same sub-order and activity changes nothing. */
    public void reserve(Request r) {
        String key = sourceKey(r);
        run(joined, () -> doReserve(r, key));
        if (!shared && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    try {
                        if (status == STATUS_COMMITTED) run(isolated, () -> { moved(r.tenantNo(), key, "RESERVED", "COMMITTED"); return null; });
                        else run(isolated, () -> { doRelease(r.tenantNo(), r.activityNo(), key); return null; });
                    } catch (RuntimeException deferred) {
                        // Recovery settles it from the order side; messages may carry private text.
                        log.warn("Order activity capacity settlement deferred activity={} sub={}", r.activityNo(), r.subOrderNo());
                    }
                }
            });
        }
    }

    /** Cancellation: gives back what the sub-order took, exactly once; pre-ledger applies fall back to counters. */
    public void reverseApplied(Request r) {
        String key = sourceKey(r);
        run(joined, () -> {
            budgets.lock(r.tenantNo(), r.activityNo());
            var row = reservations.lockOrder(r.tenantNo(), key);
            if (row == null) {
                changed(accounting.reverseBudget(r.tenantNo(), r.activityNo(), r.amountMinor()));
                changed(accounting.reverseParticipant(r.tenantNo(), r.activityNo(), r.userNo()));
            } else if (!"RELEASED".equals(row.getStatus())) {
                changed(accounting.reverseBudget(r.tenantNo(), r.activityNo(), row.getBudgetMinor()));
                changed(accounting.reverseParticipant(r.tenantNo(), r.activityNo(), row.getUserNo()));
                changed(reservations.moveOrder(r.tenantNo(), key, row.getStatus(), "RELEASED"));
            }
            return null;
        });
    }

    /** Settles unconfirmed reservations by asking the order side whether the apply exists. */
    public int recoverPending(int limit) {
        if (limit < 1 || limit > 1000) throw BizException.of(ErrorCode.BAD_REQUEST);
        int count = 0;
        for (var row : DataScopeContext.executeWithoutScope(() -> reservations.pendingOrder(LocalDateTime.now(ZoneOffset.UTC), limit))) {
            boolean settled = false;
            try {
                boolean applied = DataScopeContext.executeWithoutScope(() -> applies.selectCount(Wrappers.<PmtApply>lambdaQuery()
                        .eq(PmtApply::getTenantNo, row.getTenantNo()).eq(PmtApply::getPromoType, PmtApply.ACTIVITY)
                        .eq(PmtApply::getPromoNo, row.getActivityNo()).eq(PmtApply::getSubOrderNo, row.getSourceNo())
                        .isNull(PmtApply::getRevertedAt)) > 0);
                run(isolated, () -> {
                    if (applied) moved(row.getTenantNo(), row.getSourceKey(), "RESERVED", "COMMITTED");
                    else doRelease(row.getTenantNo(), row.getActivityNo(), row.getSourceKey());
                    return null;
                });
                settled = true;
                count++;
            } catch (RuntimeException unavailable) {
                log.warn("Order activity reconciliation deferred tenant={} activity={}", row.getTenantNo(), row.getActivityNo());
            } finally {
                if (!settled) DataScopeContext.executeWithoutScope(() -> reservations.deferOrder(row.getTenantNo(), row.getSourceKey(),
                        LocalDateTime.now(ZoneOffset.UTC).plusMinutes(5)));
            }
        }
        return count;
    }

    private Object doReserve(Request r, String key) {
        // Budget row first, as on every capacity path, so personal and global capacity lock in one order.
        var budget = budgets.lock(r.tenantNo(), r.activityNo());
        if (budget == null || !java.util.Objects.equals(budget.getCurrency(), r.currency())) unavailable();
        var prior = reservations.lockOrder(r.tenantNo(), key);
        if (prior != null) {
            if ("RELEASED".equals(prior.getStatus())) unavailable();
            return null;
        }
        people.ensure(r.tenantNo(), r.activityNo(), r.userNo());
        int perUser = budget.getPerUserLimit() == null ? Integer.MAX_VALUE : budget.getPerUserLimit();
        changed(budgets.reserve(r.tenantNo(), r.activityNo(), 1, r.amountMinor()));
        changed(people.reserve(r.tenantNo(), r.activityNo(), r.userNo(), 1, perUser));
        changed(budgets.settle(r.tenantNo(), r.activityNo(), 1, r.amountMinor(), 1, r.amountMinor()));
        changed(people.settle(r.tenantNo(), r.activityNo(), r.userNo(), 1, 1));
        var now = LocalDateTime.now(ZoneOffset.UTC);
        var row = new PmtActivityReservation();
        row.setTenantNo(r.tenantNo()); row.setReservationNo("OR" + UUID.randomUUID().toString().replace("-", ""));
        row.setReservationType(TYPE); row.setQuotaNo(budget.getQuotaNo());
        row.setSourceType("ORDER"); row.setSourceNo(r.subOrderNo()); row.setSourceSnapshot("{}");
        row.setSourceKey(key); row.setActivityNo(r.activityNo()); row.setVersionNo(r.versionNo());
        row.setUserNo(r.userNo()); row.setEntityNo(r.entityNo()); row.setStoreNo(r.storeNo());
        row.setCurrency(r.currency()); row.setQuotaUnits(1); row.setBudgetMinor(r.amountMinor());
        // Sharing the order transaction means the row commits or rolls back with the apply itself.
        row.setStatus(shared ? "COMMITTED" : "RESERVED"); row.setPermitSnapshot("{}");
        row.setPayloadHash(ActivityCommandDeduplicator.hash(key + "|" + r.amountMinor()));
        row.setVersion(0L); row.setDeleted(0); row.setCreatedBy("SYSTEM"); row.setUpdatedBy("SYSTEM");
        row.setCreatedAt(now); row.setUpdatedAt(now); row.setDeadline(now.plusMinutes(HOLD_MINUTES));
        changed(reservations.insert(row));
        return null;
    }

    /** Returns capacity for a reservation that never became an apply; a confirmed or released one is left alone. */
    private void doRelease(String tenant, String activity, String key) {
        budgets.lock(tenant, activity);
        var row = reservations.lockOrder(tenant, key);
        if (row == null || !"RESERVED".equals(row.getStatus())) return;
        changed(accounting.reverseBudget(tenant, activity, row.getBudgetMinor()));
        changed(accounting.reverseParticipant(tenant, activity, row.getUserNo()));
        changed(reservations.moveOrder(tenant, key, "RESERVED", "RELEASED"));
    }

    private void moved(String tenant, String key, String from, String to) {
        reservations.moveOrder(tenant, key, from, to);
    }

    private static <T> T run(TransactionTemplate template, Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(() -> template.execute(status -> work.get()));
    }

    private static void changed(int count) { if (count != 1) unavailable(); }
    private static void unavailable() { throw BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE); }
}
