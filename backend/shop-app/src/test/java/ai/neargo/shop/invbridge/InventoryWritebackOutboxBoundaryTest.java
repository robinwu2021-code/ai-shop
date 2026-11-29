package ai.neargo.shop.invbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.event.outbox.DeliveryResult;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.runtime.TransactionalOutboxHandler;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

class InventoryWritebackOutboxBoundaryTest {
    @Test
    void unifiedDeliverySuspendsThePlatformTransactionAndAcknowledgesTheEventOnce() {
        var database = new EmbeddedDatabaseBuilder().generateUniqueName(true)
                .setType(EmbeddedDatabaseType.H2).build();
        try {
            var jdbc = new JdbcTemplate(database);
            jdbc.execute("CREATE TABLE sys_event_consumed (event_no VARCHAR(64), handler VARCHAR(128),"
                    + " consumed_at TIMESTAMP, PRIMARY KEY (event_no, handler))");

            var writeback = mock(InventoryWritebackService.class);
            when(writeback.onDocumentPosted("OUT-1")).thenAnswer(invocation -> {
                if (TransactionSynchronizationManager.isActualTransactionActive()) {
                    throw new IllegalStateException("Stock reconciliation must reserve its number outside a transaction");
                }
                return 1;
            });

            var manager = new DataSourceTransactionManager(database);
            var advice = new TransactionInterceptor();
            advice.setTransactionManager(manager);
            advice.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
            var proxy = new ProxyFactory(new InventoryWritebackConsumer(writeback, new ObjectMapper()));
            proxy.setProxyTargetClass(true);
            proxy.addAdvice(advice);
            var consumer = (InventoryWritebackConsumer) proxy.getProxy();

            var handler = new TransactionalOutboxHandler(consumer, database, manager, "sys_event_consumed");
            var event = new OutboxEnvelope("PLATFORM-1", "INVENTORY", "INV-1", "INVENTORY", "OWNER-1",
                    InventoryWritebackConsumer.EVENT_TYPE, 1, "INVENTORY:DOCUMENT:OUT-1", 1,
                    """
                    {"ownerId":"OWNER-1","payload":"{\\"docNo\\":\\"OUT-1\\"}"}
                    """, Instant.EPOCH);

            assertThat(handler.handle(event).kind()).isEqualTo(DeliveryResult.Kind.SENT);
            assertThat(handler.handle(event).kind()).isEqualTo(DeliveryResult.Kind.SENT);
            verify(writeback, times(1)).onDocumentPosted("OUT-1");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sys_event_consumed", Long.class)).isEqualTo(1L);
        } finally {
            database.shutdown();
        }
    }
}
