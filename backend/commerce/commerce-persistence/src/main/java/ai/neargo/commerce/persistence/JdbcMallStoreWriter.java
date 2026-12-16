package ai.neargo.commerce.persistence;

import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.mall.MallException;
import ai.neargo.commerce.api.port.MallStoreWriter;
import java.util.List;
import java.lang.management.ManagementFactory;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The same primary mall database is used by both executors. Admissions never span a JDBC checkout. */
public final class JdbcMallStoreWriter implements MallStoreWriter {
    private record Admission(StoreRef store, Provider provider, long epoch) {}

    private static final String INSTANCE = ManagementFactory.getRuntimeMXBean().getName()
            + ":" + ManagementFactory.getRuntimeMXBean().getStartTime();
    private final DataSource mall;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ThreadLocal<Admission> admission = new ThreadLocal<>();

    public JdbcMallStoreWriter(DataSource mall) {
        this.mall = mall;
        jdbc = new JdbcTemplate(mall);
        tx = new TransactionTemplate(new DataSourceTransactionManager(mall));
    }

    public Owner resolve(StoreRef store, Provider initial) {
        Objects.requireNonNull(initial);
        return tx.execute(ignored -> {
            var existing = read(store, false);
            if (existing != null) return existing;
            jdbc.update("""
                    INSERT INTO mall_store_writer(tenant_no,store_no,provider,epoch,state,updated_by)
                    VALUES (?,?,?,1,'ACTIVE','route') ON DUPLICATE KEY UPDATE store_no=mall_store_writer.store_no
                    """, store.tenantNo(), store.storeNo(), initial.name());
            return read(store,true);
        });
    }

    private Owner read(StoreRef store, boolean lock) {
        return jdbc.query("""
                SELECT provider,epoch,state FROM mall_store_writer WHERE tenant_no=? AND store_no=?
                """ + (lock ? " FOR UPDATE" : ""), rs -> rs.next()
                ? new Owner(Provider.valueOf(rs.getString(1)),rs.getLong(2),State.valueOf(rs.getString(3)))
                : null, store.tenantNo(), store.storeNo());
    }

    private Owner lock(StoreRef store, long epoch) {
        var row = read(store,true);
        if (row == null || row.epoch() != epoch) throw new MallException("VERSION_CONFLICT");
        return row;
    }

    public List<Ticket> inFlight(StoreRef store, long epoch, int limit) {
        if (limit < 1 || limit > 500) throw new IllegalArgumentException("limit must be between 1 and 500");
        return jdbc.query("""
                SELECT ticket_no,executor_instance,created_at FROM mall_store_writer_ticket
                WHERE tenant_no=? AND store_no=? AND epoch=? ORDER BY created_at,ticket_no LIMIT ?
                """, (rs,i) -> new Ticket(rs.getString(1),rs.getString(2),rs.getTimestamp(3).toInstant()),
                store.tenantNo(),store.storeNo(),epoch,limit);
    }

    public void reconcile(StoreRef store, long epoch, String ticketNo, String operator, String reconciliationRef) {
        Objects.requireNonNull(ticketNo);
        if (operator == null || operator.isBlank() || reconciliationRef == null || reconciliationRef.isBlank())
            throw new IllegalArgumentException("operator and reconciliation reference required");
        tx.executeWithoutResult(ignored -> {
            var row = lock(store,epoch);
            if (row.state() != State.PAUSED) throw new MallException("INVALID_STATE");
            int removed = jdbc.update("""
                    DELETE FROM mall_store_writer_ticket WHERE tenant_no=? AND store_no=? AND epoch=? AND ticket_no=?
                    """,store.tenantNo(),store.storeNo(),epoch,ticketNo);
            if (removed == 1) {
                jdbc.update("""
                        INSERT INTO mall_store_writer_change(tenant_no,store_no,provider,epoch,state,operator_no,
                        reconciled_ticket,reconciliation_ref) VALUES (?,?,?,?,?,?,?,?)
                        """,store.tenantNo(),store.storeNo(),row.provider().name(),epoch,row.state().name(),
                        operator,ticketNo,reconciliationRef);
            }
        });
    }

    public Owner pause(StoreRef store, long epoch, String operator) {
        return change(store,epoch,null,State.PAUSED,operator);
    }

    public Owner resume(StoreRef store, long epoch, String operator) {
        return change(store,epoch,null,State.ACTIVE,operator);
    }

    public Owner handover(StoreRef store, long epoch, Provider target, String operator) {
        return change(store,epoch,Objects.requireNonNull(target),State.ACTIVE,operator);
    }

    private Owner change(StoreRef store, long epoch, Provider target, State state, String operator) {
        if (operator == null || operator.isBlank()) throw new IllegalArgumentException("operator required");
        return tx.execute(ignored -> {
            var row = lock(store,epoch);
            var next = new Owner(row.provider(),epoch,state);
            if (target != null) {
                if (row.state() != State.PAUSED || row.provider() == target)
                    throw new MallException("INVALID_STATE");
                var pending = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM mall_store_writer_ticket WHERE tenant_no=? AND store_no=?
                        """,Long.class,store.tenantNo(),store.storeNo());
                if (pending != 0) throw new MallException("MALL_WRITER_DRAINING");
                next = new Owner(target,Math.incrementExact(epoch),state);
            }
            if (row.equals(next)) return row;
            jdbc.update("""
                    UPDATE mall_store_writer SET provider=?,epoch=?,state=?,updated_by=?
                    WHERE tenant_no=? AND store_no=?
                    """, next.provider().name(),next.epoch(),next.state().name(),operator,store.tenantNo(),store.storeNo());
            jdbc.update("""
                    INSERT INTO mall_store_writer_change(tenant_no,store_no,provider,epoch,state,operator_no)
                    VALUES (?,?,?,?,?,?)
                    """, store.tenantNo(),store.storeNo(),next.provider().name(),next.epoch(),next.state().name(),operator);
            return next;
        });
    }

    void requireLocal(StoreRef store, Provider executor) {
        var current = admission.get();
        if (current != null) {
            if (!current.store().equals(store) || current.provider() != executor)
                throw new MallException("MALL_WRITER_CHANGED");
            requireWriter(store,executor,current.epoch());
        } else {
            // Legacy direct callers enter through their original transaction.
            var owner = resolve(store,Provider.EMBEDDED);
            requireWriter(store,executor,owner.epoch());
        }
    }

    void recover(StoreRef store, Provider executor, Runnable work) {
        var owner = resolve(store,Provider.EMBEDDED);
        if (owner.provider() == executor && owner.state() == State.ACTIVE) {
            execute(store,executor,owner.epoch(),() -> { work.run(); return null; });
        }
    }

    public void requireWriter(StoreRef store, Provider provider, long epoch) {
        JdbcWriteGuard.require(mall,store.tenantNo());
        var row = lock(store,epoch);
        var current = new Admission(store,provider,epoch);
        if (row.provider() != provider) throw new MallException("MALL_WRITER_CHANGED");
        if (row.state() == State.PAUSED && !current.equals(admission.get()))
            throw new MallException("MALL_WRITER_DRAINING");
    }

    public <T> T execute(StoreRef store, Provider provider, long epoch, Supplier<T> work) {
        var current = new Admission(store,provider,epoch);
        var nested = admission.get();
        if (nested != null) {
            if (!current.equals(nested)) throw new MallException("MALL_WRITER_CHANGED");
            return work.get();
        }
        // Admission must commit before external work, and ticket release must follow its last local commit.
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("admit command before opening a transaction");
        var ticket = UUID.randomUUID().toString();
        tx.executeWithoutResult(ignored -> {
            requireWriter(store,provider,epoch);
            jdbc.update("""
                    INSERT INTO mall_store_writer_ticket(ticket_no,executor_instance,tenant_no,store_no,epoch) VALUES (?,?,?,?,?)
                    """, ticket,INSTANCE,store.tenantNo(),store.storeNo(),epoch);
        });
        admission.set(current);
        try {
            return work.get();
        } finally {
            admission.remove();
            jdbc.update("DELETE FROM mall_store_writer_ticket WHERE ticket_no=?",ticket);
        }
    }
}
