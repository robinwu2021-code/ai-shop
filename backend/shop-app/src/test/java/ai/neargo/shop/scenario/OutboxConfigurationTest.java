package ai.neargo.shop.scenario;

import ai.neargo.shop.common.config.ModuleDataSources;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;

import ai.neargo.shop.config.OutboxConfiguration;
import ai.neargo.shop.event.OutboxConsumer;
import ai.neargo.shop.event.SysOutbox;
import ai.neargo.shop.event.outbox.runtime.JdbcOutboxStore;
import ai.neargo.shop.event.outbox.runtime.UnifiedOutboxFacade;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OutboxConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(OutboxConfiguration.class, Dependencies.class)
            .withPropertyValues("shop.outbox.enabled=false");
    @Test
    void legacyModeLeavesSourcesUnclaimed() {
        context.run(c -> assertThat(c.getBean(UnifiedOutboxFacade.class).stores()).isEmpty());
    }
    @Test
    void unifiedPlatformRegistersWithoutEagerPublisherConsumerCycle() {
        context.withPropertyValues("shop.outbox.sources.platform.mode=unified").run(c -> {
            assertThat(c).hasNotFailed();
            assertThat(c.getBean(UnifiedOutboxFacade.class).enabled("PLATFORM")).isTrue();
        });
    }
    @Test
    void twoSendersCannotOwnTheSameSource() {
        context.withPropertyValues("shop.outbox.sources.platform.mode=unified", "shop.outbox.legacy-scan.enabled=true")
                .run(c -> assertThat(c).hasFailed());
    }
    @Test
    void unifiedSeparatePoolRemainsOptIn() {
        context.withBean(ModuleDataSources.COMMON_DATA_SOURCE, DataSource.class,
                        () -> new DriverManagerDataSource("jdbc:h2:mem:outbox-common-opt-in", "sa", ""))
                .withPropertyValues("shop.outbox.sources.platform.mode=unified")
                .run(c -> assertThat(c.getStartupFailure()).hasStackTraceContaining("same-instance-common"));
    }

    @Test
    void optedInSeparatePoolMustUseMysql() {
        context.withBean(ModuleDataSources.COMMON_DATA_SOURCE, DataSource.class,
                        () -> new DriverManagerDataSource("jdbc:h2:mem:outbox-common-mysql-required", "sa", ""))
                .withPropertyValues("shop.outbox.sources.platform.mode=unified",
                        "shop.outbox.sources.platform.same-instance-common=true")
                .run(c -> assertThat(c.getStartupFailure()).hasStackTraceContaining("requires MySQL"));
    }

    @Test
    void platformAndCommonMustReportTheSameServerUuid() throws Exception {
        var platform = mysqlSource("6a0b1c92-051e-11ef-b7aa-0242ac120002", "n_platform");
        var common = mysqlSource("760fcfa8-051e-11ef-b7aa-0242ac120002", "n_common");
        assertThatThrownBy(() -> JdbcOutboxStore.platformOnSameMysqlInstance(platform, common,
                new DataSourceTransactionManager(platform), new ObjectMapper(), List.of()))
                .hasMessageContaining("same MySQL instance");
    }

    private static DataSource mysqlSource(String server, String catalog) throws Exception {
        var source = mock(DataSource.class);
        var connection = mock(Connection.class);
        var metadata = mock(DatabaseMetaData.class);
        var statement = mock(Statement.class);
        var result = mock(ResultSet.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("MySQL");
        when(metadata.getDatabaseMajorVersion()).thenReturn(9);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery("SELECT @@server_uuid, DATABASE()")).thenReturn(result);
        when(result.next()).thenReturn(true);
        when(result.getString(1)).thenReturn(server);
        when(result.getString(2)).thenReturn(catalog);
        return source;
    }
    @TestConfiguration
    static class Dependencies {
        @Bean ObjectMapper json() { return new ObjectMapper(); }
        @Bean DataSource dataSource() {
            var ds = new DriverManagerDataSource("jdbc:h2:mem:outbox-config-" + java.util.UUID.randomUUID(), "sa", "");
            // Keep the database alive across the short connection used by the startup history check.
            ds.setUrl(ds.getUrl() + ";DB_CLOSE_DELAY=-1");
            new JdbcTemplate(ds).execute("CREATE TABLE sys_outbox (source_system VARCHAR(32),status VARCHAR(16))");
            return ds;
        }
        @Bean PlatformTransactionManager transactionManager(
                @Qualifier("dataSource") DataSource ds) {
            return new DataSourceTransactionManager(ds);
        }
        @Bean OutboxConsumer consumer() {
            return new OutboxConsumer() {
                public String handlerId() { return "test-local"; }
                public boolean supports(String type) { return true; }
                public void consume(SysOutbox e) { }
            };
        }
    }
}
