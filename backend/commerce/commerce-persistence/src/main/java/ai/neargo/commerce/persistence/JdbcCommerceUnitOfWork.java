package ai.neargo.commerce.persistence;

import ai.neargo.commerce.core.spi.CommerceUnitOfWork;
import ai.neargo.commerce.api.common.StoreRef;
import ai.neargo.commerce.api.port.MallStoreWriter.Provider;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

import javax.sql.DataSource;

public final class JdbcCommerceUnitOfWork implements CommerceUnitOfWork {
    private final TransactionTemplate transactions;
    private final DataSource dataSource;

    private final JdbcMallStoreWriter writers;
    private final Provider executor;

    public JdbcCommerceUnitOfWork(DataSource ds, PlatformTransactionManager manager) {
        this(ds, manager, null, Provider.EMBEDDED);
    }

    public JdbcCommerceUnitOfWork(DataSource ds, PlatformTransactionManager manager,
            JdbcMallStoreWriter writers, Provider executor) {
        this.writers = writers;
        this.executor = executor;
        if (!(manager instanceof DataSourceTransactionManager jdbc) || jdbc.getDataSource() != ds)
            throw new IllegalArgumentException(
                    "Use the host JDBC transaction manager and the identical DataSource");
        dataSource = ds;
        transactions = new TransactionTemplate(manager);
    }

    public void requireStoreWriter(StoreRef store) {
        if (writers != null) writers.requireLocal(store, executor);
    }

    public void recoverStore(StoreRef store, Runnable work) {
        if (writers == null) work.run();
        else writers.recover(store, executor, work);
    }

    public void recoverOrder(String tenant, String order, Runnable work) {
        if (writers == null) {
            work.run();
            return;
        }
        var stores = new JdbcTemplate(dataSource).queryForList(
                "SELECT store_no FROM mall_order WHERE tenant_no=? AND order_no=?", String.class, tenant, order);
        if (!stores.isEmpty()) recoverStore(new StoreRef(tenant,stores.getFirst()),work);
    }

    public void recoverCashRefund(StoreRef store, String orderNo, Runnable work) {
        if (writers == null) {
            work.run();
            return;
        }
        var stores = new JdbcTemplate(dataSource).queryForList(
                "SELECT store_no FROM mall_order WHERE tenant_no=? AND order_no=?", String.class, store.tenantNo(), orderNo);
        if (stores.isEmpty()) {
            if (executor == Provider.EMBEDDED) work.run();
        } else if (store.storeNo().equals(stores.getFirst())) {
            recoverStore(store,work);
        } else {
            throw new IllegalStateException("cash refund order store mismatch");
        }
    }

    public void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.getResourceMap().isEmpty())
            throw new IllegalStateException("external coordination cannot join a transaction");
    }

    public <T> T required(Supplier<T> work) {
        JdbcTransactionOwnership.rejectForeignTransactions(dataSource);
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && !JdbcTransactionOwnership.active(dataSource))
            throw new IllegalStateException(
                    "Commerce requires the current shared DataSource transaction");
        return transactions.execute(status -> work.get());
    }
}
