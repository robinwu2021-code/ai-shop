package ai.neargo.shop.printing.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.print.api.PrintDocumentCompiler;
import ai.neargo.shop.print.api.PrintExportFacade;
import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintLayoutEngine;
import ai.neargo.shop.print.api.PrintQueryService;
import ai.neargo.shop.print.api.PrintTemplateResolver;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.BatchMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.PrinterMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RouteCatalogMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.ScenePolicyMapper;
import ai.neargo.shop.printing.center.layout.LayoutProfileRegistry;
import ai.neargo.shop.printing.center.monitor.PrintAlertNotifier;
import ai.neargo.shop.printing.center.operation.PrintOperationService;
import ai.neargo.shop.printing.center.service.OriginalTicketStateResolver;
import ai.neargo.shop.printing.center.service.impl.DefaultPrintFacade;
import ai.neargo.shop.printing.center.source.PrintSourceRegistry;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import ai.neargo.shop.printing.center.template.PrintRouteMatcher;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;
import ai.neargo.shop.spi.printing.PrintSourceFactsPort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 打印模块迁移 {@code db/print}（TDD-打印模块迁移与受阻原因码列宽）：在真 MySQL、默认严格模式上建库并写最长的受阻原因码。 */
class PrintSchemaMysqlTest {
    /** 会写进打印请求的最长原因码（40 位），来自门店交易库冻结的退款小票事实。 */
    private static final String LONGEST = "print.sourceRefundCompositionUnsupported";

    @Test
    void aBlockedRequestKeepsTheLongestBlockCode() {
        onEmptyDatabase((ds, db) -> {
            PrintSchemaConfig.migrate(ds, "classpath:db/print");
            assertThat(db.queryForObject("SELECT @@sql_mode", String.class)).contains("STRICT_TRANS_TABLES");
            db.update("INSERT INTO prn_scene_policy (tenant_no, entity_no, store_no, policy_no, scene, enabled, trigger_types,"
                    + " max_retry_count, stale_after_seconds, output_options, updated_at) VALUES ('MAIN', 'E1', 'S1', 'PP1',"
                    + " 'REFUND_RECEIPT', 1, '[\"REFUND_CONFIRMED\"]', 3, 600,"
                    + " '{\"pdfEnabled\":false,\"pdfProfile\":\"ORIGINAL_ROLL\"}', '2026-01-01 00:00:00')");
            var json = new PrintJsonCodec();
            var scenes = new PrintSceneRegistry(json);
            var payload = json.freeze(scenes.require("REFUND_RECEIPT").example());
            var ref = new PrintFactRef("MAIN", "E1", "S1", "REFUND", "PF1", "1", "REFUND_RECEIPT", payload.sha256());
            var source = mock(PrintSourceFactsPort.class);
            when(source.sourceTypes()).thenReturn(Set.of("REFUND"));
            when(source.snapshot(ref)).thenReturn(new PrintFact(ref, "O1", "SO1", "REFUND_CONFIRMED", "AS1",
                    Instant.parse("2026-12-22T00:00:00Z"), 1, payload, Printability.BLOCKED, LONGEST, List.of(LONGEST)));

            var submission = facade(ds, source, scenes, json).onFact(ref);

            assertThat(db.queryForMap("SELECT request_no, status, block_code FROM prn_request"))
                    .containsEntry("request_no", submission.requestNo())
                    .containsEntry("status", "BLOCKED").containsEntry("block_code", LONGEST);
        });
    }

    @Test
    void anEmptyDatabaseIsBuiltFromV1() {
        onEmptyDatabase((ds, db) -> {
            assertThat(PrintSchemaConfig.migrate(ds, "classpath:db/print")).isEqualTo(2);
            assertThat(db.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()"
                    + " AND table_name <> 'prn_flyway_history' ORDER BY table_name", String.class))
                    .containsExactly("prn_agent", "prn_attempt", "prn_batch", "prn_device_log", "prn_job", "prn_printer",
                            "prn_request", "prn_route_catalog", "prn_scene_policy", "prn_template_catalog");
        });
    }

    @Test
    void anExistingDatabaseIsBaselinedAndOnlyWidened() {
        onEmptyDatabase((ds, db) -> {
            db.execute("CREATE TABLE prn_request (id bigint unsigned NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                    + " request_no varchar(32) DEFAULT NULL, block_code varchar(32) DEFAULT NULL)");
            db.update("INSERT INTO prn_request (request_no, block_code) VALUES ('PR1', 'print.routeMissing'), ('PR2', NULL)");

            assertThat(PrintSchemaConfig.migrate(ds, "classpath:db/print")).as("只跑 V2").isEqualTo(1);

            assertThat(db.queryForObject("SELECT CONCAT(column_type, '|', is_nullable) FROM information_schema.columns"
                    + " WHERE table_schema = DATABASE() AND table_name = 'prn_request' AND column_name = 'block_code'",
                    String.class)).isEqualTo("varchar(64)|YES");
            assertThat(db.queryForList("SELECT CONCAT(id, request_no, IFNULL(block_code, '-')) FROM prn_request ORDER BY id",
                    String.class)).containsExactly("1PR1print.routeMissing", "2PR2-");
            assertThat(db.queryForObject("SELECT type FROM prn_flyway_history WHERE version = '1'", String.class))
                    .isEqualTo("BASELINE");
        });
    }

    @Test
    void theSwitchIsOffUnlessTurnedOn() {
        onEmptyDatabase((ds, db) -> {
            @SuppressWarnings("unchecked")
            ObjectProvider<DataSource> print = mock(ObjectProvider.class);
            when(print.getIfAvailable()).thenReturn(ds);
            var config = new PrintSchemaConfig();
            assertThat(config.printFlyway(print, false, "classpath:db/print").applied()).isZero();
            assertThat(tables(db)).isZero();
            assertThat(config.printFlyway(print, true, "classpath:db/print").applied()).isEqualTo(2);
            assertThat(tables(db)).isEqualTo(11);
        });
    }

    private static DefaultPrintFacade facade(DataSource ds, PrintSourceFactsPort source, PrintSceneRegistry scenes,
            PrintJsonCodec json) {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        for (Class<?> mapper : List.of(RequestMapper.class, BatchMapper.class, JobMapper.class, ScenePolicyMapper.class))
            configuration.addMapper(mapper);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(configuration);
        SqlSessionTemplate session;
        try {
            session = new SqlSessionTemplate(factory.getObject());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new DefaultPrintFacade(new PrintSourceRegistry(List.of(source)), scenes, json, mock(PrintOperationService.class),
                session.getMapper(RequestMapper.class), session.getMapper(BatchMapper.class), session.getMapper(JobMapper.class),
                session.getMapper(ScenePolicyMapper.class), mock(RouteCatalogMapper.class), mock(PrinterMapper.class),
                mock(PrintRouteMatcher.class), mock(PrintTemplateResolver.class), mock(PrintDocumentCompiler.class),
                mock(PrintLayoutEngine.class), mock(LayoutProfileRegistry.class), mock(PrintQueryService.class),
                mock(PrintExportFacade.class), mock(PrintAlertNotifier.class), mock(OriginalTicketStateResolver.class));
    }

    private static int tables(JdbcTemplate db) {
        return db.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()", Integer.class);
    }

    /** 本机临时 MySQL 上建一个随机名字的库，跑完删掉；没配环境变量就跳过。 */
    private static void onEmptyDatabase(BiConsumer<DataSource, JdbcTemplate> body) {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        var root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        String schema = "print_fw_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        try {
            var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
            body.accept(ds, new JdbcTemplate(ds));
        } finally {
            root.execute("DROP DATABASE IF EXISTS " + schema);
        }
    }
}
