package ai.neargo.shop.promotion.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.promotion.CouponCalculation;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.entity.EntLedger;
import ai.neargo.shop.promotion.entity.EntTemplate;
import ai.neargo.shop.promotion.entity.EntUsage;
import ai.neargo.shop.promotion.entity.EntUseIntent;
import ai.neargo.shop.promotion.entity.PmtActivity;
import ai.neargo.shop.promotion.entity.PmtCoupon;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.mapper.EntLedgerMapper;
import ai.neargo.shop.promotion.mapper.EntUsageMapper;
import ai.neargo.shop.promotion.mapper.EntUseIntentMapper;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import ai.neargo.shop.promotion.service.CouponRedeemService;
import ai.neargo.shop.promotion.service.CouponUseService;
import ai.neargo.shop.spi.marketing.ActivityOrderFactsPort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 用券与到店核销（TDD-券迁移 P3）。每一步都先锁券那一行，次数、流水、意图状态在同一个会员营销事务里变。
 *
 * <p>商家暂停或结束一张券只影响发放：已经发到顾客手里的照样能用。
 */
@Service
public class CouponUseServiceImpl implements CouponUseService, CouponRedeemService {

    private static final Logger log = LoggerFactory.getLogger(CouponUseServiceImpl.class);
    private static final String TENANT = "MAIN";
    private static final int HOLD_MINUTES = 30;
    /** 收银台手抖连点：3 秒内再核一次，返回上一次的结果。报错的话店员会以为没成功，再按一次 */
    private static final int REPEAT_SECONDS = 3;
    private static final String STORE_MISMATCH = "STORE_MISMATCH";

    private final EntInstanceMapper instances;
    private final EntUseIntentMapper intents;
    private final EntUsageMapper usages;
    private final EntLedgerMapper ledger;
    private final ActivityOrderFactsPort orders;
    private final PersonPort people;
    private final StoreOwnershipWritePort ownership;
    private final ObjectMapper json;
    private final MarketingCurrency currencies;
    private final TransactionTemplate memberTx;
    private final TransactionTemplate ownTx;
    /** 扣次用：锁住卡之后再读使用意图，要读得到别人刚提交的那一次 */
    private final TransactionTemplate redeemTx;

    public CouponUseServiceImpl(EntInstanceMapper instances, EntUseIntentMapper intents, EntUsageMapper usages,
            EntLedgerMapper ledger, ActivityOrderFactsPort orders, PersonPort people, StoreOwnershipWritePort ownership,
            ObjectMapper json, MarketingCurrency currencies,
            @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx) {
        this.instances = instances;
        this.intents = intents;
        this.usages = usages;
        this.ledger = ledger;
        this.orders = orders;
        this.people = people;
        this.ownership = ownership;
        this.json = json;
        this.currencies = currencies;
        this.memberTx = new TransactionTemplate(memberTx);
        this.ownTx = new TransactionTemplate(memberTx);
        this.ownTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.redeemTx = new TransactionTemplate(memberTx);
        this.redeemTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    // ---- 算价 ----

    @Override
    public CouponPort.Allocation quote(String userNo, String userCouponNo, List<CouponPort.MerchantAmount> groups) {
        EntInstance i = find(userNo, userCouponNo);
        CouponRule r = payable(i);
        // 平台券对所有商家的商品都能用。商家券只按本店的商品算门槛，也只减本店的钱；指定门店的券再收窄到那几家店出货的部分
        List<CouponPort.MerchantAmount> mine = groups.stream()
                .filter(g -> PmtActivity.PLATFORM_ENTITY.equals(i.getEntityNo()) || i.getEntityNo().equals(g.merchantNo()))
                .filter(g -> !PmtCoupon.SCOPE_STORE.equals(r.scopeType()) || r.scopeRefs().contains(g.storeNo()))
                .toList();
        long base = mine.stream().mapToLong(CouponPort.MerchantAmount::goodsAmount).sum();
        if (mine.isEmpty() || r.minAmountMinor() != null && base < r.minAmountMinor()) {
            throw notApplicable();
        }
        long total = CouponCalculation.discount(r.benefitMode(), r.benefitValue(), r.benefitCapMinor(), base);
        if (total <= 0) {
            return CouponPort.Allocation.none();
        }
        List<Long> amounts = CouponCalculation.allocate(total,
                mine.stream().map(CouponPort.MerchantAmount::goodsAmount).toList());
        List<CouponPort.MerchantDiscount> shares = new ArrayList<>();
        for (int n = 0; n < mine.size(); n++) {
            shares.add(new CouponPort.MerchantDiscount(mine.get(n).merchantNo(), amounts.get(n), mine.get(n).storeNo()));
        }
        return new CouponPort.Allocation(total, PmtCoupon.BY_MERCHANT.equals(r.funder()), shares, r.title());
    }

    @Override
    public List<String> usable(String userNo) {
        LocalDateTime now = now();
        return DataScopeContext.executeWithoutScope(() -> instances.selectList(Wrappers.<EntInstance>lambdaQuery()
                        .eq(EntInstance::getTenantNo, TENANT).eq(EntInstance::getUserNo, userNo)
                        .eq(EntInstance::getKind, EntTemplate.ORDER_COUPON)
                        .eq(EntInstance::getStatus, EntInstance.ACTIVE)))
                .stream().filter(i -> i.usableAt(now) && rule(i).payable()).map(EntInstance::getInstanceNo).toList();
    }

    // ---- 占用、用掉、放开、退回 ----

    @Override
    public void use(String userNo, String userCouponNo, String orderNo, CouponPort.Allocation allocation) {
        String operation = BizKey.next(BizKey.PROMO_USE);
        run(memberTx, () -> {
            EntInstance i = lock(userCouponNo);
            payable(i != null && userNo.equals(i.getUserNo()) ? i : null);
            LocalDateTime now = now();
            EntUseIntent intent = new EntUseIntent();
            intent.setTenantNo(TENANT);
            intent.setOperationNo(operation);
            intent.setIntentType(EntUseIntent.USE);
            intent.setSourceType(EntUseIntent.ORDER);
            intent.setSourceNo(orderNo);
            intent.setUserNo(userNo);
            intent.setEntityNo(i.getEntityNo());
            intent.setAssetKind(i.getKind());
            intent.setInstanceNo(userCouponNo);
            intent.setPeriodKey("NONE");
            intent.setUnits(1);
            intent.setCurrency(currency(i, rule(i)));
            intent.setDiscountMinor(allocation.totalDiscount());
            intent.setReversedUnits(0);
            intent.setReversedDiscountMinor(0L);
            intent.setStatus(EntUseIntent.HELD);
            intent.setExpiresAt(now.plusMinutes(HOLD_MINUTES));
            changed(intents.insert(intent));
            move(i, 0, 1, EntLedger.HOLD, operation, orderNo, i.getUsedAt());
            return null;
        });
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            run(memberTx, () -> settle(operation));
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                try {
                    run(ownTx, () -> status == STATUS_COMMITTED ? settle(operation) : release(operation));
                } catch (RuntimeException deferred) {
                    // 订单的结局已定，这里失败不能再影响它；占用留着，由恢复任务按订单事实收尾
                    log.warn("[券] 占用收尾延后 operation={}", operation, deferred);
                }
            }
        });
    }

    /** 订单成了：占用变用掉 */
    private boolean settle(String operation) {
        EntUseIntent intent = intent(operation);
        if (intent == null) {
            return false;
        }
        EntInstance i = lock(intent.getInstanceNo());
        LocalDateTime now = now();
        String usageNo = BizKey.next(BizKey.PROMO_USAGE);
        if (intents.update(Wrappers.<EntUseIntent>lambdaUpdate().eq(EntUseIntent::getId, intent.getId())
                .eq(EntUseIntent::getStatus, EntUseIntent.HELD).set(EntUseIntent::getStatus, EntUseIntent.COMMITTED)
                .set(EntUseIntent::getCommittedAt, now).set(EntUseIntent::getUsageNo, usageNo)) == 0) {
            return false;
        }
        EntUsage usage = usage(usageNo, i, now);
        usage.setOperationNo(operation);
        usage.setAmountMinor(intent.getDiscountMinor());
        usage.setSourceOrderNo(intent.getSourceNo());
        changed(usages.insert(usage));
        move(i, -1, -1, EntLedger.USE, operation, i.getOrderNo(), now);
        return true;
    }

    /** 订单没成：放开占用 */
    private boolean release(String operation) {
        EntUseIntent intent = intent(operation);
        if (intent == null) {
            return false;
        }
        EntInstance i = lock(intent.getInstanceNo());
        if (intents.update(Wrappers.<EntUseIntent>lambdaUpdate().eq(EntUseIntent::getId, intent.getId())
                .eq(EntUseIntent::getStatus, EntUseIntent.HELD).set(EntUseIntent::getStatus, EntUseIntent.RELEASED)) == 0) {
            return false;
        }
        move(i, 0, -1, EntLedger.RELEASE, operation, orderLeft(i, intent), i.getUsedAt());
        return true;
    }

    /** 已经用掉的退回：次数加回来，原使用记录标已回补，另记一行退回 */
    private void reverse(String operation, String operatorNo) {
        EntUseIntent intent = intent(operation);
        EntInstance i = lock(intent.getInstanceNo());
        LocalDateTime now = now();
        if (intents.update(Wrappers.<EntUseIntent>lambdaUpdate().eq(EntUseIntent::getId, intent.getId())
                .eq(EntUseIntent::getStatus, EntUseIntent.COMMITTED).eq(EntUseIntent::getReversedUnits, 0)
                .set(EntUseIntent::getReversedUnits, intent.getUnits())
                .set(EntUseIntent::getReversedDiscountMinor, intent.getDiscountMinor())) == 0) {
            return;
        }
        EntUsage original = usages.selectOne(Wrappers.<EntUsage>lambdaQuery().eq(EntUsage::getTenantNo, TENANT)
                .eq(EntUsage::getEntityNo, intent.getEntityNo()).eq(EntUsage::getUsageNo, intent.getUsageNo()));
        changed(usages.update(Wrappers.<EntUsage>lambdaUpdate().eq(EntUsage::getId, original.getId())
                .set(EntUsage::getStatus, EntUsage.REVERTED).set(EntUsage::getRevertedAt, now)));
        EntUsage back = usage(BizKey.next(BizKey.PROMO_USAGE), i, now);
        back.setUsageType(EntUsage.REVERSAL);
        back.setOperationNo(intent.getOperationNo());
        back.setOriginUsageNo(intent.getUsageNo());
        back.setAmountMinor(intent.getDiscountMinor());
        back.setSourceOrderNo(original.getSourceOrderNo());
        back.setUnits(intent.getUnits());
        back.setStoreNo(original.getStoreNo());
        back.setOperatorNo(operatorNo);
        changed(usages.insert(back));
        move(i, intent.getUnits(), 0, EntLedger.REVERSE, intent.getOperationNo(), orderLeft(i, intent), null);
    }

    @Override
    public boolean giveBack(String orderNo) {
        return run(memberTx, () -> {
            List<EntUseIntent> rows = ofOrder(orderNo);
            for (EntUseIntent intent : rows) {
                // 先按占用放开；不是占用中，就是已用掉，走退回。两步都带状态条件，重复取消只生效一次
                if (!release(intent.getOperationNo())) {
                    reverse(intent.getOperationNo(), null);
                }
            }
            return !rows.isEmpty();
        });
    }

    @Override
    public int recoverPending(int limit) {
        List<EntUseIntent> stuck = DataScopeContext.executeWithoutScope(() -> intents.selectList(
                Wrappers.<EntUseIntent>lambdaQuery().eq(EntUseIntent::getTenantNo, TENANT)
                        .eq(EntUseIntent::getStatus, EntUseIntent.HELD).eq(EntUseIntent::getSourceType, EntUseIntent.ORDER)
                        .lt(EntUseIntent::getExpiresAt, now()).orderByAsc(EntUseIntent::getExpiresAt).last("LIMIT " + limit)));
        int settled = 0;
        for (EntUseIntent intent : stuck) {
            try {
                boolean placed = orders.placed(TENANT, intent.getSourceNo());
                run(ownTx, () -> placed ? settle(intent.getOperationNo()) : release(intent.getOperationNo()));
                settled++;
            } catch (RuntimeException failed) {
                log.warn("[券] 占用恢复失败，5 分钟后再试 operation={}", intent.getOperationNo(), failed);
                run(ownTx, () -> intents.update(Wrappers.<EntUseIntent>lambdaUpdate().eq(EntUseIntent::getId, intent.getId())
                        .set(EntUseIntent::getExpiresAt, now().plusMinutes(5))));
            }
        }
        return settled;
    }

    // ---- 订单侧问这一单用了哪张券 ----

    @Override
    public CouponPort.UsedCoupon used(String orderNo) {
        CouponRule rule = ruleOf(orderNo, intent -> EntUseIntent.HELD.equals(intent.getStatus())
                || EntUseIntent.COMMITTED.equals(intent.getStatus()) && intent.getReversedUnits() == 0);
        return rule == null ? null : new CouponPort.UsedCoupon(rule.title(), rule.funder());
    }

    @Override
    public String returnedTitle(String orderNo) {
        CouponRule rule = ruleOf(orderNo, intent -> intent.getReversedUnits() > 0 && EntInstance.ACTIVE.equals(find(
                intent.getUserNo(), intent.getInstanceNo()).getStatus()));
        return rule == null ? null : rule.title();
    }

    private CouponRule ruleOf(String orderNo, Function<EntUseIntent, Boolean> when) {
        if (orderNo == null) {
            return null;
        }
        return DataScopeContext.executeWithoutScope(() -> ofOrder(orderNo)).stream()
                .filter(intent -> !EntTemplate.PAID_CARD.equals(intent.getAssetKind())).filter(when::apply).findFirst()
                .map(intent -> rule(find(intent.getUserNo(), intent.getInstanceNo()))).orElse(null);
    }

    // ---- 到店核销 ----

    @Override
    public RedeemView peek(String entityNo, String code, String storeNo) {
        EntInstance i = DataScopeContext.executeWithoutScope(() -> byCode(entityNo, code));
        CouponRule r = rule(i);
        String reason = whyNot(i, r, now(), 1, storeNo);
        var owner = people.findByUser(i.getUserNo());
        return new RedeemView(i.getInstanceNo(), r.templateNo(), r.title(), CouponWalletServiceImpl.benefitText(r),
                owner.map(PersonPort.PersonView::phoneTail).orElse(null),
                owner.map(PersonPort.PersonView::phoneMasked).orElse(null),
                i.getEffectiveUntil().toInstant(ZoneOffset.UTC).toEpochMilli(), i.getTotalUnits(),
                i.getTotalUnits() - i.getRemainingUnits(), i.getRemainingUnits(), reason == null, reason,
                i.getKind(), r.goodsNos());
    }

    @Override
    @Transactional
    public RedeemResult redeem(RedeemCommand c) {
        ownership.lockAndCheck(TENANT, c.entityNo(), c.storeNo());
        return run(redeemTx, () -> {
            EntInstance found = c.cardNo() == null ? byCode(c.entityNo(), c.code()) : byCard(c.entityNo(), c.cardNo());
            return redeem(lock(found.getInstanceNo()), c);
        });
    }

    /** {@code i} 已锁住 */
    private RedeemResult redeem(EntInstance i, RedeemCommand c) {
        LocalDateTime now = now();
        String operation = BizKey.next(BizKey.PROMO_USE);
        if (c.requestKey() != null) {
            // 使用意图号由请求键算出：同一个键第二次来，查得到就是扣过了
            operation = BizKey.PROMO_USE + ActivityCommandDeduplicator.hash(
                    json.writeValueAsString(List.of(i.getInstanceNo(), c.requestKey()))).substring(0, 29);
            EntUseIntent done = intents.selectOne(Wrappers.<EntUseIntent>lambdaQuery()
                    .eq(EntUseIntent::getTenantNo, TENANT).eq(EntUseIntent::getOperationNo, operation));
            if (done != null) {
                return result(i, true, done.getUsageNo());
            }
        } else if (i.getUsedAt() != null && i.getUsedAt().isAfter(now.minusSeconds(REPEAT_SECONDS))) {
            return result(i, true, null);
        }
        CouponRule r = rule(i);
        requireUsable(i, r, c, now);
        EntUsage usage = usage(BizKey.next(BizKey.PROMO_USAGE), i, now);
        usage.setOperationNo(operation);
        usage.setUnits(c.units());
        // 兑换的不是钱，金额记 0
        usage.setAmountMinor(0L);
        usage.setStoreNo(c.storeNo());
        usage.setOperatorNo(c.operatorNo());
        usage.setSourceOrderNo(EntUseIntent.ORDER.equals(c.sourceType()) ? c.sourceNo() : null);
        changed(usages.insert(usage));
        changed(intents.insert(redeemed(i, c, usage)));
        move(i, -c.units(), 0, EntLedger.USE, operation, null, now);
        return result(i, false, usage.getUsageNo());
    }

    private EntUseIntent redeemed(EntInstance i, RedeemCommand c, EntUsage usage) {
        EntUseIntent intent = new EntUseIntent();
        intent.setTenantNo(TENANT);
        intent.setOperationNo(usage.getOperationNo());
        intent.setIntentType(EntUseIntent.USE);
        intent.setSourceType(c.sourceType());
        intent.setSourceNo(c.sourceNo() == null ? usage.getUsageNo() : c.sourceNo());
        intent.setUserNo(i.getUserNo());
        intent.setEntityNo(i.getEntityNo());
        intent.setStoreNo(c.storeNo());
        intent.setAssetKind(i.getKind());
        intent.setInstanceNo(i.getInstanceNo());
        intent.setPeriodKey("NONE");
        intent.setUnits(c.units());
        intent.setCurrency(usage.getCurrency());
        intent.setDiscountMinor(0L);
        intent.setReversedUnits(0);
        intent.setReversedDiscountMinor(0L);
        intent.setCommandSnapshot(c.goodsNo() == null ? null : json.writeValueAsString(Map.of("goodsNo", c.goodsNo())));
        intent.setStatus(EntUseIntent.COMMITTED);
        intent.setCommittedAt(usage.getOccurredAt());
        intent.setUsageNo(usage.getUsageNo());
        return intent;
    }

    @Override
    public RedeemResult cancel(String entityNo, String storeNo, String usageNo, String operatorNo) {
        return run(redeemTx, () -> {
            EntUsage usage = usages.selectOne(Wrappers.<EntUsage>lambdaQuery().eq(EntUsage::getTenantNo, TENANT)
                    .eq(EntUsage::getEntityNo, entityNo).eq(EntUsage::getStoreNo, storeNo)
                    .eq(EntUsage::getUsageNo, usageNo).eq(EntUsage::getUsageType, EntUsage.USE)
                    .eq(EntUsage::getAssetKind, EntTemplate.PAID_CARD));
            if (usage == null) {
                throw BizException.of(ErrorCode.NOT_FOUND);
            }
            boolean repeated = EntUsage.REVERTED.equals(usage.getStatus());
            reverse(usage.getOperationNo(), operatorNo);
            return result(byCard(entityNo, usage.getInstanceNo()), repeated, usageNo);
        });
    }

    @Override
    public boolean giveBack(String entityNo, String sourceType, String sourceNo) {
        return run(redeemTx, () -> {
            List<EntUseIntent> rows = intents.selectList(Wrappers.<EntUseIntent>lambdaQuery()
                    .eq(EntUseIntent::getTenantNo, TENANT).eq(EntUseIntent::getEntityNo, entityNo)
                    .eq(EntUseIntent::getSourceType, sourceType).eq(EntUseIntent::getSourceNo, sourceNo)
                    .eq(EntUseIntent::getAssetKind, EntTemplate.PAID_CARD).orderByAsc(EntUseIntent::getInstanceNo));
            rows.forEach(intent -> reverse(intent.getOperationNo(), null));
            return !rows.isEmpty();
        });
    }

    @Override
    public List<HeldCard> cards(String entityNo, String storeNo, String userNo, String goodsNo) {
        LocalDateTime now = now();
        return DataScopeContext.executeWithoutScope(() -> instances.selectList(Wrappers.<EntInstance>lambdaQuery()
                        .eq(EntInstance::getTenantNo, TENANT).eq(EntInstance::getUserNo, userNo)
                        .eq(EntInstance::getEntityNo, entityNo).eq(EntInstance::getKind, EntTemplate.PAID_CARD)
                        .eq(EntInstance::getStatus, EntInstance.ACTIVE)
                        .orderByAsc(EntInstance::getEffectiveUntil).orderByAsc(EntInstance::getId)))
                .stream().map(i -> new Held(i, rule(i)))
                .filter(h -> whyNot(h.card(), h.rule(), now, 1, storeNo) == null
                        && (goodsNo == null || h.rule().goodsNos().isEmpty() || h.rule().goodsNos().contains(goodsNo)))
                .map(h -> new HeldCard(h.card().getInstanceNo(), h.rule().title(), h.card().getTotalUnits(),
                        h.card().getRemainingUnits() - h.card().getReservedUnits(),
                        h.card().getEffectiveUntil().toInstant(ZoneOffset.UTC).toEpochMilli(), h.rule().goodsNos()))
                .toList();
    }

    private record Held(EntInstance card, CouponRule rule) {
    }

    private static RedeemResult result(EntInstance i, boolean repeated, String usageNo) {
        return new RedeemResult(i.getInstanceNo(), i.getTotalUnits() - i.getRemainingUnits(), i.getRemainingUnits(),
                i.getRemainingUnits() == 0, repeated, usageNo);
    }

    private static void requireUsable(EntInstance i, CouponRule r, RedeemCommand c, LocalDateTime now) {
        String reason = whyNot(i, r, now, c.units(), c.storeNo());
        if (reason != null) {
            throw STORE_MISMATCH.equals(reason) ? BizException.of(ErrorCode.COUPON_STORE_MISMATCH) : notApplicable();
        }
        List<String> goods = r.goodsNos();
        // 限了不止一种商品又没说用在哪个上，事后对不清，也按不符处理
        if (!goods.isEmpty() && (c.goodsNo() == null ? goods.size() > 1 : !goods.contains(c.goodsNo()))) {
            throw BizException.of(ErrorCode.TIMES_CARD_GOODS_MISMATCH);
        }
    }

    /** 行业按卡号扣，只收次卡：兑换券要顾客当面出示码 */
    private EntInstance byCard(String entityNo, String cardNo) {
        EntInstance i = instances.selectOne(Wrappers.<EntInstance>lambdaQuery().eq(EntInstance::getTenantNo, TENANT)
                .eq(EntInstance::getInstanceNo, cardNo).eq(EntInstance::getEntityNo, entityNo)
                .eq(EntInstance::getKind, EntTemplate.PAID_CARD));
        if (i == null) {
            throw BizException.of(ErrorCode.NOT_FOUND);
        }
        return i;
    }

    /** 核销码就是券号去掉前缀；必须带主体查，否则 A 店能核 B 店的券 */
    private EntInstance byCode(String entityNo, String code) {
        EntInstance i = instances.selectOne(Wrappers.<EntInstance>lambdaQuery().eq(EntInstance::getTenantNo, TENANT)
                .eq(EntInstance::getInstanceNo, EntInstance.STORE_CODE_PREFIX + code.trim().toUpperCase())
                .eq(EntInstance::getEntityNo, entityNo));
        if (i == null) {
            throw BizException.of(ErrorCode.COUPON_CODE_NOT_FOUND);
        }
        return i;
    }

    /** 店员看到的不能核销的原因；能核销返回空 */
    private static String whyNot(EntInstance i, CouponRule r, LocalDateTime now, int units, String storeNo) {
        if (EntInstance.REVOKED.equals(i.getStatus())) return "REVOKED";
        if (i.getRemainingUnits() <= 0) return "USED_UP";
        if (!now.isBefore(i.getEffectiveUntil())) return "EXPIRED";
        if (!i.usableAt(now)) return "COUPON_INACTIVE";
        if (i.getRemainingUnits() - i.getReservedUnits() < units) return "NOT_ENOUGH";
        return storeNo == null || r.storeNos().isEmpty() || r.storeNos().contains(storeNo) ? null : STORE_MISMATCH;
    }

    // ---- 公共 ----

    /** 改次数并记一笔流水。{@code i} 已锁住，改完字段也跟着变 */
    private void move(EntInstance i, int units, int reserved, String bizType, String bizNo, String orderNo, LocalDateTime usedAt) {
        i.setRemainingUnits(i.getRemainingUnits() + units);
        i.setReservedUnits(i.getReservedUnits() + reserved);
        i.setAssetSeq(i.getAssetSeq() + 1);
        i.setStatus(i.getRemainingUnits() == 0 ? EntInstance.EXHAUSTED
                : EntInstance.EXHAUSTED.equals(i.getStatus()) ? EntInstance.ACTIVE : i.getStatus());
        changed(instances.update(Wrappers.<EntInstance>lambdaUpdate().eq(EntInstance::getId, i.getId())
                .set(EntInstance::getRemainingUnits, i.getRemainingUnits())
                .set(EntInstance::getReservedUnits, i.getReservedUnits())
                .set(EntInstance::getAssetSeq, i.getAssetSeq())
                .set(EntInstance::getStatus, i.getStatus())
                .set(EntInstance::getOrderNo, orderNo)
                .set(EntInstance::getUsedAt, usedAt)));
        EntLedger entry = new EntLedger();
        entry.setTenantNo(TENANT);
        entry.setEntryNo(BizKey.next(BizKey.PROMO_LEDGER));
        entry.setInstanceNo(i.getInstanceNo());
        entry.setAssetSeq(i.getAssetSeq());
        entry.setBizType(bizType);
        entry.setBizNo(bizNo);
        entry.setUnitsDelta(units);
        entry.setReservedDelta(reserved);
        entry.setAfterUnits(i.getRemainingUnits());
        entry.setAfterReserved(i.getReservedUnits());
        entry.setOccurredAt(now());
        changed(ledger.insert(entry));
    }

    /** 多次卡可能已经被别的单用着：券上的订单号只在还指着这一单时清掉 */
    private static String orderLeft(EntInstance i, EntUseIntent intent) {
        return intent.getSourceNo().equals(i.getOrderNo()) ? null : i.getOrderNo();
    }

    private EntUsage usage(String usageNo, EntInstance i, LocalDateTime now) {
        CouponRule r = rule(i);
        EntUsage u = new EntUsage();
        u.setTenantNo(TENANT);
        u.setUsageNo(usageNo);
        u.setUsageType(EntUsage.USE);
        u.setPromoType(EntUsage.ENTITLEMENT);
        u.setInstanceNo(i.getInstanceNo());
        u.setUserNo(i.getUserNo());
        u.setEntityNo(i.getEntityNo());
        u.setAssetKind(i.getKind());
        u.setTitle(r.title());
        u.setRedeemMode(r.redeemMode());
        u.setUnits(1);
        u.setCurrency(currency(i, r));
        u.setFunder(r.funder());
        u.setStatus(EntUsage.COMMITTED);
        u.setOccurredAt(now);
        u.setProtocol(EntUsage.STANDARD);
        return u;
    }

    /** 这张券此刻能不能抵扣；到店券不参与下单算价，否则一张券会被用两次 */
    private CouponRule payable(EntInstance i) {
        if (i == null || !i.usableAt(now())) {
            throw notApplicable();
        }
        CouponRule r = rule(i);
        if (!r.payable()) {
            throw notApplicable();
        }
        return r;
    }

    private CouponRule rule(EntInstance i) {
        return json.readValue(i.getRuleSnapshot(), CouponRule.class);
    }

    private String currency(EntInstance i, CouponRule r) {
        return r.currency() != null ? r.currency() : currencies.of(i.getEntityNo());
    }

    private EntInstance find(String userNo, String userCouponNo) {
        return DataScopeContext.executeWithoutScope(() -> instances.selectOne(Wrappers.<EntInstance>lambdaQuery()
                .eq(EntInstance::getTenantNo, TENANT).eq(EntInstance::getInstanceNo, userCouponNo)
                .eq(EntInstance::getUserNo, userNo)));
    }

    private EntInstance lock(String instanceNo) {
        return instances.selectOne(Wrappers.<EntInstance>lambdaQuery().eq(EntInstance::getTenantNo, TENANT)
                .eq(EntInstance::getInstanceNo, instanceNo).last("FOR UPDATE"));
    }

    /** 锁住这一次用券再读：退回要用到收尾时才写的使用记录号，读旧快照会漏。按主键锁，不扫别人的行 */
    private EntUseIntent intent(String operation) {
        EntUseIntent found = intents.selectOne(Wrappers.<EntUseIntent>lambdaQuery().eq(EntUseIntent::getTenantNo, TENANT)
                .eq(EntUseIntent::getOperationNo, operation));
        return found == null ? null : intents.selectOne(Wrappers.<EntUseIntent>lambdaQuery()
                .eq(EntUseIntent::getId, found.getId()).last("FOR UPDATE"));
    }

    private List<EntUseIntent> ofOrder(String orderNo) {
        return intents.selectList(Wrappers.<EntUseIntent>lambdaQuery().eq(EntUseIntent::getTenantNo, TENANT)
                .eq(EntUseIntent::getSourceType, EntUseIntent.ORDER).eq(EntUseIntent::getSourceNo, orderNo)
                .orderByAsc(EntUseIntent::getInstanceNo));
    }

    private static <T> T run(TransactionTemplate tx, Supplier<T> work) {
        return DataScopeContext.executeWithoutScope(() -> tx.execute(status -> work.get()));
    }

    private static void changed(int rows) {
        if (rows != 1) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }

    private static BizException notApplicable() {
        return BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MILLIS);
    }
}
