package ai.neargo.shop.printing.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 打印模块的迁移序列 {@code db/print}（平台服务库 n_service 的 prn_* 表），历史表 {@code prn_flyway_history}
 * （TDD-打印模块迁移与受阻原因码列宽；用户 2026-12-10「建库只认模块 Flyway」）。
 *
 * <p>V1 是基线（= 当天的设计 DDL）。存量库没有历史表时 {@code baselineOnMigrate} 把它记作 V1、不执行，只跑 V2 起的迁移；
 * 空库从 V1 建起。{@code shop.print.flyway.enabled} 默认关：应用账号没有 DDL 权限的环境由有建表权限的账号执行。
 * 返回类型不是 {@code Flyway}：容器里出现 Flyway bean，平台迁移会整体不跑（{@code ArchitectureTest#noBeanMayExposeFlyway}）。
 */
@Configuration(proxyBeanMethods = false)
public class PrintSchemaConfig {

    static final String HISTORY_TABLE = "prn_flyway_history";

    /** 打印迁移跑完的凭据。 */
    public record PrintMigrated(String historyTable, int applied) {}

    @Bean
    PrintMigrated printFlyway(@Qualifier(ModuleDataSources.PRINT_DATA_SOURCE) ObjectProvider<DataSource> print,
            @Value("${shop.print.flyway.enabled:false}") boolean enabled,
            @Value("${shop.print.flyway.locations:classpath:db/print}") String locations) {
        DataSource ds = print.getIfAvailable();
        if (!enabled || ds == null) return new PrintMigrated(HISTORY_TABLE, 0);
        return new PrintMigrated(HISTORY_TABLE, migrate(ds, locations));
    }

    static int migrate(DataSource ds, String locations) {
        return Flyway.configure()
                .dataSource(ds)
                .locations(locations.split(","))
                .table(HISTORY_TABLE)
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load()
                .migrate().migrationsExecuted;
    }
}
