package ai.neargo.secret.boot;

import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 密钥库迁移只由一个持有者负责（ADR-069 第 5 条）：开了 {@code neargo.secret.flyway.enabled} 的进程跑
 * {@code db/secret}（历史表 {@code sec_flyway_history}），其余进程只校验表结构，对不上就拒绝启动。
 */
final class SecretSchema {

    static final String HISTORY_TABLE = "sec_flyway_history";

    /** 迁移或校验完成的凭据：MyBatis 工厂依赖它，于是 Mapper 第一次查询前表一定在 */
    record Ready(String historyTable, int applied) {
    }

    private SecretSchema() {
    }

    static Ready migrateOrVerify(DataSource ds, boolean migrate, String locations) {
        if (migrate) {
            Flyway flyway = Flyway.configure()
                    .dataSource(ds)
                    .locations(locations.split(","))
                    .table(HISTORY_TABLE)
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .load();
            return new Ready(HISTORY_TABLE, flyway.migrate().migrationsExecuted);
        }
        verify(ds);
        return new Ready(HISTORY_TABLE, 0);
    }

    /** 探最新一版表结构里才有的列：表不在或过旧都会报语法错 */
    static void verify(DataSource ds) {
        try {
            new JdbcTemplate(ds).queryForList("""
                    SELECT material_digest, credential_key, label, scope FROM sec_key_version WHERE 1 = 0
                    """);
        } catch (DataAccessException missing) {
            throw new IllegalStateException("The secret store lacks the current sec_* schema. Run the db/secret "
                    + "migrations on it first (as root where the application account has no DDL), or set "
                    + "neargo.secret.flyway.enabled=true on the single migration owner.", missing);
        }
    }
}
