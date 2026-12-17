package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 门店交易库 n_trade 的模块迁移序列 {@code db/n_trade}（在 shop-core 里），历史表 {@code ord_flyway_history}
 * （TDD-扫码付款与退款统一 FW-1；用户 2026-12-16「数据库统一通过 Flyway」）。
 *
 * <p>V1 是基线（= 当天的设计 DDL）。存量库没有历史表时 {@code baselineOnMigrate} 把它记作 V1、不执行，
 * 只跑 V2 起的迁移；空库从 V1 建起。迁移只由一个持有者跑：{@code shop.trade.flyway.enabled} 默认关，
 * 166 一类应用账号没有 DDL 权限的环境由 root 执行。返回类型不是 {@code Flyway}（理由同 {@link InvoiceSchemaConfig}）。
 */
@Configuration
public class TradeSchemaConfig {

    static final String HISTORY_TABLE = "ord_flyway_history";

    /** 交易库迁移跑完的凭据。 */
    public record TradeMigrated(String historyTable, int applied) {}

    @Bean
    TradeMigrated tradeFlyway(@Qualifier(ModuleDataSources.TRADE_DATA_SOURCE) ObjectProvider<DataSource> trade,
            @Value("${shop.trade.flyway.enabled:false}") boolean enabled,
            @Value("${shop.trade.flyway.locations:classpath:db/n_trade}") String locations) {
        DataSource ds = trade.getIfAvailable();
        if (!enabled || ds == null) return new TradeMigrated(HISTORY_TABLE, 0);
        return new TradeMigrated(HISTORY_TABLE, migrate(ds, locations));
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
