package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** Original frozen migrations, native MySQL9, and a test-owned disposable schema. */
@EnabledIfEnvironmentVariable(named = "FLYWAY_MYSQL9_URL", matches = "jdbc:mysql://127\\.0\\.0\\.1:3308/\\?.*")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FlywayMysql9DialectNativeTest {
    private final String schema = "flyway_mysql9_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate admin;
    private DriverManagerDataSource original;
    private JdbcTemplate sql;

    @BeforeAll
    void migrateOriginalFrozenChainThroughConditionalIndexDdl() {
        String url = System.getenv("FLYWAY_MYSQL9_URL");
        String user = System.getenv("FLYWAY_MYSQL9_USER");
        String password = System.getenv("FLYWAY_MYSQL9_PASSWORD");
        admin = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        assertThat(admin.queryForObject("SELECT VERSION()", String.class)).startsWith("9.");
        admin.execute("CREATE DATABASE " + schema + " CHARACTER SET utf8mb4");
        original = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
        var config = Flyway.configure().dataSource(original).locations("classpath:db/migration").target("18");
        new FlywayDialectConfig().migrationDialect().customize(config);
        var flyway = config.load();
        flyway.migrate();
        assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
        sql = new JdbcTemplate(original);
    }

    @Test
    void frozenBaselineAndConditionalIndexMigrationExecuteAndRepeatWithOriginalChecksums() {
        assertThat(sql.queryForObject("SELECT MAX(CAST(version AS UNSIGNED)) FROM flyway_schema_history", Integer.class)).isEqualTo(18);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM flyway_schema_history WHERE success=0", Integer.class)).isZero();
        var wire = new FlywayMariaDbDialectDataSource(original);
        new ResourceDatabasePopulator(new FileSystemResource("src/main/resources/db/migration/V18__store_role_multi.sql")).execute(wire);
        assertThat(sql.queryForList("SELECT column_name FROM information_schema.statistics WHERE table_schema=? AND table_name='mch_store_role' AND index_name='uk_store_role' ORDER BY seq_in_index", String.class, schema))
                .containsExactly("mch_account_no", "store_no", "role");
        assertThat(sql.queryForObject("SELECT table_collation FROM information_schema.tables WHERE table_schema=? AND table_name='mch_store_role'", String.class, schema))
                .isEqualTo(sql.queryForObject("SELECT @@collation_database", String.class));
    }

    @Test
    void conditionalMultiColumnDdlPreservesExistingColumnsAndQuotedCommaValues() throws Exception {
        sql.execute("CREATE TABLE dialect_repeat(tenant_no INT, entity_no INT, barcode VARCHAR(20))");
        sql.execute("INSERT INTO dialect_repeat VALUES(1,1,'retain,me')");
        // Replay V252 twice with one pre-existing column, nested commas and a quoted comma.
        var source = new FileSystemResource("src/main/resources/db/migration/V252__sku_external_identity.sql");
        var ddl = source.getContentAsString(java.nio.charset.StandardCharsets.UTF_8)
                .replace("prd_sku", "dialect_repeat")
                .replace("sale_unit VARCHAR(16)", "sale_unit DECIMAL(12,2)")
                .replace("计量单位（件/斤/kg/份）。称重品与计件品的分界", "a,b");
        var script = new ResourceDatabasePopulator(new org.springframework.core.io.ByteArrayResource(
                ddl.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var wire = new FlywayMariaDbDialectDataSource(original);
        script.execute(wire);
        script.execute(wire);
        sql.update("UPDATE dialect_repeat SET merchant_sku_code='unique'");
        assertThatThrownBy(() -> sql.execute("INSERT INTO dialect_repeat(tenant_no,entity_no,merchant_sku_code) VALUES(1,1,'unique')"))
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(sql.queryForObject("SELECT barcode FROM dialect_repeat", String.class)).isEqualTo("retain,me");
        assertThat(sql.queryForObject("SELECT character_maximum_length FROM information_schema.columns WHERE table_schema=? AND table_name='dialect_repeat' AND column_name='barcode'", Integer.class, schema)).isEqualTo(20);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=? AND table_name='dialect_repeat'", Integer.class, schema)).isEqualTo(5);
        assertThat(sql.queryForObject("SELECT column_comment FROM information_schema.columns WHERE table_schema=? AND table_name='dialect_repeat' AND numeric_precision=12 AND numeric_scale=2", String.class, schema)).isEqualTo("a,b");
    }

    @AfterAll
    void dropOnlyOwnedSchema() {
        if (admin != null) admin.execute("DROP DATABASE IF EXISTS " + schema);
    }
}
