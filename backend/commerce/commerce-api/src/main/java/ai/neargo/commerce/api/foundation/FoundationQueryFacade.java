package ai.neargo.commerce.api.foundation;

import ai.neargo.commerce.api.common.*;

import java.util.List;

/** Merchant read contract. Times are UTC epoch milliseconds. A null interval end is permanent. */
public interface FoundationQueryFacade {
    List<BusinessType> businessTypes(ActorContext actor);

    PlanCatalog plans(ActorContext actor, String typeCode);

    StoreContext store(ActorContext actor, StoreRef store);

    Subscription subscription(ActorContext actor, StoreRef store);

    Entitlements entitlements(ActorContext actor, StoreRef store);

    record BusinessType(String businessTypeCode, String displayName, long catalogVersion) {}

    record PlanCatalog(
            String businessTypeCode, Long catalogVersion, String status, List<PlanCard> plans) {}

    record PlanCard(
            String planNo,
            String planVersionNo,
            PlanTier tier,
            String displayName,
            String summary,
            List<String> entitlementCodes,
            String saleStatus,
            List<PriceOption> priceOptions,
            String priceStatus,
            boolean purchaseAvailable) {}

    record PriceOption(
            String skuNo,
            String skuVersionNo,
            String title,
            Money price,
            Money listPrice,
            int periodDays,
            int unitCount,
            boolean gift,
            boolean purchaseAvailable) {
        public PriceOption(String skuNo, String skuVersionNo, String title, Money price, Money listPrice,
                int periodDays, int unitCount, boolean gift) {
            this(skuNo, skuVersionNo, title, price, listPrice, periodDays, unitCount, gift, false);
        }
    }

    record StoreContext(
            String storeNo,
            String entityNo,
            CommerceModel commerceModel,
            String businessTypeCode,
            String storeStatus,
            String entityStatus,
            boolean owner,
            List<String> roles,
            boolean canProcure,
            long serverNow,
            Long entitlementVersion,
            Long nextBoundaryAt,
            Subscription subscription,
            Entitlements entitlements) {}

    record Source(
            String sourceNo,
            String sourceType,
            String planNo,
            String planVersionNo,
            String tier,
            String displayName,
            boolean gift,
            Long planStartsAt,
            Long planEndsAt,
            Long grantedDurationMs,
            List<String> entitlementCodes,
            String lifecycle,
            long revokedDurationMs) {
        public Source(
                String sourceNo,
                String sourceType,
                String planNo,
                String planVersionNo,
                String tier,
                String displayName,
                boolean gift,
                Long planStartsAt,
                Long planEndsAt,
                Long grantedDurationMs,
                List<String> entitlementCodes) {
            this(
                    sourceNo,
                    sourceType,
                    planNo,
                    planVersionNo,
                    tier,
                    displayName,
                    gift,
                    planStartsAt,
                    planEndsAt,
                    grantedDurationMs,
                    entitlementCodes,
                    "NORMAL",
                    0);
        }
    }

    /**
     * {@code status}/{@code planConfirmed}/{@code tier}/{@code periodEnd}: plan-selection view (TW P0
     * K5). A store still in SETUP has not confirmed a plan: {@code PLAN_REQUIRED}, or {@code
     * PENDING_PAYMENT} while one of its plan orders awaits payment. Every opened store is {@code
     * ACTIVE} with {@code planConfirmed=true}; {@code periodEnd} is the current fixed plan's end
     * (epoch ms), null on the permanent FREE source.
     */
    record Subscription(
            String storeNo,
            CommerceModel commerceModel,
            Long entitlementVersion,
            Source free,
            Source currentPlan,
            List<Source> sources,
            long serverNow,
            Long nextBoundaryAt,
            boolean purchaseAvailable,
            String nextAction,
            String status,
            boolean planConfirmed,
            String tier,
            Long periodEnd) {
        public static final String PLAN_REQUIRED = "PLAN_REQUIRED";
        public static final String PENDING_PAYMENT = "PENDING_PAYMENT";
        public static final String ACTIVE = "ACTIVE";

        /** An opened store: the plan view follows the current source. */
        public Subscription(
                String storeNo,
                CommerceModel commerceModel,
                Long entitlementVersion,
                Source free,
                Source currentPlan,
                List<Source> sources,
                long serverNow,
                Long nextBoundaryAt,
                boolean purchaseAvailable,
                String nextAction) {
            this(storeNo, commerceModel, entitlementVersion, free, currentPlan, sources, serverNow,
                    nextBoundaryAt, purchaseAvailable, nextAction, ACTIVE, true,
                    currentPlan == null ? null : currentPlan.tier(),
                    currentPlan == null || currentPlan == free ? null : currentPlan.planEndsAt());
        }

        /** Same subscription with the store's plan-selection state. */
        public Subscription withPlanState(String status, boolean planConfirmed) {
            return new Subscription(storeNo, commerceModel, entitlementVersion, free, currentPlan,
                    sources, serverNow, nextBoundaryAt, purchaseAvailable, nextAction, status,
                    planConfirmed, tier, periodEnd);
        }
    }

    record Interval(long startsAt, Long endsAt) {}

    record Slice(String sourceNo, long startsAt, Long endsAt) {}

    record Right(
            String entitlementCode,
            String endCode,
            String commercialStatus,
            Interval current,
            List<Interval> future,
            List<Slice> slices,
            Long remainingMs,
            Long nextBoundaryAt,
            String nextAction) {}

    record Entitlements(
            String storeNo,
            CommerceModel commerceModel,
            Long entitlementVersion,
            List<Right> items,
            long serverNow,
            Long nextBoundaryAt) {}
}
