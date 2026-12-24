package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityReservation;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.entity.PmtEnrollment;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityParticipantMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityReservationMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.ActivityMapper;
import ai.neargo.shop.promotion.mapper.PromotionMappers.EnrollmentMapper;
import ai.neargo.shop.promotion.mapper.UnifiedOrderActivityAccountingMapper;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 一单用一个活动，占了多少、减了多少，都从这里记（会员营销库）。
 *
 * <p>每次占用写一行 {@code pmt_reservation}（占了什么、占多少）和一到两行 {@code ent_usage}（谁出钱、减多少），
 * 与扣名额同一个事务。名额记在哪由台账的 {@code quota_no} 区分：
 * <ul>
 *   <li>新模型活动：{@code pmt_quota}，存额度号；</li>
 *   <li>商家活动（含特价、买赠）：{@code pmt_activity} 上的已用数，存活动号；</li>
 *   <li>平台活动：份数在 {@code pmt_enrollment}、预算在 {@code pmt_activity}，存报名号；</li>
 *   <li>超发（名额已满仍成交）：没占，存空串，取消时也就不退。</li>
 * </ul>
 *
 * <p>订单在主库，两边不能共用一个事务：先在会员营销库占住，订单提交后确认、回滚后退回；
 * 进程死在两步之间的，由 {@link #recoverPending} 按「订单在不在」收尾。两边是同一个库时直接并进订单事务，不需要收尾。
 */
@Component
public class ActivityOrderQuota {
    public static final String TYPE = "ORDER_ACT";
    private static final String TENANT = "MAIN";
    private static final Logger log = LoggerFactory.getLogger(ActivityOrderQuota.class);
    private static final int HOLD_MINUTES = 30;
    private static final int VERSION_LENGTH = 32, TITLE_LENGTH = 100;
    private static final String RESERVED = "RESERVED", COMMITTED = "COMMITTED", RELEASED = "RELEASED";
    private static final String NOT_HELD = "";

    /** 名额记在哪一种计数上 */
    public enum Counter { PUBLISHED, MERCHANT, PLATFORM }

    /**
     * 一单用一个活动。
     *
     * @param orderNo       下单号（线上是合并支付单号，柜台是门店订单号）：取消、恢复都按它找
     * @param enrollmentNo  平台活动的报名号，其余为空
     * @param units         占几份
     * @param amountMinor   这一单减的钱；特价、买赠的优惠在价里，记 0
     * @param platformMinor 其中平台出的
     * @param budgetMinor   占多少预算
     * @param mustHold      占不到就不成交（柜台）；否则照样成交，记成超发（线上订单已按这个价落库）
     */
    public record Request(Counter counter, String tenantNo, String activityNo, String versionNo, String title,
                          String enrollmentNo, String userNo, String orderNo, String subOrderNo,
                          String entityNo, String storeNo, String currency, int units, long amountMinor,
                          long platformMinor, long budgetMinor, String redeemMode, String ruleSnapshot, boolean mustHold) {

        /** 新模型活动：一单一份，减多少占多少预算 */
        public static Request published(PmtActivity head, String userNo, String orderNo, String subOrderNo, String entityNo,
                String storeNo, String currency, long amountMinor, String redeemMode) {
            return new Request(Counter.PUBLISHED, head.getTenantNo(), head.getActivityNo(), head.getCurrentVersionNo(),
                    head.getName(), null, userNo, orderNo, subOrderNo, entityNo, storeNo, currency, 1,
                    amountMinor, 0L, amountMinor, redeemMode, null, true);
        }

        public String sourceKey() {
            return ActivityCommandDeduplicator.hash(counter == Counter.PUBLISHED
                    ? String.join("|", tenantNo, activityNo, subOrderNo)
                    : String.join("|", counter.name(), tenantNo, activityNo, orderNo, entityNo, text(storeNo)));
        }
    }

    /**
     * 占用的结果；重复提交得到第一次的结果。
     *
     * @param held     占到名额了；false = 超发
     * @param replayed 不是这一次占的
     */
    public record Taken(String usageNo, boolean held, boolean replayed) {}

    /**
     * 这一次要不要管收尾。
     *
     * @param version 台账在这一次手里的版本；空 = 早就收尾了，不用管。同一单重试接手时会加一，前一次就收不走了
     */
    private record Hold(Taken taken, Long version) {}

    private final ActivityMapper activities;
    private final EnrollmentMapper enrollments;
    private final PmtActivityBudgetMapper budgets;
    private final PmtActivityParticipantMapper people;
    private final UnifiedOrderActivityAccountingMapper accounting;
    private final PmtActivityReservationMapper reservations;
    private final EntUsageMapper usages;
    private final ActivityOrderFactsPort orders;
    private final boolean shared;
    private final TransactionTemplate joined;
    private final TransactionTemplate isolated;

    public ActivityOrderQuota(ActivityMapper activities, EnrollmentMapper enrollments, PmtActivityBudgetMapper budgets,
            PmtActivityParticipantMapper people, UnifiedOrderActivityAccountingMapper accounting,
            PmtActivityReservationMapper reservations, EntUsageMapper usages, ActivityOrderFactsPort orders,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx,
            @Qualifier("transactionManager") PlatformTransactionManager mainTx) {
        this.activities = activities;
        this.enrollments = enrollments;
        this.budgets = budgets;
        this.people = people;
        this.accounting = accounting;
        this.reservations = reservations;
        this.usages = usages;
        this.orders = orders;
        this.shared = memberTx == mainTx;
        this.joined = new TransactionTemplate(memberTx);
        this.isolated = new TransactionTemplate(memberTx);
        this.isolated.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 会员营销与订单是不是同一个事务：是的话行锁和回滚都共用 */
    public boolean sharesOrderTransaction() {
        return shared;
    }

    // ---- 占用 ----

    /** 占名额并记账。同一单、同一活动重复提交不再占。 */
    public Taken reserve(Request r) {
        String key = r.sourceKey();
        Hold hold = run(joined, () -> take(r, key));
        Taken taken = hold.taken();
        if (shared || hold.version() == null) {
            return taken;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            run(isolated, () -> confirm(r.tenantNo(), key));
            return taken;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                try {
                    if (status == STATUS_COMMITTED) {
                        run(isolated, () -> confirm(r.tenantNo(), key));
                    } else if (status == STATUS_ROLLED_BACK) {
                        // 接手来的：前一次可能已经成了，只是还没来得及收尾，先问订单
                        boolean placed = taken.replayed() && orders.placed(r.tenantNo(), r.orderNo());
                        run(isolated, () -> placed ? confirm(r.tenantNo(), key)
                                : rollBack(r.tenantNo(), key, hold.version()));
                    }
                } catch (RuntimeException deferred) {
                    // 订单的结局已定，这里失败不能再影响它；台账留着，由恢复任务收尾
                    log.warn("[活动] 名额收尾延后 activity={} order={}", r.activityNo(), r.orderNo(), deferred);
                }
            }
        });
        return taken;
    }

    private Hold take(Request r, String key) {
        // 先锁计数那一行，同一活动的写入在这里排队。台账靠唯一键防重：先查再插会在空行上留间隙锁
        PmtActivityBudget budget = null;
        if (r.counter() == Counter.PUBLISHED) {
            budget = budgets.lock(r.tenantNo(), r.activityNo());
            if (budget == null || !Objects.equals(budget.getCurrency(), r.currency())) {
                throw unavailable();
            }
        } else if (lockActivity(r.activityNo()) == null) {
            throw unavailable();
        }
        String quotaNo = switch (r.counter()) {
            case PUBLISHED -> budget.getQuotaNo();
            case MERCHANT -> r.activityNo();
            case PLATFORM -> r.enrollmentNo();
        };
        PmtActivityReservation row = ledger(r, key, quotaNo);
        try {
            changed(reservations.insert(row));
        } catch (DuplicateKeyException replay) {
            return replayed(r, key);
        }
        boolean held = switch (r.counter()) {
            case PUBLISHED -> holdPublished(r, budget);
            case MERCHANT -> holdMerchant(r);
            case PLATFORM -> holdPlatform(r);
        };
        if (!held) {
            if (r.mustHold()) {
                throw unavailable();
            }
            log.warn("[活动] 名额或预算已满仍命中：活动 {} 订单 {} 多发 {} 份", r.activityNo(), r.orderNo(), r.units());
            changed(reservations.update(Wrappers.<PmtActivityReservation>lambdaUpdate()
                    .eq(PmtActivityReservation::getId, row.getId())
                    .set(PmtActivityReservation::getQuotaNo, NOT_HELD).set(PmtActivityReservation::getBudgetAmount, 0L)));
        }
        String usageNo = record(r, row.getReservationNo(), held);
        if (shared) {
            endWhenUsedUp(r.activityNo(), held ? quotaNo : NOT_HELD);
        }
        return new Hold(new Taken(usageNo, held, false), row.getVersion());
    }

    private Hold replayed(Request r, String key) {
        PmtActivityReservation prior = reservations.lockOrder(r.tenantNo(), key);
        // 取消过的单不能再占；同一单换了金额也不是同一次
        if (r.mustHold() && (RELEASED.equals(prior.getStatus()) || !payloadHash(r, key).equals(prior.getPayloadHash()))) {
            throw unavailable();
        }
        EntUsage usage = usages.selectList(Wrappers.<EntUsage>lambdaQuery().eq(EntUsage::getTenantNo, r.tenantNo())
                .eq(EntUsage::getSourceOrderNo, r.orderNo()).eq(EntUsage::getOperationNo, prior.getReservationNo())
                .eq(EntUsage::getUsageType, EntUsage.USE).orderByAsc(EntUsage::getId)).stream().findFirst().orElse(null);
        var taken = new Taken(usage == null ? null : usage.getUsageNo(), !NOT_HELD.equals(prior.getQuotaNo()), true);
        if (!RESERVED.equals(prior.getStatus())) {
            return new Hold(taken, null);
        }
        // 前一次还没收尾：接过来。不接的话，它回滚后的收尾会把这一单正用着的名额退掉
        changed(reservations.update(Wrappers.<PmtActivityReservation>lambdaUpdate()
                .eq(PmtActivityReservation::getId, prior.getId()).setSql("version = version + 1")));
        return new Hold(taken, prior.getVersion() + 1);
    }

    private PmtActivity lockActivity(String activityNo) {
        return activities.selectOne(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getActivityNo, activityNo)
                .last("FOR UPDATE"));
    }

    private boolean holdPublished(Request r, PmtActivityBudget budget) {
        people.ensure(r.tenantNo(), r.activityNo(), r.userNo());
        int perUser = budget.getPerUserLimit() == null ? Integer.MAX_VALUE : budget.getPerUserLimit();
        return budgets.reserve(r.tenantNo(), r.activityNo(), r.units(), r.budgetMinor()) == 1
                && people.reserve(r.tenantNo(), r.activityNo(), r.userNo(), r.units(), perUser) == 1
                && budgets.settle(r.tenantNo(), r.activityNo(), r.units(), r.budgetMinor(), r.units(), r.budgetMinor()) == 1
                && people.settle(r.tenantNo(), r.activityNo(), r.userNo(), r.units(), r.units()) == 1;
    }

    /** 份数与预算都装得下才扣；没设限量或预算（空或 0）就是不限 */
    private boolean holdMerchant(Request r) {
        return activities.update(null, Wrappers.<PmtActivity>lambdaUpdate().eq(PmtActivity::getActivityNo, r.activityNo())
                .and(w -> w.isNull(PmtActivity::getQuota).or().apply("quota_used + {0} <= quota", r.units()))
                .and(w -> w.isNull(PmtActivity::getBudgetAmount).or().le(PmtActivity::getBudgetAmount, 0)
                        .or().apply("budget_used_amount + {0} <= budget_amount", r.budgetMinor()))
                .setSql("quota_used = quota_used + {0}", r.units())
                .setSql("budget_used_amount = budget_used_amount + {0}", r.budgetMinor())) == 1;
    }

    /** 限量看报名单（商家报了多少份就是多少份）；平台花掉的钱只累计 */
    private boolean holdPlatform(Request r) {
        if (enrollments.update(null, Wrappers.<PmtEnrollment>lambdaUpdate()
                .eq(PmtEnrollment::getEnrollmentNo, r.enrollmentNo())
                .apply("quota_used + {0} <= quota", r.units())
                .setSql("quota_used = quota_used + {0}", r.units())) != 1) {
            return false;
        }
        changed(activities.update(null, Wrappers.<PmtActivity>lambdaUpdate()
                .eq(PmtActivity::getActivityNo, r.activityNo())
                .setSql("budget_used_amount = budget_used_amount + {0}", r.budgetMinor())));
        return true;
    }

    private PmtActivityReservation ledger(Request r, String key, String quotaNo) {
        LocalDateTime now = now();
        var row = new PmtActivityReservation();
        row.setTenantNo(r.tenantNo());
        row.setReservationNo(BizKey.next(BizKey.PROMO_RESERVATION));
        row.setReservationType(TYPE);
        row.setQuotaNo(quotaNo);
        row.setSourceType("ORDER");
        row.setSourceNo(r.orderNo());
        row.setSourceSnapshot(r.ruleSnapshot() == null ? "{}" : r.ruleSnapshot());
        row.setSourceKey(key);
        row.setActivityNo(r.activityNo());
        row.setVersionNo(text(version(r)));
        row.setUserNo(text(r.userNo()));
        row.setEntityNo(r.entityNo());
        row.setStoreNo(text(r.storeNo()));
        row.setCurrency(r.currency());
        row.setQuotaUnits(r.units());
        row.setBudgetAmount(r.budgetMinor());
        row.setStatus(shared ? COMMITTED : RESERVED);
        row.setPermitSnapshot("{}");
        row.setPayloadHash(payloadHash(r, key));
        row.setVersion(0L);
        row.setDeleted(0);
        row.setCreatedBy("SYSTEM");
        row.setUpdatedBy("SYSTEM");
        row.setCreatedAt(now);
        row.setUpdatedAt(now);
        row.setDeadline(now.plusMinutes(HOLD_MINUTES));
        return row;
    }

    /** 按出资方记账：平台出的一行、商家出的一行；一分没减（特价、送积分）也留一行 */
    private String record(Request r, String reservationNo, boolean held) {
        long merchant = r.amountMinor() - r.platformMinor();
        String first = null;
        if (r.platformMinor() > 0) {
            first = insert(r, reservationNo, held, PmtCoupon.BY_PLATFORM, r.platformMinor());
        }
        if (merchant > 0 || first == null) {
            String no = insert(r, reservationNo, held, PmtCoupon.BY_MERCHANT, merchant);
            first = first == null ? no : first;
        }
        return first;
    }

    private String insert(Request r, String reservationNo, boolean held, String funder, long amount) {
        var u = new EntUsage();
        u.setTenantNo(r.tenantNo());
        u.setUsageNo(BizKey.next(BizKey.PROMO_USAGE));
        u.setUsageType(EntUsage.USE);
        u.setPromoType(EntUsage.ACTIVITY);
        u.setActivityNo(r.activityNo());
        u.setActivityVersionNo(version(r));
        u.setOperationNo(reservationNo);
        u.setUserNo(text(r.userNo()));
        u.setEntityNo(r.entityNo());
        u.setStoreNo(r.storeNo());
        u.setTitle(r.title() == null || r.title().length() <= TITLE_LENGTH ? r.title() : r.title().substring(0, TITLE_LENGTH));
        u.setRedeemMode(held ? r.redeemMode() : EntUsage.QUOTA_OVERRUN);
        u.setUnits(r.units());
        u.setAmount(amount);
        u.setCurrency(r.currency());
        u.setFunder(funder);
        u.setSourceOrderNo(r.orderNo());
        u.setSubOrderNo(r.subOrderNo());
        u.setStatus(EntUsage.COMMITTED);
        u.setOccurredAt(now());
        changed(usages.insert(u));
        return u.getUsageNo();
    }

    // ---- 订单成了、没成 ----

    private Object confirm(String tenant, String key) {
        var row = lock(find(tenant, key));
        if (row != null && RESERVED.equals(row.getStatus())) {
            changed(reservations.moveOrder(tenant, key, RESERVED, COMMITTED));
            // 订单成了才看是不是用完：回滚的单不该把活动停掉
            endWhenUsedUp(row.getActivityNo(), row.getQuotaNo());
        }
        return null;
    }

    /**
     * 订单没成：名额退回，台账与使用记录都删掉（没有成立的单，不留账），与并进订单事务时回滚的结果一样。
     * 同一张单再下一次要能重新占；台账上 {@code RELEASED} 的只剩成过又取消的，那种不能再占。
     *
     * @param version 占用时的版本；已经被后一次接手的不动
     */
    private Object rollBack(String tenant, String key, long version) {
        var row = lock(find(tenant, key));
        if (row != null && RESERVED.equals(row.getStatus()) && row.getVersion() == version) {
            changed(reservations.discardOrder(tenant, key));
            giveBack(row);
            usages.discard(tenant, row.getSourceNo(), row.getReservationNo());
        }
        return null;
    }

    private PmtActivityReservation find(String tenant, String key) {
        return reservations.selectOne(Wrappers.<PmtActivityReservation>lambdaQuery()
                .eq(PmtActivityReservation::getTenantNo, tenant).eq(PmtActivityReservation::getReservationType, TYPE)
                .eq(PmtActivityReservation::getSourceKey, key));
    }

    /** 与占用时同一个加锁顺序：先计数那一行，再台账 */
    private PmtActivityReservation lock(PmtActivityReservation row) {
        if (row == null) {
            return null;
        }
        if (counterOf(row) == Counter.PUBLISHED) {
            budgets.lock(row.getTenantNo(), row.getActivityNo());
        } else {
            lockActivity(row.getActivityNo());
        }
        return reservations.lockOrder(row.getTenantNo(), row.getSourceKey());
    }

    private Counter counterOf(PmtActivityReservation row) {
        String quota = row.getQuotaNo();
        if (NOT_HELD.equals(quota) || row.getActivityNo().equals(quota)) {
            return Counter.MERCHANT;
        }
        return enrollments.exists(Wrappers.<PmtEnrollment>lambdaQuery().eq(PmtEnrollment::getEnrollmentNo, quota))
                ? Counter.PLATFORM : Counter.PUBLISHED;
    }

    /** 份数或预算用完就把商家活动收尾，并说清为什么停。平台活动按报名各算各的，不停 */
    private void endWhenUsedUp(String activityNo, String quotaNo) {
        if (!activityNo.equals(quotaNo)) {
            return;
        }
        var a = activities.selectOne(Wrappers.<PmtActivity>lambdaQuery().eq(PmtActivity::getActivityNo, activityNo));
        String reason = !a.hasQuotaLeft() ? PmtActivity.ENDED_QUOTA : !a.hasBudgetLeft() ? PmtActivity.ENDED_BUDGET : null;
        if (reason != null && activities.update(null, Wrappers.<PmtActivity>lambdaUpdate()
                .eq(PmtActivity::getActivityNo, activityNo).eq(PmtActivity::getStatus, PmtActivity.RUNNING)
                .set(PmtActivity::getStatus, PmtActivity.ENDED).set(PmtActivity::getEndedReason, reason)) == 1) {
            log.info("[活动] {} 用完自动结束：{}", activityNo, reason);
        }
    }

    // ---- 取消 ----

    /** 这一单还算数的活动使用记录 */
    public List<EntUsage> ofOrder(String orderNo) {
        return recordsOf(orderNo).stream().filter(u -> EntUsage.COMMITTED.equals(u.getStatus())).toList();
    }

    /** 这一单用过的活动，退回了的也在：取消、退款之后仍要说得清当时减了什么 */
    public List<EntUsage> recordsOf(String orderNo) {
        return DataScopeContext.executeWithoutScope(() -> usages.selectList(Wrappers.<EntUsage>lambdaQuery()
                .eq(EntUsage::getTenantNo, TENANT).eq(EntUsage::getSourceOrderNo, orderNo)
                .eq(EntUsage::getPromoType, EntUsage.ACTIVITY).eq(EntUsage::getUsageType, EntUsage.USE)
                .orderByAsc(EntUsage::getId)));
    }

    /** 退回一次占用：按台账退名额和预算，原使用记录标已回补、另记一笔退回。重复调用只退一次。 */
    public void reverse(String tenant, String reservationNo) {
        run(joined, () -> {
            var row = lock(reservations.selectOne(Wrappers.<PmtActivityReservation>lambdaQuery()
                    .eq(PmtActivityReservation::getTenantNo, tenant)
                    .eq(PmtActivityReservation::getReservationNo, reservationNo)));
            if (row == null || RELEASED.equals(row.getStatus())) {
                return null;
            }
            changed(reservations.moveOrder(tenant, row.getSourceKey(), row.getStatus(), RELEASED));
            giveBack(row);
            LocalDateTime now = now();
            for (EntUsage u : usages.selectList(Wrappers.<EntUsage>lambdaQuery().eq(EntUsage::getTenantNo, tenant)
                    .eq(EntUsage::getSourceOrderNo, row.getSourceNo()).eq(EntUsage::getOperationNo, reservationNo)
                    .eq(EntUsage::getUsageType, EntUsage.USE).orderByAsc(EntUsage::getId))) {
                changed(usages.update(Wrappers.<EntUsage>lambdaUpdate().eq(EntUsage::getId, u.getId())
                        .set(EntUsage::getStatus, EntUsage.REVERTED).set(EntUsage::getRevertedAt, now)));
                u.setId(null);
                u.setOriginUsageNo(u.getUsageNo());
                u.setUsageNo(BizKey.next(BizKey.PROMO_USAGE));
                u.setUsageType(EntUsage.REVERSAL);
                u.setOccurredAt(now);
                u.setVersion(null);
                u.setCreatedAt(null);
                u.setUpdatedAt(null);
                changed(usages.insert(u));
            }
            return null;
        });
    }

    private void giveBack(PmtActivityReservation row) {
        if (NOT_HELD.equals(row.getQuotaNo())) {
            return;
        }
        Counter counter = counterOf(row);
        if (counter == Counter.PUBLISHED) {
            changed(accounting.reverseBudget(row.getTenantNo(), row.getActivityNo(), row.getBudgetAmount()));
            changed(accounting.reverseParticipant(row.getTenantNo(), row.getActivityNo(), row.getUserNo()));
            return;
        }
        if (counter == Counter.PLATFORM) {
            changed(enrollments.update(null, Wrappers.<PmtEnrollment>lambdaUpdate()
                    .eq(PmtEnrollment::getEnrollmentNo, row.getQuotaNo())
                    .setSql("quota_used = GREATEST(quota_used - {0}, 0)", row.getQuotaUnits())));
        }
        changed(activities.update(null, Wrappers.<PmtActivity>lambdaUpdate()
                .eq(PmtActivity::getActivityNo, row.getActivityNo())
                .setSql(counter == Counter.MERCHANT, "quota_used = GREATEST(quota_used - {0}, 0)", row.getQuotaUnits())
                .setSql("budget_used_amount = GREATEST(budget_used_amount - {0}, 0)", row.getBudgetAmount())));
    }

    // ---- 恢复 ----

    /** 占住了却没等到收尾的：问订单侧这一单下成了没有 */
    public int recoverPending(int limit) {
        if (limit < 1 || limit > 1000) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        int count = 0;
        for (var row : DataScopeContext.executeWithoutScope(() -> reservations.pendingOrder(now(), limit))) {
            boolean settled = false;
            try {
                boolean placed = orders.placed(row.getTenantNo(), row.getSourceNo());
                run(isolated, () -> placed ? confirm(row.getTenantNo(), row.getSourceKey())
                        : rollBack(row.getTenantNo(), row.getSourceKey(), row.getVersion()));
                settled = true;
                count++;
            } catch (RuntimeException failed) {
                log.warn("[活动] 名额恢复失败，5 分钟后再试 activity={} order={}", row.getActivityNo(), row.getSourceNo(), failed);
            } finally {
                if (!settled) {
                    DataScopeContext.executeWithoutScope(() -> reservations.deferOrder(row.getTenantNo(), row.getSourceKey(),
                            now().plusMinutes(5)));
                }
            }
        }
        return count;
    }

    // ---- 公共 ----

    /** 规则摘要是 64 位哈希，列宽 32；与订单侧存法一致 */
    private static String version(Request r) {
        String v = r.versionNo();
        return v == null || v.length() <= VERSION_LENGTH ? v : v.substring(0, VERSION_LENGTH);
    }

    private static String payloadHash(Request r, String key) {
        return ActivityCommandDeduplicator.hash(key + "|" + r.amountMinor());
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }

    private static <T> T run(TransactionTemplate template, Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(() -> template.execute(status -> work.get()));
    }

    private static void changed(int count) {
        if (count != 1) {
            throw unavailable();
        }
    }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.ACTIVITY_CHOICE_UNAVAILABLE);
    }
}
