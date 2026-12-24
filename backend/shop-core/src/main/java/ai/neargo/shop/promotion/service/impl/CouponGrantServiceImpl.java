package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.numbering.CoreMarketingDocumentNumbers;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO;
import ai.neargo.shop.promotion.dto.CouponVOs.CouponIssueVO.SkipReason;
import ai.neargo.shop.promotion.dto.TimesCardIssueReason;
import ai.neargo.shop.promotion.entity.EntGrant;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntIssueBatch;
import ai.neargo.shop.promotion.entity.EntLedger;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtActivityBudget;
import ai.neargo.shop.promotion.entity.PmtActivityReservation;
import ai.neargo.shop.promotion.entity.PmtActivityScope;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntGrantMapper;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntIssueBatchMapper;
import ai.neargo.shop.promotion.mapper.EntLedgerMapper;
import ai.neargo.shop.promotion.mapper.EntTemplateMapper;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityBudgetMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityReservationMapper;
import ai.neargo.shop.promotion.mapper.PmtActivityScopeMapper;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import ai.neargo.shop.promotion.service.CouponGrantService;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.member.MemberQueryPort.Audience;
import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import ai.neargo.shop.spi.member.MemberQueryPort.SegmentAudience;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 领券、定向发券、平台发券与活动奖励（TDD-券迁移 P2、P4）。
 *
 * <p>发放、持券、流水、额度在同一个会员营销事务里；单据号登记与主体锁在主库事务里，包在外层。
 * 限领、库存、预算都在锁住这张券的总量行之后判，同一张券的发放在那里排队，所以不会超发。
 */
@Service
public class CouponGrantServiceImpl implements CouponGrantService {

    private static final Logger log = LoggerFactory.getLogger(CouponGrantServiceImpl.class);
    private static final String TENANT = "MAIN";
    private static final String SYSTEM = "PMT";
    /** 占名额多久没收尾就去问订单 */
    private static final int HOLD_MINUTES = 30;
    /** 去掉 0/O/1/I/L：店员照着顾客屏幕手输，这几个分不清 */
    private static final String CODE_ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final EntTemplateMapper templates;
    private final PmtActivityBudgetMapper quotas;
    private final PmtActivityScopeMapper scopes;
    private final PmtActivityReservationMapper reservations;
    private final EntIssueBatchMapper batches;
    private final EntGrantMapper grants;
    private final EntInstanceMapper instances;
    private final EntLedgerMapper ledger;
    private final EntUsageMapper usages;
    private final MemberQueryPort members;
    private final CoreMarketingDocumentNumbers documentNumbers;
    private final StoreOwnershipWritePort ownership;
    private final ObjectMapper json;
    private final TransactionTemplate memberTx;
    /** 订单事务结束后放开名额用：那时外层事务已经完了，要自己开一个 */
    private final TransactionTemplate ownTx;

    public CouponGrantServiceImpl(EntTemplateMapper templates, PmtActivityBudgetMapper quotas,
            PmtActivityScopeMapper scopes, PmtActivityReservationMapper reservations,
            EntIssueBatchMapper batches, EntGrantMapper grants,
            EntInstanceMapper instances, EntLedgerMapper ledger, EntUsageMapper usages, MemberQueryPort members,
            CoreMarketingDocumentNumbers documentNumbers, StoreOwnershipWritePort ownership, ObjectMapper json,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx) {
        this.templates = templates;
        this.quotas = quotas;
        this.scopes = scopes;
        this.reservations = reservations;
        this.batches = batches;
        this.grants = grants;
        this.instances = instances;
        this.ledger = ledger;
        this.usages = usages;
        this.members = members;
        this.documentNumbers = documentNumbers;
        this.ownership = ownership;
        this.json = json;
        this.memberTx = new TransactionTemplate(memberTx);
        this.ownTx = new TransactionTemplate(memberTx);
        this.ownTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ---- 顾客自领 ----

    @Override
    public String claim(String userNo, String couponNo, String requestKey) {
        return DataScopeContext.executeWithoutScope(() -> {
            String entityNo = require(couponNo, null).getEntityNo();
            return documentNumbers.transaction(Map.of(DocumentType.MARKETING_USER_COUPON, 1), () -> {
                lockOwner(entityNo);
                return memberTx.execute(tx -> claimLocked(userNo, couponNo, requestKey));
            });
        });
    }

    private String claimLocked(String userNo, String couponNo, String requestKey) {
        PmtActivityBudget quota = lock(couponNo);
        String grantNo = BizKey.next(BizKey.PROMO_GRANT);
        // 键里带上券号：同一个键拿去领另一张券，是另一次领取
        String source = requestKey == null ? grantNo : digest(couponNo, requestKey);
        EntInstance replay = requestKey == null ? null : instances.claimed(TENANT, userNo, source);
        if (replay != null) {
            return replay.getInstanceNo();
        }
        EntTemplate t = require(couponNo, null);
        if (!t.getAllowedIssueModes().contains('"' + PmtCoupon.ISSUE_CENTER + '"')
                || !CouponRule.payable(t.getRedeemMode(), t.getBenefitMode())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        LocalDateTime now = now();
        if (!issuable(t) || !open(t, now)) {
            throw BizException.of(ErrorCode.COUPON_NOT_ACTIVE);
        }
        PmtActivityBudget mine = usersOf(couponNo, List.of(userNo)).get(userNo);
        if (used(mine) >= quota.getPerUserLimit() || left(quota) < 1) {
            throw BizException.of(ErrorCode.COUPON_SOLD_OUT);
        }
        spend(quota, 1, exposure(t));
        EntGrant grant = grant(grantNo, EntGrant.CLAIM, source, null, t, userNo, userNo, now);
        return give(grant, t, snapshot(t), mine, now);
    }

    // ---- 发给指定的一个人 ----

    @Override
    public String issueTo(String couponNo, String userNo, int count, DirectTarget target, String operatorNo) {
        String batchNo = BizKey.next(BizKey.PROMO_ISSUE);
        direct(couponNo, userNo, count, BizKey.next(BizKey.PROMO_GRANT), EntGrant.BATCH, batchNo, batchNo, operatorNo,
                (t, now) -> {
            EntIssueBatch batch = new EntIssueBatch();
            batch.setTenantNo(TENANT);
            batch.setBatchNo(batchNo);
            batch.setEntityNo(t.getEntityNo());
            batch.setIssueMode(EntIssueBatch.SINGLE_USER);
            batch.setAudienceSnapshot(json.writeValueAsString(target));
            batch.setOperatorNo(operatorNo);
            finish(batch, t, count, count, List.of(), now);
        });
        return batchNo;
    }

    @Override
    public void reward(String userNo, String couponNo, int count, String activityNo, String requestKey) {
        if (count > 0) {
            direct(couponNo, userNo, count, rewardGrantNo(activityNo, userNo, requestKey), EntGrant.ACTIVITY,
                    activityNo, null, null, (t, now) -> { });
        }
    }

    /** @param grantNo 发放号；已经发过这个号就什么都不做 */
    private void direct(String couponNo, String userNo, int count, String grantNo, String sourceType, String sourceNo,
            String batchNo, String operatorNo, BiConsumer<EntTemplate, LocalDateTime> record) {
        DataScopeContext.executeWithoutScope(() -> {
            String entityNo = require(couponNo, null).getEntityNo();
            return documentNumbers.transaction(Map.of(DocumentType.MARKETING_COUPON_ISSUE, 1,
                    DocumentType.MARKETING_USER_COUPON, count), () -> {
                        lockOwner(entityNo);
                        return memberTx.execute(tx -> {
                            PmtActivityBudget quota = lock(couponNo);
                            if (grants.exists(Wrappers.<EntGrant>lambdaQuery().eq(EntGrant::getTenantNo, TENANT)
                                    .eq(EntGrant::getGrantNo, grantNo))) {
                                return null;
                            }
                            EntTemplate t = require(couponNo, null);
                            LocalDateTime now = now();
                            if (!issuable(t) || !open(t, now)) {
                                throw BizException.of(ErrorCode.COUPON_NOT_ACTIVE);
                            }
                            PmtActivityBudget mine = usersOf(couponNo, List.of(userNo)).get(userNo);
                            if (left(quota) < count) {
                                throw BizException.of(ErrorCode.COUPON_SOLD_OUT);
                            }
                            if (used(mine) + count > quota.getPerUserLimit()) {
                                throw BizException.of(ErrorCode.COUPON_USER_LIMIT);
                            }
                            spend(quota, count, exposure(t));
                            EntGrant grant = grant(grantNo, sourceType, sourceNo, batchNo, t,
                                    userNo, operatorNo, now);
                            grant.setQuantity(count);
                            give(grant, t, snapshot(t), mine, now);
                            record.accept(t, now);
                            return null;
                        });
                    });
        });
    }

    // ---- 卖出去的次卡 ----

    @Override
    public void holdSold(List<SoldCards> lines) {
        DataScopeContext.executeWithoutScope(() -> memberTx.execute(tx -> {
            // 一单买几种卡时按同一个顺序锁，两单不会互相等
            lines.stream().sorted(Comparator.comparing(SoldCards::skuNo)).forEach(line -> {
                EntTemplate t = templates.cardSoldBy(TENANT, line.entityNo(), line.skuNo(), line.orderedAt());
                if (t != null) {
                    holdLocked(line, t);
                }
            });
            return null;
        }));
    }

    private void holdLocked(SoldCards line, EntTemplate t) {
        PmtActivityBudget quota = lock(t.getTemplateNo());
        PmtActivityBudget mine = usersOf(t.getTemplateNo(), List.of(line.userNo())).get(line.userNo());
        if (left(quota) < line.owed()) {
            throw BizException.of(ErrorCode.TIMES_CARD_SOLD_OUT);
        }
        long taken = mine == null ? 0L : mine.getQuotaHeld() + mine.getQuotaUsed();
        if (quota.getPerUserLimit() != null && taken + line.owed() > quota.getPerUserLimit()) {
            throw BizException.of(ErrorCode.TIMES_CARD_USER_LIMIT);
        }
        if (mine == null) {
            mine = PmtActivityBudget.forTemplateUser(t.getTemplateNo(), line.userNo());
            mine.setTenantNo(TENANT);
            changed(quotas.insert(mine));
        }
        changed(quotas.addHeld(mine.getId(), line.owed()));
        changed(quotas.addHeld(quota.getId(), line.owed()));

        String key = saleKey(line.orderNo(), line.lineNo());
        PmtActivityReservation hold = new PmtActivityReservation();
        hold.setTenantNo(TENANT);
        hold.setReservationNo(BizKey.next(BizKey.PROMO_RESERVATION));
        hold.setReservationType(PmtActivityReservation.ENT_SALE);
        hold.setSourceType(EntGrant.ORDER);
        hold.setSourceNo(line.orderNo());
        hold.setSourceSnapshot(json.writeValueAsString(Map.of("lineNo", line.lineNo())));
        hold.setSourceKey(key);
        hold.setPayloadHash(key);
        hold.setTemplateNo(t.getTemplateNo());
        hold.setTemplateVersionNo(t.getVersionNo());
        hold.setQuotaNo(quota.getQuotaNo());
        hold.setUserNo(line.userNo());
        hold.setEntityNo(line.entityNo());
        hold.setStoreNo(line.storeNo());
        hold.setCurrency(t.getCurrency());
        hold.setQuotaUnits(line.owed());
        hold.setBudgetAmount(0L);
        hold.setStatus(PmtActivityReservation.RESERVED);
        hold.setPermitSnapshot("{}");
        hold.setDeadline(now().plusMinutes(HOLD_MINUTES));
        changed(reservations.insert(hold));
    }

    @Override
    public void releaseSold(String orderNo, String lineNo) {
        DataScopeContext.executeWithoutScope(() -> {
            PmtActivityReservation hold = reservations.findCard(TENANT, saleKey(orderNo, lineNo));
            return hold == null ? null : ownTx.execute(tx -> {
                settleHold(lock(hold.getTemplateNo()), hold, null);
                return null;
            });
        });
    }

    /**
     * 占的名额收尾，总量行已锁住。
     *
     * @param grantNo 转给这次发放；空 = 放开
     */
    private void settleHold(PmtActivityBudget quota, PmtActivityReservation hold, String grantNo) {
        if (hold == null || reservations.moveCard(TENANT, hold.getSourceKey(),
                grantNo == null ? PmtActivityReservation.RELEASED : PmtActivityReservation.MOVED, grantNo) == 0) {
            return;
        }
        changed(quotas.addHeld(quota.getId(), -hold.getQuotaUnits()));
        changed(quotas.addHeld(usersOf(hold.getTemplateNo(), List.of(hold.getUserNo())).get(hold.getUserNo()).getId(),
                -hold.getQuotaUnits()));
    }

    @Override
    public void syncSold(SoldCards sold) {
        DataScopeContext.executeWithoutScope(() -> {
            PmtActivityReservation hold = reservations.findCard(TENANT, saleKey(sold.orderNo(), sold.lineNo()));
            EntTemplate t = soldVersion(sold, hold);
            if (t == null || sold.userNo() == null) {
                keepUnissued(sold, t, t == null ? TimesCardIssueReason.NO_CARD : TimesCardIssueReason.NO_BUYER);
                return null;
            }
            return documentNumbers.transaction(Map.of(DocumentType.MARKETING_USER_COUPON, Math.max(1, sold.owed())),
                    () -> {
                        lockOwner(sold.entityNo());
                        return memberTx.execute(tx -> {
                            syncLocked(sold, t, hold);
                            return null;
                        });
                    });
        });
    }

    @Override
    public void markIssueFailed(SoldCards sold) {
        DataScopeContext.executeWithoutScope(() -> {
            keepUnissued(sold, soldVersion(sold, reservations.findCard(TENANT, saleKey(sold.orderNo(), sold.lineNo()))),
                    TimesCardIssueReason.ISSUE_FAILED);
            return null;
        });
    }

    /** 占过名额的按占的那一版，没占过的按下单那一刻的；没绑次卡为空 */
    private EntTemplate soldVersion(SoldCards sold, PmtActivityReservation hold) {
        return hold != null ? templates.version(TENANT, hold.getTemplateVersionNo())
                : templates.cardSoldBy(TENANT, sold.entityNo(), sold.skuNo(), sold.orderedAt());
    }

    private EntGrant soldGrant(SoldCards sold) {
        return grants.selectOne(Wrappers.<EntGrant>lambdaQuery().eq(EntGrant::getTenantNo, TENANT)
                .eq(EntGrant::getGrantNo, soldGrantNo(sold.orderNo(), sold.lineNo())));
    }

    /**
     * 该发而发不出去的留一条发放记录，发放号与真正发放的同一个；不用再发了就终止它。
     * 主体用独占锁：没绑次卡的没有总量行可锁，同一单同时来两次也只留一条。
     */
    private void keepUnissued(SoldCards sold, EntTemplate t, TimesCardIssueReason reason) {
        if (sold.owed() <= 0 && soldGrant(sold) == null) {
            return;
        }
        documentNumbers.transaction(Map.of(), () -> {
            ownership.lockEntityExclusiveAndCheck(TENANT, sold.entityNo());
            return memberTx.execute(tx -> {
                EntGrant before = soldGrant(sold);
                if (before != null && EntGrant.COMMITTED.equals(before.getStatus())) {
                    return null;
                }
                if (sold.owed() <= 0) {
                    abort(before);
                    return null;
                }
                EntGrant row = new EntGrant();
                row.setTenantNo(TENANT);
                row.setGrantNo(soldGrantNo(sold.orderNo(), sold.lineNo()));
                row.setGrantType(EntGrant.PAID_CARD);
                row.setSourceType(EntGrant.ORDER);
                row.setSourceNo(sold.orderNo());
                row.setSourceSnapshot(json.writeValueAsString(new SoldLine(sold.lineNo(), sold.skuNo())));
                row.setTemplateVersionNo(t == null ? null : t.getVersionNo());
                row.setUserNo(sold.userNo());
                row.setEntityNo(sold.entityNo());
                row.setStoreNo(sold.storeNo());
                row.setQuantity(sold.owed());
                row.setStatus(EntGrant.EXCEPTION);
                row.setReasonCode(reason.name());
                save(row, before);
                log.warn("[次卡] 付清了没发出去 order={} line={} 原因 {}", sold.orderNo(), sold.lineNo(), reason);
                return null;
            });
        });
    }

    private void abort(EntGrant before) {
        if (before != null && EntGrant.EXCEPTION.equals(before.getStatus())) {
            EntGrant change = new EntGrant();
            change.setId(before.getId());
            change.setStatus(EntGrant.ABORTED);
            changed(grants.updateById(change));
        }
    }

    /** @param before 之前没发出去留下的那条，接着用它；没有就新建 */
    private void save(EntGrant row, EntGrant before) {
        changed(before == null ? grants.insert(row)
                : grants.update(row, Wrappers.<EntGrant>lambdaUpdate().eq(EntGrant::getId, before.getId())
                        .set(row.getReasonCode() == null, EntGrant::getReasonCode, null)));
    }

    private void syncLocked(SoldCards sold, EntTemplate t, PmtActivityReservation hold) {
        PmtActivityBudget quota = lock(t.getTemplateNo());
        String grantNo = soldGrantNo(sold.orderNo(), sold.lineNo());
        EntGrant before = soldGrant(sold);
        if (before == null || !EntGrant.COMMITTED.equals(before.getStatus())) {
            settleHold(quota, hold, sold.owed() > 0 ? grantNo : null);
            if (sold.owed() > 0) {
                // 钱已经收了，这里不再判上限：上限在下单占名额时判
                spend(quota, sold.owed(), 0L);
                EntGrant grant = grant(grantNo, EntGrant.ORDER, sold.orderNo(), null, t, sold.userNo(), null, now());
                grant.setGrantType(EntGrant.PAID_CARD);
                grant.setStoreNo(sold.storeNo());
                grant.setQuantity(sold.owed());
                save(grant, before);
                units(grant, t, snapshot(t), usersOf(t.getTemplateNo(), List.of(sold.userNo())).get(sold.userNo()),
                        sold.paidAt());
            } else {
                abort(before);
            }
            return;
        }
        // 先收没用过的。名额不退：上限管的是一共发过多少张
        List<EntInstance> live = instances.lockGranted(TENANT, grantNo).stream()
                .filter(i -> !EntInstance.REVOKED.equals(i.getStatus()))
                .sorted(Comparator.comparing(EntInstance::unused).reversed()).toList();
        int surplus = Math.max(0, live.size() - sold.owed());
        live.stream().limit(surplus).forEach(i -> revoke(i, sold.orderNo()));
    }

    @Override
    public String rewardGrantNo(String activityNo, String userNo, String requestKey) {
        return BizKey.PROMO_GRANT + digest(activityNo, userNo, requestKey).substring(BizKey.PROMO_GRANT.length());
    }

    /** 发放号由订单行算出，同一行只发得出一次 */
    static String soldGrantNo(String orderNo, String lineNo) {
        return BizKey.PROMO_GRANT + saleKey(orderNo, lineNo).substring(0, 32 - BizKey.PROMO_GRANT.length());
    }

    private static String saleKey(String orderNo, String lineNo) {
        return ActivityCommandDeduplicator.hash(orderNo + "|" + lineNo);
    }

    private void revoke(EntInstance i, String orderNo) {
        if (!i.unused()) {
            log.warn("[次卡] 收回了用过的卡 card={} order={} 剩余 {}/{}", i.getInstanceNo(), orderNo,
                    i.getRemainingUnits(), i.getTotalUnits());
        }
        int left = i.getRemainingUnits();
        i.setRemainingUnits(0);
        i.setAssetSeq(i.getAssetSeq() + 1);
        changed(instances.update(Wrappers.<EntInstance>lambdaUpdate().eq(EntInstance::getId, i.getId())
                .set(EntInstance::getStatus, EntInstance.REVOKED).set(EntInstance::getRemainingUnits, 0)
                .set(EntInstance::getAssetSeq, i.getAssetSeq())));
        changed(ledger.insert(entry(i, EntLedger.REVOKE, i.getGrantNo(), -left, now())));
    }

    /** 平台券没有商家主体可锁 */
    private void lockOwner(String entityNo) {
        if (!PmtActivity.PLATFORM_ENTITY.equals(entityNo)) {
            ownership.lockEntityAndCheck(TENANT, entityNo);
        }
    }

    // ---- 商家定向发放 ----

    @Override
    public CouponIssueVO issue(String entityNo, String couponNo, String segmentNo, List<AudienceItem> audiences,
            String operatorNo, String requestKey, boolean reachableOnly) {
        boolean byItems = audiences != null && !audiences.isEmpty();
        // 受众条件的摘要：同一个键换了发放对象要认得出来
        String audienceRef = ActivityCommandDeduplicator.hash(json.writeValueAsString(
                Arrays.asList(byItems ? audiences : segmentNo, reachableOnly)));
        String batchNo = requestKey == null ? BizKey.next(BizKey.PROMO_ISSUE)
                : BizKey.PROMO_ISSUE + digest(entityNo, couponNo, requestKey).substring(2);
        return DataScopeContext.executeWithoutScope(() -> {
            // 先看重放与能不能发，再去解析人群：人群可能很大，单号也要按人数预留
            CouponIssueVO replay = replay(batchNo, audienceRef);
            if (replay != null) {
                return replay;
            }
            if (!issuable(require(couponNo, entityNo))) {
                throw BizException.of(ErrorCode.COUPON_NOT_ACTIVE);
            }
            String scene = reachableOnly ? "COUPON" : null;
            SegmentAudience audience;
            if (byItems) {
                var resolved = members.resolve(entityNo, audiences, scene);
                audience = new SegmentAudience(resolved.matched(), resolved.reachable());
            } else {
                audience = members.resolveSegment(entityNo, segmentNo, scene);
            }
            EntIssueBatch batch = new EntIssueBatch();
            batch.setTenantNo(TENANT);
            batch.setBatchNo(batchNo);
            batch.setEntityNo(entityNo);
            batch.setIssueMode(PmtCoupon.ISSUE_TARGETED);
            batch.setSegmentNo(!byItems ? segmentNo
                    : audiences.size() == 1 && AudienceItem.SEGMENT.equals(audiences.getFirst().type())
                            ? audiences.getFirst().value() : null);
            batch.setAudienceFactRef(audienceRef);
            batch.setAudienceSnapshot(byItems ? json.writeValueAsString(audiences) : null);
            batch.setOperatorNo(operatorNo);
            return documentNumbers.transaction(Map.of(DocumentType.MARKETING_COUPON_ISSUE, 1,
                    DocumentType.MARKETING_USER_COUPON, audience.reachable().size()), () -> {
                        ownership.lockEntityAndCheck(TENANT, entityNo);
                        return memberTx.execute(tx -> issueLocked(batch, couponNo, audience));
                    });
        });
    }

    private CouponIssueVO issueLocked(EntIssueBatch batch, String couponNo, SegmentAudience audience) {
        PmtActivityBudget quota = lock(couponNo);
        CouponIssueVO replay = replay(batch.getBatchNo(), batch.getAudienceFactRef());
        if (replay != null) {
            return replay;
        }
        EntTemplate t = require(couponNo, batch.getEntityNo());
        if (!issuable(t)) {
            throw BizException.of(ErrorCode.COUPON_NOT_ACTIVE);
        }
        List<String> users = audience.reachable().stream().map(Audience::userNo).distinct().toList();
        Map<String, PmtActivityBudget> counts = usersOf(couponNo, users);
        List<String> eligible = users.stream().filter(u -> used(counts.get(u)) < quota.getPerUserLimit()).toList();
        List<String> targets = eligible.subList(0, (int) Math.min(eligible.size(), left(quota)));

        // 存成数组：JSON 列会重排对象的键，再读时原因的先后就变了
        List<SkipReason> skips = Stream.of(
                        new SkipReason("UNREACHABLE", audience.matched() - audience.reachable().size()),
                        new SkipReason("ALREADY_HAS", audience.reachable().size() - eligible.size()),
                        new SkipReason("SOLD_OUT", eligible.size() - targets.size()))
                .filter(s -> s.count() > 0).toList();

        LocalDateTime now = now();
        spend(quota, targets.size(), exposure(t));
        String rule = targets.isEmpty() ? null : snapshot(t);
        for (String user : targets) {
            EntGrant grant = grant(BizKey.next(BizKey.PROMO_GRANT), EntGrant.BATCH, batch.getBatchNo(),
                    batch.getBatchNo(), t, user, batch.getOperatorNo(), now);
            give(grant, t, rule, counts.get(user), now);
        }
        finish(batch, t, audience.matched(), targets.size(), skips, now);
        log.info("[券] 定向发放 {} 批次 {} 计划 {} 发出 {} 跳过 {}", couponNo, batch.getBatchNo(),
                audience.matched(), targets.size(), skips);
        return view(batch, couponNo, EntUsageMapper.Used.NONE);
    }

    private void finish(EntIssueBatch batch, EntTemplate t, int planned, int issued, List<SkipReason> skips, LocalDateTime now) {
        batch.setTemplateVersionNo(t.getVersionNo());
        batch.setPlannedCount(planned);
        batch.setIssuedCount(issued);
        batch.setSkippedCount(planned - issued);
        batch.setFailedCount(0);
        batch.setPendingCount(0);
        batch.setSkipReasons(json.writeValueAsString(skips));
        batch.setCurrency(t.getCurrency());
        batch.setMaxExposureAmount(Math.multiplyExact(issued, exposure(t)));
        batch.setStatus(EntIssueBatch.COMPLETED);
        batch.setIssuedAt(now);
        changed(documentNumbers.bind(DocumentType.MARKETING_COUPON_ISSUE, SYSTEM, "ent_issue_batch", batch,
                batch.getBatchNo(), batches::insert, EntIssueBatch::setDocumentNo));
    }

    private CouponIssueVO replay(String batchNo, String audienceRef) {
        EntIssueBatch previous = batches.selectOne(Wrappers.<EntIssueBatch>lambdaQuery()
                .eq(EntIssueBatch::getTenantNo, TENANT).eq(EntIssueBatch::getBatchNo, batchNo));
        if (previous == null) {
            return null;
        }
        if (!audienceRef.equals(previous.getAudienceFactRef())) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return views(List.of(previous)).getFirst();
    }

    @Override
    public List<CouponIssueVO> issues(String entityNo, String couponNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            var query = Wrappers.<EntIssueBatch>lambdaQuery().eq(EntIssueBatch::getTenantNo, TENANT)
                    .eq(EntIssueBatch::getEntityNo, entityNo)
                    .eq(EntIssueBatch::getIssueMode, PmtCoupon.ISSUE_TARGETED).orderByDesc(EntIssueBatch::getId);
            if (couponNo != null && !couponNo.isBlank()) {
                List<String> versions = templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                        .select(EntTemplate::getVersionNo).eq(EntTemplate::getTenantNo, TENANT)
                        .eq(EntTemplate::getEntityNo, entityNo).eq(EntTemplate::getTemplateNo, couponNo))
                        .stream().map(EntTemplate::getVersionNo).toList();
                if (versions.isEmpty()) {
                    return List.of();
                }
                query.in(EntIssueBatch::getTemplateVersionNo, versions);
            }
            return views(batches.selectList(query));
        });
    }

    private List<CouponIssueVO> views(List<EntIssueBatch> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        documentNumbers.load(DocumentType.MARKETING_COUPON_ISSUE, SYSTEM, "ent_issue_batch", rows,
                EntIssueBatch::getBatchNo, EntIssueBatch::setDocumentNo);
        Map<String, String> couponOf = templates.selectList(Wrappers.<EntTemplate>lambdaQuery()
                        .select(EntTemplate::getVersionNo, EntTemplate::getTemplateNo).eq(EntTemplate::getTenantNo, TENANT)
                        .eq(EntTemplate::getEntityNo, rows.getFirst().getEntityNo())
                        .in(EntTemplate::getVersionNo, rows.stream().map(EntIssueBatch::getTemplateVersionNo).distinct().toList()))
                .stream().collect(Collectors.toMap(EntTemplate::getVersionNo, EntTemplate::getTemplateNo));
        Map<String, EntUsageMapper.Used> used = usages.byBatch(TENANT, rows.getFirst().getEntityNo(),
                        rows.stream().map(EntIssueBatch::getBatchNo).toList())
                .stream().collect(Collectors.toMap(EntUsageMapper.Used::no, Function.identity()));
        return rows.stream().map(b -> view(b, couponOf.get(b.getTemplateVersionNo()),
                used.getOrDefault(b.getBatchNo(), EntUsageMapper.Used.NONE))).toList();
    }

    private CouponIssueVO view(EntIssueBatch b, String couponNo, EntUsageMapper.Used used) {
        return new CouponIssueVO(b.getBatchNo(), couponNo, b.getSegmentNo(), b.getPlannedCount(), b.getIssuedCount(),
                b.getSkippedCount(), List.of(json.readValue(b.getSkipReasons(), SkipReason[].class)), b.getMaxExposureAmount(), b.getOperatorNo(),
                b.getIssuedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                b.getAudienceSnapshot() == null ? List.of()
                        : List.of(json.readValue(b.getAudienceSnapshot(), AudienceItem[].class)), used.times(), used.amountMinor(), b.getDocumentNo());
    }

    // ---- 发放的公共部分：调用前已锁住总量行 ----

    private PmtActivityBudget lock(String couponNo) {
        PmtActivityBudget quota = quotas.lockTemplate(TENANT, couponNo);
        if (quota == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return quota;
    }

    private Map<String, PmtActivityBudget> usersOf(String couponNo, List<String> users) {
        return users.isEmpty() ? Map.of() : quotas.lockTemplateUsers(TENANT, couponNo, users).stream()
                .collect(Collectors.toMap(PmtActivityBudget::getUserNo, Function.identity()));
    }

    /** 记总量。预算不够整批拒绝：发一半说不清发到了谁 */
    private void spend(PmtActivityBudget quota, int count, long each) {
        if (count == 0) {
            return;
        }
        long amount = Math.multiplyExact(count, each);
        if (quota.getBudgetLimitAmount() != null
                && quota.getBudgetUsedAmount() + quota.getBudgetHeldAmount() + amount > quota.getBudgetLimitAmount()) {
            throw BizException.of(ErrorCode.COUPON_BUDGET_EXCEEDED);
        }
        changed(quotas.addUsed(quota.getId(), count, amount));
    }

    private static EntGrant grant(String grantNo, String sourceType, String sourceNo, String batchNo, EntTemplate t,
            String userNo, String operatorNo, LocalDateTime now) {
        EntGrant g = new EntGrant();
        g.setTenantNo(TENANT);
        g.setGrantNo(grantNo);
        g.setGrantType(EntGrant.ISSUE);
        g.setBatchNo(batchNo);
        g.setSourceType(sourceType);
        g.setSourceNo(sourceNo);
        g.setTemplateVersionNo(t.getVersionNo());
        g.setUserNo(userNo);
        g.setEntityNo(t.getEntityNo());
        g.setQuantity(1);
        g.setCurrency(t.getCurrency());
        g.setOperatorNo(operatorNo);
        g.setStatus(EntGrant.COMMITTED);
        g.setCommittedAt(now);
        return g;
    }

    /** 写一次发放：发放记录、每张券与它的流水、这个人的计数。返回第一张的券号 */
    private String give(EntGrant grant, EntTemplate t, String rule, PmtActivityBudget count, LocalDateTime now) {
        changed(grants.insert(grant));
        return units(grant, t, rule, count, now);
    }

    private String units(EntGrant grant, EntTemplate t, String rule, PmtActivityBudget count, LocalDateTime now) {
        String first = null;
        for (int unit = 1; unit <= grant.getQuantity(); unit++) {
            String no = instance(grant, t, rule, unit, now);
            first = first == null ? no : first;
        }
        if (count == null) {
            PmtActivityBudget row = PmtActivityBudget.forTemplateUser(t.getTemplateNo(), grant.getUserNo());
            row.setTenantNo(TENANT);
            row.setQuotaUsed(grant.getQuantity().longValue());
            changed(quotas.insert(row));
        } else {
            changed(quotas.addUsed(count.getId(), grant.getQuantity(), 0L));
        }
        return first;
    }

    private String instance(EntGrant grant, EntTemplate t, String rule, int unit, LocalDateTime now) {
        EntInstance i = new EntInstance();
        i.setTenantNo(TENANT);
        i.setInstanceNo(PmtCoupon.REDEEM_STORE_CODE.equals(t.getRedeemMode())
                ? EntInstance.STORE_CODE_PREFIX + storeCode() : BizKey.next(BizKey.PROMO_USER_COUPON));
        i.setTemplateVersionNo(t.getVersionNo());
        i.setGrantNo(grant.getGrantNo());
        i.setUnitIndex(unit);
        i.setUserNo(grant.getUserNo());
        i.setEntityNo(t.getEntityNo());
        i.setKind(t.getKind());
        i.setStatus(EntInstance.ACTIVE);
        i.setTotalUnits(t.getTotalUnits());
        i.setRemainingUnits(t.getTotalUnits());
        i.setReservedUnits(0);
        // 到期时刻发放时就定下：之后把模板的天数改短，已经发出的券不跟着变
        boolean relative = PmtCoupon.RELATIVE.equals(t.getValidityMode());
        i.setEffectiveFrom(relative ? now : t.getValidFrom());
        i.setEffectiveUntil(relative ? now.plusDays(t.getValidDays()) : t.getValidUntil());
        i.setActivationAt(now);
        i.setRuleSnapshot(rule);
        i.setAssetSeq(1L);
        changed(documentNumbers.bind(DocumentType.MARKETING_USER_COUPON, SYSTEM, "ent_instance", i,
                i.getInstanceNo(), instances::insert, EntInstance::setDocumentNo));

        changed(ledger.insert(entry(i, EntLedger.GRANT, grant.getGrantNo(), i.getTotalUnits(), now)));
        return i.getInstanceNo();
    }

    /** {@code i} 的次数、序号已经是记完之后的 */
    private static EntLedger entry(EntInstance i, String bizType, String bizNo, int units, LocalDateTime now) {
        EntLedger entry = new EntLedger();
        entry.setTenantNo(TENANT);
        entry.setEntryNo(BizKey.next(BizKey.PROMO_LEDGER));
        entry.setInstanceNo(i.getInstanceNo());
        entry.setAssetSeq(i.getAssetSeq());
        entry.setBizType(bizType);
        entry.setBizNo(bizNo);
        entry.setUnitsDelta(units);
        entry.setReservedDelta(0);
        entry.setAfterUnits(i.getRemainingUnits());
        entry.setAfterReserved(i.getReservedUnits());
        entry.setOccurredAt(now);
        return entry;
    }

    /** @param entityNo 给了就要求这张券是它的 */
    private EntTemplate require(String couponNo, String entityNo) {
        EntTemplate t = templates.current(TENANT, couponNo);
        if (t == null || entityNo != null && !entityNo.equals(t.getEntityNo())) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return t;
    }

    private String snapshot(EntTemplate t) {
        return json.writeValueAsString(CouponRule.of(t, scopes.selectList(Wrappers.<PmtActivityScope>lambdaQuery()
                .eq(PmtActivityScope::getTenantNo, TENANT)
                .eq(PmtActivityScope::getOwnerType, CouponTemplateServiceImpl.SCOPE_OWNER)
                .eq(PmtActivityScope::getOwnerNo, t.getTemplateNo())
                .eq(PmtActivityScope::getVersionNo, t.getVersionNo())
                .orderByAsc(PmtActivityScope::getSortNo, PmtActivityScope::getId))));
    }

    private static boolean issuable(EntTemplate t) {
        return EntTemplate.ACTIVE.equals(t.getStatus()) && !Integer.valueOf(1).equals(t.getIssuePaused())
                && t.getArchivedAt() == null;
    }

    private static boolean open(EntTemplate t, LocalDateTime now) {
        return PmtCoupon.RELATIVE.equals(t.getValidityMode())
                || !now.isBefore(t.getValidFrom()) && now.isBefore(t.getValidUntil());
    }

    private static long exposure(EntTemplate t) {
        return CouponSaveRules.maxPerCoupon(t.getBenefitMode(), t.getBenefitValue(), t.getBenefitCapAmount(), t.getTotalUnits());
    }

    private static long used(PmtActivityBudget count) {
        return count == null ? 0L : count.getQuotaUsed();
    }

    private static long left(PmtActivityBudget q) {
        return q.getQuotaLimit() == null ? Integer.MAX_VALUE
                : Math.max(0L, q.getQuotaLimit() - q.getQuotaUsed() - q.getQuotaHeld());
    }

    /** 到店核销码就是券号的后 8 位，核销时按券号直接查得到；撞上已有的就换一个 */
    private String storeCode() {
        while (true) {
            String code = RANDOM.ints(8, 0, CODE_ALPHABET.length())
                    .mapToObj(n -> String.valueOf(CODE_ALPHABET.charAt(n))).collect(Collectors.joining());
            if (instances.selectCount(Wrappers.<EntInstance>lambdaQuery().eq(EntInstance::getTenantNo, TENANT)
                    .eq(EntInstance::getInstanceNo, EntInstance.STORE_CODE_PREFIX + code)) == 0) {
                return code;
            }
        }
    }

    /** 32 位：线上单号列就这么宽。先按 JSON 拼，字段之间不会串 */
    private String digest(String... parts) {
        return ActivityCommandDeduplicator.hash(json.writeValueAsString(parts)).substring(0, 32);
    }

    private static void changed(int rows) {
        if (rows != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    /** 截到毫秒：与列精度一致，读回来不会差一截 */
    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}
