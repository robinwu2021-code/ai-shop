package ai.neargo.shop.commercebridge;

import ai.neargo.commerce.api.access.*;
import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.foundation.*;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.subscription.AccessSegment;
import ai.neargo.commerce.core.access.CoverageCalculator;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore;
import ai.neargo.commerce.persistence.platform.JdbcPlatformEndGrantStore.GrantState;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Merchant plan and store reads. The host checks the session and store membership, platstore supplies the catalog and
 * the subscription. When platstore is down a store still opens with its already granted rights and no subscription.
 */
final class PlatstoreFoundation implements FoundationQueryFacade {
    private static final Logger log = LoggerFactory.getLogger(PlatstoreFoundation.class);

    record Grants(Map<String, GrantState> states, Map<String, List<AccessSegment>> activated,
            Map<String, List<AccessSegment>> legacy, List<AccessSegment> legacyService) {}

    private final PlatstoreCalls calls;
    private final PlatstoreStores stores;
    private final JdbcPlatformEndGrantStore grants;
    private final FoundationAuthorityPort authority;
    private final FoundationPurchaseAvailabilityPort purchase;
    private final Clock clock;
    /** The host's own business types, for when platstore has not answered since this process started. */
    private final Supplier<List<BusinessType>> localTypes;
    /** Lets a merchant still create a store while platstore is down. */
    private volatile List<BusinessType> lastTypes;

    PlatstoreFoundation(PlatstoreCalls calls, PlatstoreStores stores, JdbcPlatformEndGrantStore grants,
            FoundationAuthorityPort authority, FoundationPurchaseAvailabilityPort purchase, Clock clock,
            Supplier<List<BusinessType>> localTypes) {
        this.calls = calls;
        this.stores = stores;
        this.grants = grants;
        this.authority = authority;
        this.purchase = purchase;
        this.clock = clock;
        this.localTypes = localTypes;
    }

    /** Business refusals of a read carry no detail for merchants, so every failure reads as "check unavailable". */
    private static <T> T read(ActorContext actor, Supplier<T> work) {
        if (actor == null || actor.subjectKind() != SubjectKind.ACCOUNT || actor.tenantNo() == null
                || actor.principalNo() == null || actor.principalNo().isBlank()
                || actor.accountSessionFingerprint() == null || actor.accountSessionFingerprint().isBlank())
            throw new AccessDenied(AccessStatus.FORBIDDEN);
        try {
            return work.get();
        } catch (AccessDenied denied) {
            throw denied;
        } catch (RuntimeException unavailable) {
            log.warn("商城资料读取失败：{}", unavailable.toString());
            throw new AccessDenied(AccessStatus.CHECK_UNAVAILABLE);
        }
    }

    private long live(Instant expiry) {
        long now = clock.millis();
        if (!expiry.isAfter(Instant.ofEpochMilli(now))) throw new AccessDenied(AccessStatus.ACCOUNT_INVALID);
        return now;
    }

    @Override public List<BusinessType> businessTypes(ActorContext actor) {
        return read(actor, () -> {
            live(authority.account(actor, clock.instant()));
            try {
                return lastTypes = List.of(calls.query("business-types", Map.of(), BusinessType[].class));
            } catch (MallException failure) {
                if (!PlatstoreCalls.unavailable(failure)) throw failure;
                return lastTypes != null ? lastTypes : localTypes.get();
            }
        });
    }

    @Override public PlanCatalog plans(ActorContext actor, String typeCode) {
        var catalog = read(actor, () -> {
            live(authority.account(actor, clock.instant()));
            return Objects.requireNonNull(calls.query("plans", Map.of("typeCode", typeCode), PlanCatalog.class));
        });
        // Optional availability must never widen identity or fail the catalog.
        try {
            return withAvailability(catalog, purchase.availableSkuVersions(actor, catalog));
        } catch (RuntimeException unavailable) {
            return catalog;
        }
    }

    private static PlanCatalog withAvailability(PlanCatalog catalog, Set<String> skuVersions) {
        return new PlanCatalog(catalog.businessTypeCode(), catalog.catalogVersion(), catalog.status(),
                catalog.plans().stream().map(plan -> {
                    boolean onSale = plan.tier() != PlanTier.FREE && "ON_SALE".equals(plan.saleStatus());
                    var counts = plan.priceOptions().stream()
                            .collect(Collectors.groupingBy(PriceOption::skuVersionNo, Collectors.counting()));
                    var options = plan.priceOptions().stream().map(o -> new PriceOption(o.skuNo(), o.skuVersionNo(),
                            o.title(), o.price(), o.listPrice(), o.periodDays(), o.unitCount(), o.gift(), onSale
                                    && counts.get(o.skuVersionNo()) == 1 && skuVersions.contains(o.skuVersionNo())))
                            .toList();
                    // Older clients apply the card flag to every option they render.
                    boolean all = !options.isEmpty() && options.stream().allMatch(PriceOption::purchaseAvailable);
                    return new PlanCard(plan.planNo(), plan.planVersionNo(), plan.tier(), plan.displayName(),
                            plan.summary(), plan.entitlementCodes(), plan.saleStatus(), options, plan.priceStatus(), all);
                }).toList());
    }

    @Override public Subscription subscription(ActorContext actor, StoreRef store) {
        return load(actor, store, false).subscription();
    }

    @Override public Entitlements entitlements(ActorContext actor, StoreRef store) {
        return load(actor, store, true).entitlements();
    }

    @Override public StoreContext store(ActorContext actor, StoreRef store) {
        return load(actor, store, true);
    }

    /** @param degrade answer from the host's own grants when platstore is down; the subscription is then null */
    private StoreContext load(ActorContext actor, StoreRef store, boolean degrade) {
        return read(actor, () -> {
            if (!actor.tenantNo().equals(store.tenantNo())) throw new AccessDenied(AccessStatus.FORBIDDEN);
            var member = member(actor, store);
            if (member.store().model() == CommerceModel.LEGACY) return legacy(member, live(member.sessionExpiry()));
            var sent = grants(store);
            StoreContext result;
            try {
                result = remote(store, member, sent);
            } catch (MallException failure) {
                // A refusal of the person arrives as AccessDenied; whatever else the mall answers is its own trouble.
                if (!degrade) throw failure;
                log.warn("平台商城没有给出结果，门店 {} 只返回本地已授权的功能：{}", store.storeNo(), failure.code());
                result = local(member, sent);
            }
            // The remote read may have taken a while; a role withdrawn meanwhile must not be answered.
            live(member(actor, store).sessionExpiry());
            return result;
        });
    }

    private StoreContext remote(StoreRef store, FoundationAuthorityPort.Member member, Grants sent) {
        try {
            return context(store, member, sent);
        } catch (MallException failure) {
            if (!"SUBSCRIPTION_MISSING".equals(failure.code())) throw failure;
            stores.provision(store.storeNo());
            return context(store, member, grants(store));
        }
    }

    private StoreContext context(StoreRef store, FoundationAuthorityPort.Member member, Grants sent) {
        return Objects.requireNonNull(calls.query("store-context",
                Map.of("store", store, "member", member, "grants", sent), StoreContext.class));
    }

    private Grants grants(StoreRef store) {
        var states = grants.grantStates(store);
        var activated = new TreeMap<String, List<AccessSegment>>();
        var legacy = new TreeMap<String, List<AccessSegment>>();
        for (var code : states.keySet()) {
            activated.put(code, grants.activated(store, code));
            legacy.put(code, grants.legacySegments(store, code));
        }
        return new Grants(states, activated, legacy, grants.legacyServiceSegments(store));
    }

    /** A STORE_V1 store in SETUP is readable so the merchant can pick a plan; disabled or closed stores are not. */
    private FoundationAuthorityPort.Member member(ActorContext actor, StoreRef store) {
        var member = authority.member(actor, store, clock.instant());
        var facts = member.store();
        if (!store.equals(facts.store())) throw new AccessDenied(AccessStatus.FORBIDDEN);
        if (facts.status() != StoreStatus.ACTIVE
                && !(facts.status() == StoreStatus.SETUP && facts.model() == CommerceModel.STORE_V1))
            throw new AccessDenied(AccessStatus.STORE_DISABLED);
        return member;
    }

    private static StoreContext legacy(FoundationAuthorityPort.Member member, long now) {
        var no = member.store().store().storeNo();
        return host(member, new Subscription(no, CommerceModel.LEGACY, null, null, null, List.of(), now, null, false,
                "VIEW_LEGACY_PROFILE"), new Entitlements(no, CommerceModel.LEGACY, null, List.of(), now, null), now);
    }

    private StoreContext local(FoundationAuthorityPort.Member member, Grants sent) {
        long now = clock.millis();
        var items = sent.states().entrySet().stream().map(e -> right(e.getKey(), e.getValue(),
                Stream.concat(sent.activated().get(e.getKey()).stream(), sent.legacy().get(e.getKey()).stream()).toList(),
                member.canProcure(), now)).toList();
        var next = items.stream().map(Right::nextBoundaryAt).filter(Objects::nonNull).min(Long::compareTo).orElse(null);
        return host(member, null,
                new Entitlements(member.store().store().storeNo(), member.store().model(), null, items, now, next), now);
    }

    private static StoreContext host(FoundationAuthorityPort.Member member, Subscription subscription,
            Entitlements rights, long now) {
        var facts = member.store();
        return new StoreContext(facts.store().storeNo(), facts.merchantNo(), facts.model(), facts.businessTypeCode(),
                member.storeStatus(), member.entityStatus(), member.owner(), member.roles(), member.canProcure(), now,
                null, rights.nextBoundaryAt(), subscription, rights);
    }

    private static Right right(String code, GrantState grant, List<AccessSegment> rows, boolean procurement, long now) {
        var at = Instant.ofEpochMilli(now);
        var intervals = CoverageCalculator.intervals(code, rows);
        var coverage = CoverageCalculator.at(code, intervals, at);
        var status = CoverageCalculator.status(coverage, grant.revoked());
        boolean active = status == AccessStatus.ALLOWED;
        Long remaining = intervals.stream().anyMatch(i -> i.endsAt() == null) ? null : intervals.stream()
                .filter(i -> i.endsAt().isAfter(at))
                .mapToLong(i -> i.endsAt().toEpochMilli() - Math.max(now, i.startsAt().toEpochMilli())).sum();
        return new Right(code, grant.endCode(), active ? "ACTIVE" : status.name(),
                coverage.currentCoverage().map(i -> interval(i.startsAt(), i.endsAt())).orElse(null),
                intervals.stream().filter(i -> i.startsAt().isAfter(at)).map(i -> interval(i.startsAt(), i.endsAt())).toList(),
                rows.stream().map(s -> new Slice(s.sourceNo(), s.startsAt().toEpochMilli(), ms(s.endsAt()))).toList(),
                remaining, coverage.nextBoundaryAt().map(Instant::toEpochMilli).orElse(null),
                active ? "CHECK_END_ACCESS" : AccessDecision.nextActionFor(status, procurement));
    }

    private static Interval interval(Instant from, Instant to) { return new Interval(from.toEpochMilli(), ms(to)); }

    private static Long ms(Instant value) { return value == null ? null : value.toEpochMilli(); }
}
