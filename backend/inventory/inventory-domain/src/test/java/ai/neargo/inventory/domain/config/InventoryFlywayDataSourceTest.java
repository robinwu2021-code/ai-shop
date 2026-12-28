package ai.neargo.inventory.domain.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Statement;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

class InventoryFlywayDataSourceTest {
    private static String legacyCollation() throws Exception {
        var resource = new org.springframework.core.io.ClassPathResource("db/inventory/V17__execution_stock_retention.sql");
        var sql = resource.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var table = java.util.regex.Pattern.compile("DEFAULT CHARSET=utf8mb4 COLLATE=(\\w+)").matcher(sql);
        assertThat(table.find()).isTrue();
        return table.group(1);
    }

    @Test
    void onlySqlCollationTokensChangeWhileQuotedTextAndCommentsRemainIntact() throws Exception {
        String legacy = legacyCollation();
        String template = "-- COLLATE %1$s\nCREATE TABLE `COLLATE %1$s` ("
                + "s VARCHAR(32) COLLATE %2$s COMMENT 'it''s COLLATE %1$s', "
                + "t VARCHAR(32) COMMENT \"COLLATE %1$s\") /* COLLATE=%1$s */ COLLATE=%2$s;";
        assertThat(InventoryFlywayDataSource.rewrite(template.formatted(legacy, legacy)))
                .isEqualTo(template.formatted(legacy, "utf8mb4_unicode_520_ci"));
        for (String unchanged : new String[] {
                "SELECT 'escaped \\' COLLATE " + legacy + "'",
                "ALTER TABLE x COLLATE " + legacy + "_suffix",
                "ALTER TABLE x COLLATE utf8mb4_bin"
        }) {
            assertThat(InventoryFlywayDataSource.rewrite(unchanged)).isEqualTo(unchanged);
        }
    }

    @Test
    void mysqlMigrationStatementsPreparedCallsAndBatchesUseTheSameTranslation() throws Exception {
        DataSource source = mock(DataSource.class);
        Connection raw = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        Statement statement = mock(Statement.class);
        when(source.getConnection()).thenReturn(raw);
        when(raw.getMetaData()).thenReturn(meta);
        when(meta.getDatabaseProductName()).thenReturn("MySQL");
        when(meta.getDatabaseProductVersion()).thenReturn("9.7.2");
        when(raw.createStatement()).thenReturn(statement);
        Connection migrated = new InventoryFlywayDataSource(source).getConnection();
        String original = "ALTER TABLE x COLLATE=" + legacyCollation();
        String expected = "ALTER TABLE x COLLATE=utf8mb4_unicode_520_ci";
        migrated.createStatement().execute(original);
        migrated.createStatement().addBatch(original);
        migrated.prepareStatement(original);
        migrated.prepareCall(original);
        verify(statement).execute(expected);
        verify(statement).addBatch(expected);
        verify(raw).prepareStatement(expected);
        verify(raw).prepareCall(expected);
        // Normal Inventory connections remain the original datasource, without adaptation.
        source.getConnection().createStatement().execute(original);
        verify(statement).execute(original);
        migrated.close();
        verify(raw).close();
    }

    @Test
    void mariaDbAndNonMysqlConnectionsAreUnchanged() throws Exception {
        for (String engine : new String[] {"MariaDB", "H2", "MySQL"}) {
            DataSource source = mock(DataSource.class);
            Connection raw = mock(Connection.class);
            DatabaseMetaData meta = mock(DatabaseMetaData.class);
            when(source.getConnection()).thenReturn(raw);
            when(raw.getMetaData()).thenReturn(meta);
            when(meta.getDatabaseProductName()).thenReturn(engine);
            when(meta.getDatabaseProductVersion()).thenReturn("MySQL".equals(engine) ? "11.4.8-MariaDB" : "11.4.8");
            assertThat(new InventoryFlywayDataSource(source).getConnection()).isSameAs(raw);
        }
    }
}
