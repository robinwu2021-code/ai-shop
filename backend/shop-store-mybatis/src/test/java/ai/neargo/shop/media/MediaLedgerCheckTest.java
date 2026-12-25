package ai.neargo.shop.media;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.MediaTableMapper;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** TDD-图片记账换到服务库 AC4：绑错库、缺列，启动就失败，并说清要配哪个键。 */
class MediaLedgerCheckTest {

    @Configuration(proxyBeanMethods = false)
    @Import({ModuleDataSourceRegistrar.class, MediaLedgerCheck.class})
    @MapperScan(basePackages = "ai.neargo.shop.media", markerInterface = MediaTableMapper.class,
            sqlSessionFactoryRef = ModuleDataSources.MEDIA_SQL_SESSION_FACTORY)
    static class Media {
    }

    private static final String COLUMNS = "id BIGINT AUTO_INCREMENT PRIMARY KEY, asset_key VARCHAR(255),"
            + " entity_no VARCHAR(32), store_no VARCHAR(32), biz_type VARCHAR(16), bytes BIGINT, width INT, height INT,"
            + " content_type VARCHAR(32), status VARCHAR(10), last_referenced_at DATETIME, last_ref_desc VARCHAR(128),"
            + " marked_at DATETIME, uploaded_by VARCHAR(32), purge_batch_no VARCHAR(32), created_at DATETIME,"
            + " updated_at TIMESTAMP";

    private final String id = UUID.randomUUID().toString().replace("-", "");
    private final String primary = h2("main");
    private final String service = h2("svc");

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PrimaryPersistenceConfiguration.class, Media.class)
            .withPropertyValues("spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.url=" + primary,
                    "spring.datasource.username=sa", "spring.datasource.password=",
                    "mybatis-plus.configuration.map-underscore-to-camel-case=true",
                    "shop.datasources.member.url=" + primary, "shop.datasources.member.username=sa",
                    "shop.modules.member-marketing.datasource=member",
                    "shop.datasources.service.url=" + service, "shop.datasources.service.username=sa",
                    "shop.datasources.service.password=", "shop.datasources.service.driver-class-name=org.h2.Driver");

    private String h2(String name) {
        return "jdbc:h2:mem:media_" + name + "_" + id + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
    }

    private void ledger(String columns) {
        new JdbcTemplate(new DriverManagerDataSource(service, "sa", ""))
                .execute("CREATE TABLE file_media_asset (" + columns + ")");
    }

    @Test
    void boundToTheServiceDatabaseStartsAndEveryStatusFits() {
        ledger(COLUMNS + ", purged_at DATETIME");
        runner.withPropertyValues("shop.modules.media.datasource=service").run(context -> {
            assertThat(context).hasNotFailed();
            var assets = context.getBean(SysMediaAssetMapper.class);
            for (String status : new String[] {SysMediaAsset.PENDING, SysMediaAsset.ACTIVE, SysMediaAsset.RECLAIMABLE,
                    SysMediaAsset.PURGED}) {
                var row = new SysMediaAsset();
                row.setAssetKey("E/S/goods/202612/" + status + ".jpg");
                row.setStatus(status);
                assets.insert(row);
                assertThat(assets.selectById(row.getId()).getStatus()).isEqualTo(status);
            }
        });
    }

    @Test
    void leftOnTheMainDatabaseRefusesToStart() {
        ledger(COLUMNS + ", purged_at DATETIME");
        runner.run(context -> assertThat(context).hasFailed().getFailure()
                .hasStackTraceContaining("shop.modules.media.datasource"));
    }

    @Test
    void missingColumnRefusesToStart() {
        ledger(COLUMNS);
        runner.withPropertyValues("shop.modules.media.datasource=service").run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("file_media_asset"));
    }
}
