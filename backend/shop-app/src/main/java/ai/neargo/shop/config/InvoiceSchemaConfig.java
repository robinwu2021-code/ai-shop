package ai.neargo.shop.config;

import ai.neargo.shop.common.config.ModuleDataSources;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.context.annotation.Configuration;

/**
 * 发票域（ADR-063）的**独立迁移序列**，历史表 {@code ivc_flyway_history}，迁移号从 V1 起 —— 主序列有十几个会话
 * 并行抢号，本分支与 main 已差几十号。序列分两个目录：
 * <ul>
 *   <li>{@code db/invoice}：发票自己的 {@code ivc_*} 表；</li>
 *   <li>{@code db/invoice-platform}：改平台表的三个脚本（V2 给内置角色追加 {@code biz:invoice:*}、V10/V14 运营菜单）。</li>
 * </ul>
 *
 * <p>两种形态（台湾 Q4，2026-12-06 用户定：表结构以 {@code db/invoice} 为准）：
 * <ul>
 *   <li><b>共用主库</b>（{@code shop.modules.invoice.datasource} 未配）：两个目录按版本号合成一条序列跑在主库上，
 *       与拆目录前逐字节相同（版本号、文件内容都没变，已应用的库校验照过）；排在平台迁移之后（V2 要改 {@code mch_role}），
 *       平台迁移没启用的切片测试里跟着不跑。</li>
 *   <li><b>独立库</b>（绑到具名数据源，如 {@code n_service}）：只跑 {@code db/invoice}，落在发票模块自己的数据源上；
 *       平台那三个脚本不跑 —— 新平台库 n_base 的功能点与角色权限已由平台自己的种子提供（n_base 的 {@code mch_role}
 *       没有 {@code perms} 列，脚本本来也跑不了）。独立库不依赖平台迁移开关，由 {@code shop.invoice.flyway.enabled} 单独控制。</li>
 * </ul>
 *
 * <p>写法与 {@code PayDataSourceConfig#payFlyway} 相同：返回类型不是 {@code Flyway}（否则平台迁移整体不跑，
 * {@code ArchitectureTest#noBeanMayExposeFlyway}）。
 */
@Configuration
@ConditionalOnResource(resources = "classpath:db/invoice")   // 打包排除发票模块时整段不装（TDD-发票模块 §17）
public class InvoiceSchemaConfig {

    static final String HISTORY_TABLE = "ivc_flyway_history";
    static final String OWN = "classpath:db/invoice";
    static final String PLATFORM = "classpath:db/invoice-platform";

    /** 发票迁移跑完的凭据。 */
    public record InvoiceMigrated(String historyTable, int applied) {}

    @Bean
    InvoiceMigrated invoiceFlyway(@Qualifier(ModuleDataSources.INVOICE_DATA_SOURCE) DataSource ds,
            ObjectProvider<FlywayMigrationInitializer> platformFlyway,
            @Value("${shop.invoice.flyway.enabled:true}") boolean enabled,
            @Value("${shop.modules.invoice.datasource:}") String bound,
            @Value("${shop.invoice.flyway.locations:}") String locations) {
        boolean dedicated = !bound.isBlank();
        if (!enabled || !dedicated && platformFlyway.getIfAvailable() == null) return new InvoiceMigrated(HISTORY_TABLE, 0);
        return new InvoiceMigrated(HISTORY_TABLE, migrate(ds, locations.isBlank() ? locations(dedicated) : locations));
    }

    /** 共用主库跑两个目录；独立库只跑发票自己的表。 */
    static String locations(boolean dedicated) {
        return dedicated ? OWN : OWN + "," + PLATFORM;
    }

    static int migrate(DataSource ds, String locations) {
        return Flyway.configure()
                .dataSource(ds)
                .locations(locations.split(","))
                .table(HISTORY_TABLE)
                .baselineOnMigrate(true)
                .baselineVersion("0")
                .load()
                .migrate().migrationsExecuted;
    }
}
