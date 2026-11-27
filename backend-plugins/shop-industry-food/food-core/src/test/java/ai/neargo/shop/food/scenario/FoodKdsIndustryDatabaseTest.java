package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.config.ModuleDataSourceRegistrar;
import ai.neargo.shop.food.config.FoodKdsAutoConfiguration;
import ai.neargo.shop.food.dto.FoodKdsContracts.EventDraft;
import ai.neargo.shop.food.dto.FoodKdsContracts.EventVO;
import ai.neargo.shop.food.dto.FoodKdsContracts.GrantReq;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.ControlReq;
import ai.neargo.shop.food.dto.FoodStationRuntimeContracts.VoiceReceipt;
import ai.neargo.shop.food.dto.StationContracts.CreateStationReq;
import ai.neargo.shop.food.dto.StationContracts.ReplaceStationRoutesReq;
import ai.neargo.shop.food.dto.StationContracts.StationRouteInput;
import ai.neargo.shop.food.dto.StationContracts.UpdateStationReq;
import ai.neargo.shop.food.service.FoodKdsService;
import ai.neargo.shop.food.service.FoodStationRuntimeService;
import ai.neargo.shop.food.service.StationService;
import ai.neargo.shop.spi.printing.PrintPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusProperties;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
class FoodKdsIndustryDatabaseTest {
    @Test
    void writesStationCatalogAndRunsKdsWithOnlyTheIndustrySchemaAccessible() throws Exception {
        String adminUrl = System.getenv("FOOD_TEST_JDBC_URL");
        assertThat(adminUrl).matches("jdbc:mysql://127\\.0\\.0\\.1:3308/mysql");
        String base = adminUrl.substring(0, adminUrl.lastIndexOf('/') + 1);
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String schema = "n_industry_kds_" + suffix;
        String user = "kds_it_" + suffix;
        String password = UUID.randomUUID().toString();
        String account = "'" + user + "'@'127.0.0.1'";
        String options = "?sslMode=DISABLED&allowPublicKeyRetrieval=true";
        var admin = new JdbcTemplate(new DriverManagerDataSource(adminUrl + options,
                System.getenv("FOOD_TEST_DB_USER"), System.getenv("FOOD_TEST_DB_PASSWORD")));
        try {
            admin.execute("CREATE DATABASE " + schema);
            var fixture = new DriverManagerDataSource(base + schema + options,
                    System.getenv("FOOD_TEST_DB_USER"), System.getenv("FOOD_TEST_DB_PASSWORD"));
            loadIndustrySchema(fixture);
            var sql = new JdbcTemplate(fixture);
            sql.update("INSERT INTO fnb_store_policy (entity_no,store_no,policy_no,timezone,cutover_minute,"
                    + "effective_from,pay_policy,capabilities,settings,created_at,updated_at,created_by,updated_by)"
                    + " VALUES ('E','S','P','UTC',0,NOW(),'POSTPAY','[]','{}',NOW(),NOW(),'QA','QA')");
            admin.execute("CREATE USER " + account + " IDENTIFIED BY '" + password + "'");
            admin.execute("GRANT SELECT, INSERT, UPDATE ON " + schema + ".* TO " + account);
            var denied = new DriverManagerDataSource(base + "ai_shop_ume" + options, user, password);
            assertThatThrownBy(() -> {
                try (var connection = denied.getConnection()) {
                    connection.getMetaData();
                }
            }).isInstanceOf(SQLException.class);

            PrintPort printing = mock(PrintPort.class);
            when(printing.configuration(any())).thenReturn(new PrintPort.Configuration(
                    List.of(new PrintPort.DeviceVO("D", "V", "LAN", "BRIDGE", "ACTIVE", "{}", null, true, 1)),
                    List.of(), List.of()));
            var catalog = mock(GoodsCatalogQueryPort.class);
            when(catalog.getSku("E", "S", "SKU")).thenAnswer(invocation -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return new GoodsCatalogQueryPort.SkuIdentityFact("SKU", "G", "E", "S", 0);
            });
            var runner = new ApplicationContextRunner()
                    .withUserConfiguration(DataSources.class)
                    .withConfiguration(AutoConfigurations.of(FoodKdsAutoConfiguration.class))
                    .withBean(PrintPort.class, () -> printing)
                    .withBean(MybatisPlusProperties.class)
                    .withBean(GoodsCatalogQueryPort.class, () -> catalog)
                    .withBean(AuditMetaObjectHandler.class)
                    .withBean(MybatisPlusInterceptor.class, () -> {
                        var interceptor = new MybatisPlusInterceptor();
                        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
                        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());
                        return interceptor;
                    })
                    .withBean(ObjectMapper.class, () -> JsonMapper.builder().build())
                    .withPropertyValues(
                            "shop.food.enabled=true",
                            "shop.food.kds.datasource=kds-industry",
                            "shop.food.kds.station-catalog-enabled=true",
                            "shop.datasources.kds-industry.url=" + base + schema + options,
                            "shop.datasources.kds-industry.username=" + user,
                            "shop.datasources.kds-industry.password=" + password);
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean("dataSource");
                var kds = context.getBean(FoodKdsService.class);
                var runtime = context.getBean(FoodStationRuntimeService.class);
                var stations = context.getBean(StationService.class);
                var create = new CreateStationReq("Hot", "HOT");
                var created = stations.createStation("E", "S", "QA", create, "create");
                assertThat(stations.createStation("E", "S", "QA", create, "create")).isEqualTo(created);
                String station = created.configNo();
                verifyStationRoutingTransaction(stations, sql, station);
                assertThat(stations.updateStation("E", "S", station, "QA",
                        new UpdateStationReq(0L, "Hot line", "HOT", true), "update").version()).isEqualTo(1L);
                assertThat(stations.listStations("E", "S", 1, 20).records())
                        .singleElement().satisfies(row -> assertThat(row.name()).isEqualTo("Hot line"));
                var grant = kds.grant("E", "S", "QA", new GrantReq("D", "BRIDGE", List.of(station), 3600), "grant");
                assertThat(kds.grant("E", "S", "QA", new GrantReq("D", "BRIDGE", List.of(station), 3600), "grant"))
                        .isEqualTo(grant);
                var event = new EventDraft("E1", "E", "S", station, "KITCHEN_ACTION", "TASK", 1, "{}", Instant.now().toString());
                new TransactionTemplate(context.getBean("kds-industryTxManager", PlatformTransactionManager.class))
                        .executeWithoutResult(status -> {
                            kds.append(event);
                            status.setRollbackOnly();
                        });
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_kds_event", Long.class)).isZero();
                kds.append(event);
                kds.append(event);
                assertThat(sql.queryForObject("SELECT sequence_no FROM fnb_kds_event WHERE event_no='E1'", Long.class))
                        .isEqualTo(1L);
                runtime.control("E", "S", "QA", station, new ControlReq(0, "PAUSE", "hold", null, null), "pause");
                assertThat(runtime.state("E", "S", station).status()).isEqualTo("PAUSED");
                runtime.control("E", "S", "QA", station, new ControlReq(1, "CALL", "ready", "D", "A12"), "call");
                var claim = runtime.claim("E", "S", "BRIDGE", grant.subscriptionNo());
                var receipt = new VoiceReceipt(claim.commandNo(), claim.leaseToken(), "PLAYED", "OK");
                var result = runtime.acknowledge("E", "S", "BRIDGE", grant.subscriptionNo(), receipt);
                assertThat(runtime.acknowledge("E", "S", "BRIDGE", grant.subscriptionNo(), receipt)).isEqualTo(result);
                assertThatThrownBy(() -> runtime.state("E", "OTHER", station)).isInstanceOf(RuntimeException.class);
                assertThat(kds.replay("E", "S", "BRIDGE", grant.subscriptionNo(), 0, 100).events())
                        .filteredOn(item -> item.eventNo().equals("E1")).extracting(EventVO::eventNo).containsExactly("E1");
            });
            runner.run(context -> {
                assertThat(context).hasNotFailed();
                var stations = context.getBean(StationService.class);
                String station = stations.listStations("E", "S", 1, 20).records().getFirst().configNo();
                assertThat(stations.getStation("E", "S", station).config().name()).isEqualTo("Hot line");
                assertThat(stations.getRoutes("E", "S", "SKU").version()).isEqualTo(2L);
                assertThat(context.getBean(FoodStationRuntimeService.class).state("E", "S", station).status())
                        .isEqualTo("PAUSED");
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_kds_event WHERE event_no='E1'", Long.class))
                        .isOne();
            });
            runner.withPropertyValues("shop.food.station-publication-enabled=true")
                    .run(context -> assertThat(context).getFailure().hasStackTraceContaining("disabled station publication"));
            sql.execute("ALTER TABLE sys_idempotent DROP INDEX uk_key_endpoint");
            runner.run(context -> assertThat(context).getFailure()
                    .hasStackTraceContaining("sys_idempotent.unique(idem_key,endpoint)"));
            sql.execute("ALTER TABLE fnb_kds_event DROP INDEX uk_kds_sequence");
            runner.run(context -> assertThat(context).getFailure()
                    .hasStackTraceContaining("fnb_kds_event.unique(entity_no,store_no,sequence_no)"));
        } finally {
            admin.execute("DROP USER IF EXISTS " + account);
            admin.execute("DROP DATABASE IF EXISTS " + schema);
        }
    }

    private static void verifyStationRoutingTransaction(StationService stations, JdbcTemplate sql, String station) {
        var route = new ReplaceStationRoutesReq(0L, List.of(new StationRouteInput(station, "MAKE")));
        var routed = stations.replaceRoutes("E", "S", "SKU", "QA", route, "route");
        assertThat(stations.replaceRoutes("E", "S", "SKU", "QA", route, "route")).isEqualTo(routed);
        assertThat(routed.version()).isEqualTo(1L);
        var clear = new ReplaceStationRoutesReq(1L, List.of());
        sql.execute("CREATE TRIGGER fail_station_audit AFTER INSERT ON fnb_action_log FOR EACH ROW "
                + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='station audit failed'");
        try {
            assertThatThrownBy(() -> stations.replaceRoutes("E", "S", "SKU", "QA", clear, "clear"))
                    .isInstanceOf(DataAccessException.class).hasStackTraceContaining("station audit failed");
            assertThat(stations.getRoutes("E", "S", "SKU").routes()).containsExactlyElementsOf(route.routes());
            assertThat(stations.getRoutes("E", "S", "SKU").version()).isEqualTo(1L);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_action_log", Long.class)).isEqualTo(2L);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_idempotent", Long.class)).isEqualTo(2L);
        } finally {
            sql.execute("DROP TRIGGER fail_station_audit");
        }
        assertThat(stations.replaceRoutes("E", "S", "SKU", "QA", clear, "clear").version()).isEqualTo(2L);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM fnb_action_log", Long.class)).isEqualTo(3L);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_idempotent", Long.class)).isEqualTo(3L);
    }

    private static void loadIndustrySchema(DriverManagerDataSource source) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (!Files.isRegularFile(root.resolve("deploy/ume/food-kds-cutover/01-industry-kds.sql"))) {
            root = root.getParent();
            if (root == null) throw new IllegalStateException("Cannot find the repository industry schema");
        }
        String ddl = Files.readString(root.resolve("docs/technical/design/schema/ddl/06-n_industry.sql"));
        var tables = Pattern.compile("CREATE TABLE `(?:fnb_station|fnb_kds_event|fnb_kds_subscription)` \\(.*?;(?=\\R)",
                Pattern.DOTALL).matcher(ddl);
        StringBuilder selected = new StringBuilder();
        while (tables.find()) selected.append(tables.group()).append('\n');
        assertThat(selected.toString()).contains("fnb_station", "fnb_kds_event", "fnb_kds_subscription");
        selected.append(Files.readString(root.resolve("deploy/ume/food-kds-cutover/01-industry-kds.sql")));
        selected.append(Files.readString(root.resolve("deploy/ume/food-kds-cutover/03-industry-station-catalog.sql")));
        new ResourceDatabasePopulator(new ByteArrayResource(selected.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .execute(source);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(ModuleDataSourceRegistrar.class)
    static class DataSources {}
}
