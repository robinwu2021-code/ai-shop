package ai.neargo.shop.portal.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.marketing.port.CouponPortImpl;
import ai.neargo.shop.paybridge.LegacyCouponWalletProjectionService;
import ai.neargo.shop.paybridge.impl.LegacyCouponRouteResolver;
import ai.neargo.shop.promotion.migration.LegacyCouponSourceFenceService;
import ai.neargo.shop.promotion.service.CouponAllocService;
import ai.neargo.shop.promotion.service.CouponUseService;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.entitlement.EntitlementOwnerRegistryPort.OwnerSystem;
import ai.neargo.shop.spi.entitlement.EntitlementOwnerRegistryPort.SourceSystem;
import ai.neargo.shop.spi.entitlement.LegacyCouponCheckoutSourcePort.MerchantGroup;
import ai.neargo.shop.spi.entitlement.LegacyCouponUsePort;
import ai.neargo.shop.spi.marketing.CouponPort;
import ai.neargo.shop.trade.service.LegacyCouponCheckoutJournal;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;


import java.util.List;


/**
 * 下单用券的入口：<b>按这张券在哪张表里分流，不按开关</b>。
 *
 * <p>商家券在会员营销库（{@code ent_instance}），一律先问它；只有它不认得的券才往下走旧券链。
 * 旧券链（平台券 {@code mkt_*}、早期商家券 {@code pmt_user_coupon} 与它们的迁移层）随
 * TDD-券迁移 P4、P5 退场，届时这个类只剩新的一条，由 {@link CouponUseService} 直接接手。
 *
 * <p>放在 app 层：它要同时认识两个域的实现，而域之间不许互相依赖（ArchitectureTest 守着）。
 */
@Primary
@Component
public class CouponPortRouter implements CouponPort {

    @Autowired private LegacyCouponCheckoutJournal checkoutJournal;
    @Autowired private ai.neargo.shop.trade.service.LegacyCouponHistoricalReturnService historicalReturns;
    @Autowired private LegacyCouponRouteResolver ownerRoutes;
    @Autowired private LegacyCouponUsePort legacyPay;
    @Autowired private LegacyCouponWalletProjectionService wallet;
    private final CouponPortImpl legacy;
    private final CouponAllocService promo;
    private final CouponUseService uses;

    public CouponPortRouter(CouponPortImpl legacy, CouponAllocService promo, CouponUseService uses) {
        this.legacy = legacy;
        this.promo = promo;
        this.uses = uses;
    }

    @Autowired private LegacyCouponSourceFenceService ordinaryFences;


    @Override
    public Allocation quoteOrdinary(
            String userNo, String userCouponNo, List<MerchantAmount> groups) {
        if (userCouponNo == null) {
            return Allocation.none();
        }
        if (uses.owns(userNo, userCouponNo)) {
            uses.requireOrdinary(userNo, userCouponNo);
            return uses.quote(userNo, userCouponNo, groups);
        }
        return DataScopeContext.executeWithoutScope(
                () -> {
                    var source = ordinaryFences.ordinarySource("MAIN", userNo, userCouponNo);
                    return source == SourceSystem.PMT
                            ? promo.quoteOrdinary(userNo, userCouponNo, groups)
                            : legacy.quoteOrdinary(userNo, userCouponNo, groups);
                });
    }

    @Override
    public void lockOrdinary(String userNo, String userCouponNo) {
        if (userCouponNo == null) {
            return;
        }
        if (uses.owns(userNo, userCouponNo)) {
            // 规则是发放时冻结的，算价之后不会变；占用在 markUsed 里锁着券行再判一次
            uses.requireOrdinary(userNo, userCouponNo);
            return;
        }
        DataScopeContext.executeWithoutScope(
                () -> {
                    var source = ordinaryFences.lockOrdinarySource("MAIN", userNo, userCouponNo);
                    if (source == SourceSystem.PMT) {
                        promo.lockOrdinary(userNo, userCouponNo);
                    } else {
                        legacy.lockOrdinary(userNo, userCouponNo);
                    }
                });
    }

    @Override
    public Allocation allocate(String userNo, String userCouponNo, List<MerchantAmount> groups) {
        if(userCouponNo==null || userCouponNo.isBlank()) return Allocation.none();
        if (uses.owns(userNo, userCouponNo)) return uses.quote(userNo, userCouponNo, groups);
        if(ownerRoutes!=null) {
            var ctx=new EntitlementContext("MAIN",SecurityUtils.currentUser().map(u->u.userNo()).orElse("CORE_QUOTE"),"LEGACY_QUOTE","0".repeat(64));
            LegacyCouponRouteResolver.Route route;
            try {route=ownerRoutes.resolve(ctx,userNo,userCouponNo);}
            catch(BizException failure) {
                if(failure.errorCode()==ErrorCode.NOT_FOUND) throw BizException.of(ErrorCode.COUPON_NOT_APPLICABLE);
                throw failure;
            }
            if(route.ownerSystem()==OwnerSystem.PAY) {
                if(route.entityNo()==null) throw BizException.of(ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);
                var amounts=groups.stream().map(g->{
                    String store=g.storeNo()==null || g.storeNo().isBlank()?null:g.storeNo();
                    return new MerchantGroup(store==null?g.merchantNo():store,g.merchantNo(),store,g.goodsAmount());
                }).toList();
                var estimate=legacyPay.estimate(ctx,new LegacyCouponUsePort.EstimateCommand(userNo,route.entityNo(),route.source(),
                        route.targetNo(),route.migrationBatchNo(),route.cutoverProofHash(),"CNY",amounts));
                return new Allocation(estimate.discountMinor(),true,estimate.allocations().stream()
                        .map(a->new MerchantDiscount(a.merchantNo(),a.discountMinor(),a.storeNo())).toList(),estimate.title());
            }
        }
        return promo.owns(userNo, userCouponNo)
                ? promo.allocate(userNo, userCouponNo, groups)
                : legacy.allocate(userNo, userCouponNo, groups);
    }

    @Override
    public void markUsed(String userNo, String userCouponNo, String orderNo,
                         Allocation allocation) {
        if (uses.owns(userNo, userCouponNo)) {
            uses.use(userNo, userCouponNo, orderNo, allocation);
        } else if (promo.owns(userNo, userCouponNo)) {
            promo.markUsed(userNo, userCouponNo, orderNo, allocation);
        } else {
            legacy.markUsed(userNo, userCouponNo, orderNo, allocation);
        }
    }

    @Override
    public void release(String orderNo) {
        if (uses.giveBack(orderNo)) return;
        if(checkoutJournal!=null && checkoutJournal.returnCancelledOrder(
                new EntitlementContext("MAIN",SecurityUtils.currentUser().map(u->u.userNo()).orElse("CORE_LIFECYCLE"),orderNo,"0".repeat(64)),orderNo)) return;
        if(historicalReturns!=null && historicalReturns.cancelled(
                new EntitlementContext("MAIN",SecurityUtils.currentUser().map(u->u.userNo()).orElse("CORE_LIFECYCLE"),orderNo,"0".repeat(64)),orderNo)) return;
        /*
         * 退券**两边都要跑**，不能像上面那样二选一：这里只有订单号，
         * 拿不到用户券号，无从判断这一单当时用的是哪一套。
         * 两边各自按 order_no 查，没有就是空转 —— 漏退一张券，
         * 用户会认为券被平台吞了，那是券功能第二大客诉。
         */
        legacy.release(orderNo);
        promo.release(orderNo);
    }

    /**
     * 去向（P3）。**路由必须转发** —— 接口上是默认实现，不转发就永远落到默认的 null，
     * 而那恰好是「没有券要说」，页面安安静静地什么都不显示。2026-09-21 第一版就漏在这里。
     */
    @Override
    public String returnedTitleOf(String orderNo) {
        String title = uses.returnedTitle(orderNo);
        if (title != null) return title;
        String migrated=checkoutJournal==null?null:checkoutJournal.originalTitle("MAIN",orderNo,true);
        if(migrated!=null) return migrated;
        String historical=historicalReturns==null?null:historicalReturns.returnedTitle("MAIN",orderNo);
        if(historical!=null) return historical;
        String t = legacy.returnedTitleOf(orderNo);
        return t != null ? t : promo.returnedTitleOf(orderNo);
    }

    /** 同上：不转发就永远是 null（P2c · B 端售后单「会退回哪张券」） */
    @Override
    public String usedTitleOf(String orderNo) {
        String title = uses.usedTitle(orderNo);
        if (title != null) return title;
        String migrated=checkoutJournal==null?null:checkoutJournal.originalTitle("MAIN",orderNo,false);
        if(migrated!=null) return migrated;
        String t = legacy.usedTitleOf(orderNo);
        return t != null ? t : promo.usedTitleOf(orderNo);
    }

    /** 新旧各自的可用券合在一起（枚举最省组合用） */
    @Override
    public List<String> heldUsable(String userNo) {
        List<String> all = new java.util.ArrayList<>(legacy.heldUsable(userNo));
        all.addAll(promo.heldUsable(userNo));
        List<String> usable = new java.util.ArrayList<>(uses.usable(userNo));
        usable.addAll(wallet==null?all:wallet.usable(userNo,all));
        return usable;
    }
}
