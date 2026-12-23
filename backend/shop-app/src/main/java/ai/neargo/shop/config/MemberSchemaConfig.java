package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * 会员营销库 n_member 的模块迁移序列 {@code db/n_member}（在 shop-core 里），历史表 {@code mbr_flyway_history}，
 * 规则同 {@link TradeSchemaConfig}：存量库只记基线 V1、不执行；空库从 V1 建起；默认关，没有改表权限的环境由 root 执行。
 * 没单独绑会员营销库时句柄就是主库，不在主库上建这套表。
 */
@Configuration
public class MemberSchemaConfig {

    static final String HISTORY_TABLE = "mbr_flyway_history";
    static final String LOCATION = "classpath:db/n_member";

    /** 会员营销库迁移跑完的凭据。 */
    public record MemberMigrated(String historyTable, int applied) {}

    @Bean
    MemberMigrated memberFlyway(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource member, Environment env,
            @Value("${shop.member-marketing.flyway.enabled:false}") boolean enabled) {
        boolean bound = env.containsProperty(ModuleDataSources.MEMBER_MARKETING_BINDING);
        return new MemberMigrated(HISTORY_TABLE, enabled && bound ? migrate(member) : 0);
    }

    static int migrate(DataSource ds) {
        return Flyway.configure()
                .dataSource(ds)
                .locations(LOCATION)
                .table(HISTORY_TABLE)
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load()
                .migrate().migrationsExecuted;
    }
}
