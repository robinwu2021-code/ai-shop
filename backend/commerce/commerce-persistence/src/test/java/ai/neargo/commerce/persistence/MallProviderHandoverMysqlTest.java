package ai.neargo.commerce.persistence;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.MallStoreWriter.Owner;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import ai.neargo.commerce.api.port.MallStoreWriter.State;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

class MallProviderHandoverMysqlTest {
    @Test void anAbandonedTicketCanOnlyBeReconciledAtItsPausedEpoch() {
        try (var db = new MysqlDatabase()) {
            db.migrate();
            var writers = new JdbcMallStoreWriter(db.ds);
            var store = new StoreRef("tenant","store");
            writers.resolve(store,Provider.EMBEDDED);
            db.jdbc.update("""
                    INSERT INTO mall_store_writer_ticket(ticket_no,executor_instance,tenant_no,store_no,epoch)
                    VALUES ('orphan','retired-instance','tenant','store',1)
                    """);
            assertEquals("retired-instance", writers.inFlight(store,1,10).getFirst().executorInstance());
            assertThrows(MallException.class,() -> writers.reconcile(store,1,"orphan","ops","payment-checked"));
            writers.pause(store,1,"ops");
            writers.reconcile(store,1,"orphan","ops","payment-checked");
            writers.reconcile(store,1,"orphan","ops","payment-checked");
            assertEquals(1,db.jdbc.queryForObject(
                    "SELECT COUNT(*) FROM mall_store_writer_change WHERE reconciliation_ref='payment-checked'",Integer.class));
            assertTrue(writers.inFlight(store,1,10).isEmpty());
            writers.handover(store,1,Provider.PLATSTORE,"ops");
            assertThrows(MallException.class,() -> writers.reconcile(store,1,"orphan","ops","stale"));
        }
    }

    @Test void legacyQuotesKeepTheirOwnerAndOnlyActiveExecutorResumesTheOrder() {
        try (var db = new MysqlDatabase()) {
            db.migrate("14");
            var fixture = new MallOrderConcurrencyMysqlTest.Fixture(db);
            var quote = fixture.quote();
            db.migrate();
            var store = MallOrderConcurrencyMysqlTest.STORE;
            var writers = new JdbcMallStoreWriter(db.ds);
            var manager = new DataSourceTransactionManager(db.ds);
            var embedded = new JdbcCommerceUnitOfWork(db.ds,manager,writers,Provider.EMBEDDED);
            var remote = new JdbcCommerceUnitOfWork(db.ds,manager,writers,Provider.PLATSTORE);
            assertEquals(Provider.EMBEDDED,writers.resolve(store,Provider.PLATSTORE).provider());
            var order = fixture.place(quote,"buy-once");
            var seen = new java.util.ArrayList<Provider>();
            Runnable local = () -> embedded.required(() -> {
                embedded.requireStoreWriter(store);
                return seen.add(Provider.EMBEDDED);
            });
            Runnable external = () -> remote.required(() -> {
                remote.requireStoreWriter(store);
                return seen.add(Provider.PLATSTORE);
            });
            embedded.recoverOrder(store.tenantNo(),order.orderNo(),local);
            writers.pause(store,1,"ops");
            embedded.recoverOrder(store.tenantNo(),order.orderNo(),local);
            remote.recoverOrder(store.tenantNo(),order.orderNo(),external);
            writers.handover(store,1,Provider.PLATSTORE,"ops");
            assertThrows(MallException.class,local::run);
            embedded.recoverOrder(store.tenantNo(),order.orderNo(),local);
            remote.recoverOrder(store.tenantNo(),order.orderNo(),external);
            assertEquals(java.util.List.of(Provider.EMBEDDED,Provider.PLATSTORE), seen);
        }
    }

    @Test void staleCallsAndCutoverDuringAnExternalActionAreRejected() throws Exception {
        try (var db = new MysqlDatabase(); var pool = Executors.newSingleThreadExecutor()) {
            db.migrate();
            var old = new JdbcMallStoreWriter(db.ds);
            var next = new JdbcMallStoreWriter(db.ds);
            var store = new StoreRef("tenant","store");
            var other = new StoreRef("other","store");
            var initial = old.resolve(store, Provider.EMBEDDED);
            assertEquals(new Owner(Provider.EMBEDDED,1,State.ACTIVE), initial);
            assertEquals(initial, next.resolve(store, Provider.PLATSTORE));
            var started = new CountDownLatch(1);
            var finish = new CountDownLatch(1);
            var action = pool.submit(() -> old.execute(store, Provider.EMBEDDED,1, () -> {
                started.countDown();
                try { assertTrue(finish.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                var tx = new TransactionTemplate(new DataSourceTransactionManager(db.ds));
                tx.executeWithoutResult(ignored -> old.requireWriter(store,Provider.EMBEDDED,1));
                return "original payment";
            }));
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                assertEquals(State.PAUSED, next.pause(store,1,"operator").state());
                assertThrows(MallException.class, () -> next.handover(store,1,Provider.PLATSTORE,"operator"));
                assertThrows(MallException.class, () -> old.execute(store,Provider.EMBEDDED,1,() -> "late"));
                assertEquals(Provider.PLATSTORE, next.resolve(other,Provider.PLATSTORE).provider());
            } finally { finish.countDown(); }
            assertEquals("original payment", action.get(5,TimeUnit.SECONDS));
            var handed = next.handover(store,1,Provider.PLATSTORE,"operator");
            assertEquals(new Owner(Provider.PLATSTORE,2,State.ACTIVE),handed);
            assertThrows(MallException.class, () -> old.execute(store,Provider.EMBEDDED,1,() -> "late"));
            assertEquals("ok", next.execute(store,Provider.PLATSTORE,2,() -> "ok"));
            next.pause(store,2,"operator");
            next.handover(store,2,Provider.EMBEDDED,"operator");
            assertThrows(MallException.class, () -> old.execute(store,Provider.EMBEDDED,1,() -> "stale after rollback"));
            assertEquals(0, db.jdbc.queryForObject("SELECT COUNT(*) FROM mall_store_writer_ticket",Integer.class));
        }
    }
}
