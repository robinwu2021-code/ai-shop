package ai.neargo.commerce.persistence;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.commerce.api.common.*;
import ai.neargo.commerce.api.fulfillment.*;
import ai.neargo.commerce.api.mall.*;
import ai.neargo.commerce.api.port.PaidStoreActivationPort;
import ai.neargo.commerce.core.access.EndScheduleService;
import ai.neargo.commerce.core.fulfillment.*;
import ai.neargo.commerce.core.mall.DefaultMallFacade;
import ai.neargo.commerce.core.mall.MallOrderStatusMapper;
import ai.neargo.commerce.core.subscription.SubscriptionService;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * TW P0 S1b/S1d (E14): a 0-yuan one-year plan rides the ordinary paid-plan path — internal ZERO
 * settlement, one-year delivery beside the permanent FREE source, paid store activation — and an
 * activation that fails in the request is finished by the recovery scheduler.
 */
class ZeroPlanOrderMysqlTest {
    static final StoreRef STORE = MallOrderConcurrencyMysqlTest.STORE;
    static final ActorContext BUYER = MallOrderConcurrencyMysqlTest.BUYER;
    static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(2000), ZoneOffset.UTC);
    static final long YEAR_MS = Duration.ofDays(365).toMillis();

    record Env(MysqlDatabase db, DefaultMallFacade mall, CommerceFulfillmentService svc,
            ai.neargo.commerce.core.spi.CommerceUnitOfWork uow, MallOrderConcurrencyMysqlTest.Fixture m) {
        String axis(String column) {
            return db.jdbc.queryForObject("SELECT " + column + " FROM mall_order", String.class);
        }

        String status() {
            return MallOrderStatusMapper.map(axis("pay_status"), axis("fulfillment_status"));
        }
    }

    /** One published PLAN SKU (PRO tier, 365 days) priced 0, sold to a store in {@code status}. */
    static Env env(MysqlDatabase db, StoreStatus status, PaidStoreActivationPort activation) {
        db.migrate();
        var m =
                new MallOrderConcurrencyMysqlTest.Fixture(db, false, null, 0);
        var events = new JdbcCommerceEventPersistence(db.ds);
        var subscription = new JdbcSubscriptionRepository(db.ds, m.c.ids);
        var schedule = new EndScheduleService(subscription, m.c.uow, events, m.c.ids, CLOCK);
        m.c.uow.required(
                () -> {
                    schedule.persist(
                            subscription.lock(STORE),
                            Set.of("BASE"),
                            "initialize",
                            Instant.ofEpochMilli(1000),
                            Set.of("free"),
                            Map.of(),
                            "buyer");
                    return null;
                });
        var mall =
                new DefaultMallFacade(
                        new JdbcMallRepository(db.ds, events),
                        m.c.repo,
                        new JdbcSubscriptionAccountRepository(db.ds),
                        m.c.uow,
                        s -> Optional.of(new StoreSnapshot(s, "merchant", "RETAIL", status, CommerceModel.STORE_V1)),
                        (a, s, cap) -> new AuthorizationDecision(true, "OWNER", Optional.empty()),
                        CLOCK,
                        m.c.ids);
        var bridge = new MallFulfillmentMysqlTest.Bridge();
        var svc =
                new CommerceFulfillmentService(
                        new JdbcMallRepository(db.ds, events),
                        new JdbcFulfillmentRepository(db.ds),
                        new JdbcSubscriptionAccountRepository(db.ds),
                        m.c.uow,
                        new SubscriptionService(subscription, m.c.repo, m.c.uow, schedule, events, m.c.ids, CLOCK),
                        bridge,
                        bridge,
                        events,
                        CLOCK,
                        m.c.ids,
                        "platform",
                        Set.of("APP:WECHAT"),
                        (a, s, c) -> new AuthorizationDecision(true, "OWNER", Optional.empty()),
                        activation);
        return new Env(db, mall, svc, m.c.uow, m);
    }

    static OrderView place(Env e) {
        var quote = e.mall.quote(BUYER, new QuoteCommand(STORE, List.of(new QuoteLine("sku-1", 1)), "CNY"));
        assertEquals(0, quote.payable().minor());
        return e.mall.placeOrder(BUYER, new PlaceOrderCommand(quote.quoteNo(), "request-1", Optional.empty()));
    }

    /** What the buyer controller does for a zero payable: settle internally, then refresh. */
    static void settle(Env e, OrderView order) {
        e.svc.startPayment(BUYER, new StartPaymentCommand(STORE, order.orderNo(), "INTERNAL", "ZERO", null));
        e.svc.refresh(new FulfillmentQuery(STORE.tenantNo(), order.orderNo()));
    }

    @Test
    void zeroPlanOrderSettlesInternallyDeliversOneYearAndOpensTheSetupStore() {
        try (var db = new MysqlDatabase()) {
            var opened = new ArrayList<String>();
            var e = env(db, StoreStatus.SETUP, (store, entity, order, purchasedAt, at) -> opened.add(order));
            var pending = new JdbcPendingPlanPayments(db.ds, false);
            var order = place(e);
            assertEquals(MallOrderStatusMapper.PENDING_PAYMENT, e.status());
            assertTrue(pending.awaitingPayment(STORE, CLOCK.millis()), "placed and unpaid");

            settle(e, order);

            assertEquals("PAID", e.axis("pay_status"));
            assertEquals(MallOrderStatusMapper.COMPLETED, e.status());
            assertFalse(pending.awaitingPayment(STORE, CLOCK.millis()));
            assertEquals(List.of(order.orderNo()), opened, "paid-plan activation opens the store once");
            // FREE base source stays; the plan adds exactly one 365-day period
            assertEquals(1L, db.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM mch_subscription_period WHERE source_type='FREE' AND effective_end_at IS NULL", Long.class));
            var plan = db.jdbc.queryForMap(
                    "SELECT tier_code,effective_start_at,effective_end_at FROM mch_subscription_period WHERE source_type<>'FREE'");
            assertEquals("PRO", plan.get("tier_code"));
            assertEquals(YEAR_MS, ((Number) plan.get("effective_end_at")).longValue()
                    - ((Number) plan.get("effective_start_at")).longValue());
        }
    }

    @Test
    void anOpenedStoreHasNoPlanLeftToConfirm() {
        try (var db = new MysqlDatabase()) {
            var e = env(db, StoreStatus.ACTIVE, (store, entity, order, purchasedAt, at) -> fail("must not open"));
            var failure = assertThrows(MallException.class, () -> place(e));
            assertEquals("PLAN_ALREADY_CONFIRMED", failure.code());
        }
    }

    @Test
    void activationThatFailsInTheRequestIsFinishedByTheRecoveryScheduler() {
        try (var db = new MysqlDatabase()) {
            var calls = new AtomicInteger();
            var e = env(db, StoreStatus.SETUP, (store, entity, order, purchasedAt, at) -> {
                if (calls.incrementAndGet() == 1) throw new IllegalStateException("platform write lost");
            });
            var order = place(e);
            assertThrows(IllegalStateException.class, () -> settle(e, order));
            assertEquals("PAID", e.axis("pay_status"));
            assertEquals(MallOrderStatusMapper.FULFILLING, e.status(), "App shows 方案開通中 and polls");

            var cursor = new long[] {-1};
            var scheduler = new MallRecoveryScheduler(
                    new DefaultMallRecoveryFacade(new JdbcRecoveryRepository(db.ds), e.uow, e.svc, null),
                    new MallRecoveryScheduler.Cursor() {
                        public long load() { return Math.max(0, cursor[0]); }
                        public void save(long after) { cursor[0] = after; }
                    },
                    500, 3);
            var tick = scheduler.tick();

            assertEquals(MallOrderStatusMapper.COMPLETED, e.status());
            // refresh and recover both reach the (idempotent) activation once the platform write works again
            assertTrue(calls.get() >= 2);
            assertEquals(1, tick.visited());
            assertEquals(0, tick.failed());
            assertTrue(tick.wrapped(), "a short scan ends and restarts from the beginning");
            assertEquals(0L, cursor[0]);
        }
    }

    /** S1a: the store context reads the plan state of a store that is still being set up. */
    @Test
    void storeContextFollowsThePlanFromRequiredToConfirmed() {
        try (var db = new MysqlDatabase()) {
            var e = env(db, StoreStatus.SETUP, (store, entity, order, purchasedAt, at) -> {});
            var host = new StoreStatus[] {StoreStatus.SETUP};
            var query = new ai.neargo.commerce.core.foundation.FoundationQueryService(
                    e.m().c.repo,
                    new JdbcSubscriptionRepository(db.ds, e.m().c.ids),
                    e.uow(),
                    new ai.neargo.commerce.api.foundation.FoundationAuthorityPort() {
                        public Instant account(ActorContext a, Instant now) { return now.plusSeconds(60); }
                        public Member member(ActorContext a, StoreRef s, Instant now) {
                            return new Member(
                                    new StoreSnapshot(s, "merchant", "RETAIL", host[0], CommerceModel.STORE_V1),
                                    host[0] == StoreStatus.SETUP ? "PENDING_OPEN" : host[0].name(),
                                    "ACTIVE", true, List.of("OWNER"), true, now.plusSeconds(60));
                        }
                    },
                    CLOCK,
                    (a, c) -> Set.of(),
                    new JdbcPendingPlanPayments(db.ds, false));

            var fresh = query.store(BUYER, STORE).subscription();
            assertEquals("PLAN_REQUIRED", fresh.status());
            assertFalse(fresh.planConfirmed());
            assertEquals("FREE", fresh.tier());
            assertNull(fresh.periodEnd());

            var order = place(e);
            assertEquals("PENDING_PAYMENT", query.store(BUYER, STORE).subscription().status());

            settle(e, order);
            host[0] = StoreStatus.ACTIVE; // activatePaid opened the store
            var opened = query.store(BUYER, STORE).subscription();
            assertEquals("ACTIVE", opened.status());
            assertTrue(opened.planConfirmed());
            assertEquals("PRO", opened.tier());
            assertEquals(YEAR_MS, opened.periodEnd() - opened.currentPlan().planStartsAt());

            host[0] = StoreStatus.DISABLED;
            var denied = assertThrows(ai.neargo.commerce.api.access.AccessDenied.class, () -> query.store(BUYER, STORE));
            assertEquals(ai.neargo.commerce.api.access.AccessStatus.STORE_DISABLED, denied.status());
        }
    }
}
