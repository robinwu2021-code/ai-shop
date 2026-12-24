package ai.neargo.shop.print.channel;

import ai.neargo.shop.spi.printing.*;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.event.*;
import ai.neargo.shop.print.api.*;
import ai.neargo.shop.print.api.dto.PrintAgentDtos.*;
import ai.neargo.shop.print.api.dto.PrintConfigDtos.*;
import ai.neargo.shop.print.api.dto.PrintDeviceDtos.*;
import ai.neargo.shop.print.api.dto.PrintJobDtos.*;
import ai.neargo.shop.print.api.dto.PrintProtocolDtos.*;
import ai.neargo.shop.printing.center.dispatch.*;
import ai.neargo.shop.printing.center.export.*;
import ai.neargo.shop.printing.center.operation.*;
import ai.neargo.shop.print.core.persistence.entity.PrnJob;
import ai.neargo.shop.print.core.persistence.entity.PrnAttempt;
import ai.neargo.shop.print.core.persistence.entity.*;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.JobMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.AttemptMapper;
import ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.*;
import ai.neargo.shop.printing.center.simulation.*;
import ai.neargo.shop.printing.center.support.*;
import ai.neargo.shop.printing.center.template.PrintSceneRegistry;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;

import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.*;

import tools.jackson.databind.json.JsonMapper;

import java.nio.file.*;
import java.time.*;
import java.util.*;

import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

class PrintDatabaseAcceptanceTest {
    static AnnotationConfigApplicationContext context;
    private static final Map<String, String> previousProperties = new HashMap<>();

    @Configuration
    @EnableTransactionManagement
    @org.springframework.context.annotation.Import(ai.neargo.shop.common.config.ModuleDataSourceRegistrar.class)
    @MapperScan(
            basePackageClasses = {ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.class,
                    SysOutboxMapper.class, ai.neargo.shop.job.cursor.JobCursorMapper.class},
            markerInterface = BaseMapper.class)
    @ComponentScan(
            basePackages = {
                "ai.neargo.shop.printing.center.service",
                "ai.neargo.shop.printing.center.operation",
                "ai.neargo.shop.printing.center.support",
                "ai.neargo.shop.printing.center.template",
                "ai.neargo.shop.printing.center.source",
                "ai.neargo.shop.printing.center.layout",
                "ai.neargo.shop.printing.center.dispatch",
                "ai.neargo.shop.printing.center.export",
                "ai.neargo.shop.printing.center.simulation",
                "ai.neargo.shop.printing.center.monitor",
                "ai.neargo.shop.printing.center.port",
                "ai.neargo.shop.print.channel"
            })
    static class Config {
        /** 打印机凭据进保险库（D4 E6）；用例里用内存保险库，按归属核对。 */
        @Bean
        MemoryVault secretVault() {
            return new MemoryVault();
        }

        @Bean
        MemoryIdempotency idempotency() {
            return new MemoryIdempotency();
        }

        @Bean
        ai.neargo.shop.job.port.JobCursorPortImpl jobCursors(ai.neargo.shop.job.cursor.JobCursorMapper mapper) {
            return new ai.neargo.shop.job.port.JobCursorPortImpl(mapper);
        }

        @Bean
        MemoryAudit audit() {
            return new MemoryAudit();
        }

        @Bean
        FakeSource fakeSource() {
            return new FakeSource();
        }

        @Bean
        FakeCloud fakeCloud() {
            return new FakeCloud();
        }

        @Bean
        DataSource dataSource() {
            var d =
                    new DriverManagerDataSource(
                            System.getProperty(
                                    "print.acceptance.jdbc-url",
                                    "jdbc:h2:mem:printAcceptance;MODE=MySQL;DB_CLOSE_DELAY=-1"),
                            System.getProperty("print.acceptance.jdbc-user", "sa"),
                            System.getProperty("print.acceptance.jdbc-password", ""));
            if (!System.getProperty("print.acceptance.jdbc-url", "jdbc:h2:")
                    .startsWith("jdbc:mysql:"))
                new ResourceDatabasePopulator(new ClassPathResource("print-acceptance-schema.sql"))
                        .execute(d);
            return d;
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource d) {
            return new DataSourceTransactionManager(d);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource d) throws Exception {
            var f = new MybatisSqlSessionFactoryBean();
            f.setDataSource(d);
            var c = new com.baomidou.mybatisplus.core.MybatisConfiguration();
            c.setMapUnderscoreToCamelCase(true);
            var plugins = new com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor();
            plugins.addInnerInterceptor(new com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor());
            c.addInterceptor(plugins);
            f.setConfiguration(c);
            // 与正式环境同一个审计填充：更新时会把 updated_at 换成进程时区的时间
            f.setGlobalConfig(
                    com.baomidou.mybatisplus.core.toolkit.GlobalConfigUtils.defaults()
                            .setBanner(false)
                            .setMetaObjectHandler(new ai.neargo.shop.common.AuditMetaObjectHandler()));
            return f.getObject();
        }

        @Bean
        OutboxEventBus events(SysOutboxMapper mapper, ObjectProvider<OutboxPump> pumps) {
            return new OutboxEventBus(mapper, JsonMapper.builder().build(), pumps);
        }
    }

    @BeforeAll
    static void start() throws Exception {
        for (String key : List.of("shop.print.artifacts.root",
                "shop.print.artifacts.signing-key",
                "spring.datasource.url", "spring.datasource.username",
                "shop.datasources.member.url", "shop.datasources.member.username",
                "shop.modules.member-marketing.datasource")) {
            previousProperties.put(key, System.getProperty(key));
        }
        // 会员营销必须显式绑定（主应用不连支付库）：绑在本用例主库同一位置，沿用主库那组句柄
        String url = System.getProperty("print.acceptance.jdbc-url",
                "jdbc:h2:mem:printAcceptance;MODE=MySQL;DB_CLOSE_DELAY=-1");
        String user = System.getProperty("print.acceptance.jdbc-user", "sa");
        System.setProperty("spring.datasource.url", url);
        System.setProperty("spring.datasource.username", user);
        System.setProperty("shop.datasources.member.url", url);
        System.setProperty("shop.datasources.member.username", user);
        System.setProperty("shop.modules.member-marketing.datasource", "member");
        System.setProperty(
                "shop.print.artifacts.root",
                Files.createTempDirectory("print-acceptance-private").toString());
        System.setProperty(
                "shop.print.artifacts.signing-key",
                Base64.getEncoder().encodeToString(new byte[32]));
        context = new AnnotationConfigApplicationContext(Config.class);
    }

    @AfterAll
    static void stop() {
        try {
            if (context != null) context.close();
        } finally {
            previousProperties.forEach((key, value) -> {
                if (value == null) System.clearProperty(key);
                else System.setProperty(key, value);
            });
            previousProperties.clear();
        }
    }

    PrintActor actor(String key) {
        return new PrintActor(
                "T1",
                "E1",
                "S1",
                "MERCHANT",
                "U1",
                key,
                Set.of(
                        "SOURCE_ORDER_READ",
                        "biz:print:read",
                        "biz:print:simulate",
                        "biz:print:export"));
    }

    static class FakeSource implements PrintSourceFactsPort {
        PrintFact fact;
        boolean blocked;

        public Set<String> scenes() {
            return Set.of("ORDER_PAID", "INVOICE_PROOF", "INVOICE_DETAIL");
        }

        public Set<String> sourceTypes() {
            return Set.of("SUB_ORDER", "INVOICE");
        }

        public PrintFactRef resolveReference(PrintSourceReference r, PrintScope scope) {
            return fact.ref();
        }

        public PrintFact snapshot(PrintFactRef ref) {
            assertEquals(fact.ref(), ref);
            return fact;
        }

        public PrintFactPage scan(PrintFactCursor cursor, int limit) {
            return new PrintFactPage(List.of(fact.ref()), cursor, false);
        }

        public PrintExecutionGuard executionGuard(PrintFactRef ref) {
            if (blocked) {
                return new PrintExecutionGuard(false, GuardDecision.CANCEL_UNSUBMITTED_EXECUTION,
                        ref.bizRevision(), true, "INVOICE_VOIDED");
            }
            return new PrintExecutionGuard(
                    true, GuardDecision.ALLOW_HISTORICAL_RECEIPT, ref.bizRevision(), false, null);
        }
    }

    @Test
    void invoiceDocumentsGenerateWithoutRouteAndKeepTheirFrozenIdentity() throws java.io.IOException {
        var scope = new PrintScope("T5", "E5", "S5");
        var actor = new PrintActor("T5", "E5", "S5", "MERCHANT", "U5", "first-document",
                Set.of("SOURCE_INVOICE_READ", "biz:print:export"));
        var facade = context.getBean(PrintExportFacade.class);
        var queries = context.getBean(PrintQueryService.class);
        var mapper = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper.class);
        var jobs = context.getBean(JobMapper.class);
        var codec = context.getBean(PrintJsonCodec.class);
        var scenes = context.getBean(PrintSceneRegistry.class);
        long initialJobs = jobs.selectCount(null);
        var source = context.getBean(FakeSource.class);
        var prior = source.fact;
        try {
            for (var type : List.of(ExportSourceType.INVOICE_PROOF, ExportSourceType.INVOICE_DETAIL)) {
                String invoiceNo = "IVC-EXAMPLE-" + type.name();
                var payload = codec.freeze(scenes.require(type.name()).example());
                var ref = new PrintFactRef("T5", "E5", "S5", "INVOICE", invoiceNo, "1", type.name(), payload.sha256());
                source.fact = new PrintFact(ref, null, "SUB-DOCUMENT", "INVOICE_ISSUED", invoiceNo, Instant.now(),
                        1, payload, Printability.READY, null, List.of());
                var command = new ExportCommand(scope, new ExportSource(type, invoiceNo, 1),
                        PdfOutputProfile.ORIGINAL_ROLL);
                var result = facade.create(command, proofAction(actor, "generate-" + type));
                assertEquals(result.targetNo(), facade.create(command,
                        proofAction(actor, "another-key-" + type)).targetNo());
                assertEquals("READY", facade.get(result.targetNo(), actor).status());
                assertNotNull(facade.download(result.targetNo(), actor));
                assertTrue(new String(facade.readVerified(result.targetNo(), actor), 0, 5,
                        java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"));
                assertThrows(PrintFailure.class, () -> facade.readVerified(result.targetNo(), actor("other-store")));
                assertThrows(PrintFailure.class, () -> facade.download(result.targetNo(), actor("other-store")));
                assertNotNull(queries.invoiceDeliveryDocumentExpiry(invoiceNo, result.targetNo(), type, actor));
                assertThrows(PrintFailure.class, () -> queries.invoiceDeliveryDocumentExpiry(
                        invoiceNo + "-other", result.targetNo(), type, actor));
                var row = mapper.selectOne(new QueryWrapper<ai.neargo.shop.file.export.FileExport>().eq("export_no", result.targetNo()));
                assertEquals(row.getContentHash(), PrintHashes.sha256(facade.readVerified(result.targetNo(), actor)));
                var sourceSnapshot = codec.read(row.getSourceSnapshot(), PdfRenderInput.class).invoiceDocument();
                assertEquals(ref, sourceSnapshot.fact());
                assertNotNull(sourceSnapshot.templateResolution().sha256());

                source.blocked = true;
                assertThrows(PrintFailure.class, () -> facade.create(command, proofAction(actor, "voided-" + type)));
                assertThrows(PrintFailure.class,
                        () -> queries.invoiceDeliveryDocumentExpiry(invoiceNo, result.targetNo(), type, actor));
                assertNotNull(facade.download(result.targetNo(), actor));
                source.blocked = false;

                var diskFile = Path.of(System.getProperty("shop.print.artifacts.root")).resolve(row.getObjectKey());
                var original = Files.readAllBytes(diskFile);
                var corrupted = original.clone();
                corrupted[corrupted.length - 1] ^= 1;
                try {
                    Files.write(diskFile, corrupted);
                    assertThrows(PrintFailure.class, () -> facade.readVerified(result.targetNo(), actor));
                } finally {
                    Files.write(diskFile, original);
                }
                if (type == ExportSourceType.INVOICE_PROOF) {
                    new JdbcTemplate(context.getBean(DataSource.class)).update(
                            "UPDATE file_export SET renderer_version = '1' WHERE export_no = ?", result.targetNo());
                    var refreshed = facade.create(command, proofAction(actor, "refresh-proof"));
                    assertNotEquals(result.targetNo(), refreshed.targetNo());
                    assertEquals(refreshed.targetNo(), facade.create(command, proofAction(actor, "reuse-proof")).targetNo());
                    assertArrayEquals(original, facade.readVerified(result.targetNo(), actor));
                }
            }
            assertEquals(initialJobs, jobs.selectCount(null));
        } finally {
            source.fact = prior;
            source.blocked = false;
        }
    }

    @Test
    void invoiceOriginalAndReprintKeepSeparateServerArchives() {
        String scene = "INVOICE_PROOF";
        String invoiceNo = "IVC-EXAMPLE";
        var scope = new PrintScope("T4", "E4", "S4");
        var actor = new PrintActor("T4", "E4", "S4", "MERCHANT", "U4", "proof-flow",
                Set.of("SOURCE_INVOICE_READ", "biz:print:export", "biz:print:reprint", "biz:print:resolve"));
        var cloud = context.getBean(FakeCloud.class);
        var devices = context.getBean(PrintDeviceService.class);
        var printer = devices.createPrinter(new CreatePrinterReq("S4", "Invoice proof", 58,
                new Connection("CLOUD", cloud.adapterCode(), "testuser", "INVSN04", null, Map.of(), null,
                        Map.of("user", "testuser", "ukey", "testkey"))), actor).targetNo();
        devices.changeStatus(printer, new ChangeStatusReq(devices.getPrinter(printer, actor).printer().revision(),
                "ACTIVE", "acceptance"), proofAction(actor, "proof-active"));
        var routes = context.getBean(PrintRouteService.class);
        var route = routes.createRoute(new CreateRouteReq("S4", scene), proofAction(actor, "proof-route")).targetNo();
        var version = routes.createRouteVersion(route, new CreateRouteVersionReq(0L,
                List.of(new RouteRule("default", 0, new RoutePredicate(List.of()),
                        List.of(new RouteTarget("main", printer, 1, true,
                                new TemplateSelection(TemplateSelectionMode.SCENE_DEFAULT, "STANDARD_58", null, null)))))),
                proofAction(actor, "proof-route-version")).targetNo();
        // 每行一版：建版本覆盖第 1 版草稿（行版本 0→1），尚无生效版（0）
        routes.publishRoute(route, 1, new PublishRouteReq(1L, 0L), proofAction(actor, "proof-route-publish"));
        context.getBean(PrintScenePolicyService.class).saveScenePolicy(scene, new SaveScenePolicyReq("S4", 0L,
                new Policy(true, false, Set.of(), null, 15, 120, 3, 60, 600, Map.of(),
                        new PrintOutputOptions(false, PdfOutputProfile.ORIGINAL_ROLL))), proofAction(actor, "proof-policy"));
        var codec = context.getBean(PrintJsonCodec.class);
        var frozen = codec.freeze(context.getBean(PrintSceneRegistry.class).require(scene).example());
        var ref = new PrintFactRef("T4", "E4", "S4", "INVOICE", invoiceNo, "1", scene, frozen.sha256());
        var source = context.getBean(FakeSource.class);
        var priorFact = source.fact;
        source.fact = new PrintFact(ref, null, "SUB-INVOICE", "INVOICE_ISSUED", invoiceNo, Instant.now(),
                1, frozen, Printability.READY, null, List.of());
        var facade = context.getBean(PrintFacade.class);
        var queries = context.getBean(PrintQueryService.class);
        try {
            var intent = new PrintIntent(ref, PrintMode.EXISTING_FACT, null);
            var first = facade.submit(intent, actor);
            assertEquals(1, first.jobNos().size());
            assertEquals(1, first.exportNos().size());
            assertEquals(first.jobNos(), facade.submit(intent, actor).jobNos());
            var original = queries.invoiceProofHistory(invoiceNo, 1, 20, actor).jobs().records().getFirst();
            assertEquals("PENDING", original.job().status());
            assertEquals("READY", original.archive().status());
            assertNotNull(original.archive().sha256());
            assertTrue(queries.invoiceProofHistory("IVC-OTHER", 1, 20, actor).jobs().records().isEmpty());
            assertThrows(PrintFailure.class, () -> queries.invoiceProofHistory(invoiceNo, 1, 20, actor("no-invoice-read")));

            var jdbc = new JdbcTemplate(context.getBean(DataSource.class));
            confirmProofJob(scope, original.job().jobNo());
            original = queries.invoiceProofHistory(invoiceNo, 1, 20, actor).jobs().records().getFirst();
            assertEquals("COMPLETED", original.job().status());
            var originalJob = original;
            var reprints = context.getBean(PrintReprintService.class);
            var command = new ReprintReq(original.job().revision(), "customer copy", null, false);
            var copied = reprints.reprint(original.job().jobNo(), command, proofAction(actor, "proof-reprint"));
            assertEquals(copied, reprints.reprint(original.job().jobNo(), command, proofAction(actor, "proof-reprint")));
            var records = queries.invoiceProofHistory(invoiceNo, 1, 20, actor).jobs().records();
            assertEquals(2, records.size());
            var copy = records.getFirst();
            assertEquals(original.job().jobNo(), copy.job().parentJobNo());
            assertEquals("READY", copy.archive().status());
            assertNotEquals(original.archive().sha256(), copy.archive().sha256());
            confirmProofJob(scope, copy.job().jobNo());

            source.blocked = true;
            assertThrows(PrintFailure.class, () ->
                    reprints.reprint(originalJob.job().jobNo(), command, proofAction(actor, "proof-voided")));
            assertNotNull(context.getBean(PrintExportFacade.class).download(copy.archive().exportNo(), actor));
            jdbc.update("UPDATE file_export SET expires_at=? WHERE export_no=?",
                    java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(1), copy.archive().exportNo());
            context.getBean(PrintExportCleanupJob.class).expire(new PrintWorkerBudget(100, Duration.ofSeconds(10), "proof-cleanup"));
            var expired = queries.invoiceProofHistory(invoiceNo, 1, 20, actor).jobs().records().getFirst().archive();
            assertEquals("EXPIRED", expired.status());
            assertEquals(copy.archive().sha256(), expired.sha256());
            assertNotNull(expired.deletedAt());
        } finally {
            source.fact = priorFact;
            source.blocked = false;
        }
    }

    private PrintActor proofAction(PrintActor actor, String key) {
        return new PrintActor(actor.tenantNo(), actor.entityNo(), actor.storeNo(), actor.actorType(),
                actor.actorNo(), key, actor.dataScopes());
    }

    private void confirmProofJob(PrintScope scope, String jobNo) {
        var budget = new PrintWorkerBudget(100, Duration.ofSeconds(10), "proof-acceptance");
        var dispatch = context.getBean(PrintDispatchService.class);
        var receipt = context.getBean(PrintReceiptService.class);
        dispatch.dispatchCloud(budget);
        receipt.applyPending(budget);
        var attempt = context.getBean(AttemptMapper.class).selectOne(new QueryWrapper<PrnAttempt>().eq("attempt_kind","SEND").eq("job_no", jobNo));
        assertNotNull(attempt);
        var codec = context.getBean(PrintJsonCodec.class);
        dispatch.reconcileAttempt(new PrintAttemptRef(scope, attempt.getAttemptNo(), attempt.getProviderScope(),
                attempt.getProviderJobId(), attempt.getCredentialRef(),
                codec.freeze(attempt.getConnectionSnapshot())));
        receipt.applyPending(budget);
    }

    static final class MemoryVault implements ai.neargo.secret.api.SecretVault {
        final Map<Long, byte[]> blobs = new java.util.concurrent.ConcurrentHashMap<>();
        final Map<Long, ai.neargo.secret.api.KeyOwner> owners = new java.util.concurrent.ConcurrentHashMap<>();
        final java.util.concurrent.atomic.AtomicLong ids = new java.util.concurrent.atomic.AtomicLong();

        public ai.neargo.secret.api.SecretRef seal(ai.neargo.secret.api.KeyOwner owner, byte[] plaintext) {
            long id = ids.incrementAndGet();
            blobs.put(id, plaintext.clone());
            owners.put(id, owner);
            return new ai.neargo.secret.api.SecretRef(id);
        }

        public byte[] open(ai.neargo.secret.api.SecretNamespace namespace, ai.neargo.secret.api.SecretRef ref) {
            throw new AssertionError("打印凭据必须按归属打开");
        }

        public byte[] open(ai.neargo.secret.api.KeyOwner expected, ai.neargo.secret.api.SecretRef ref) {
            if (!expected.equals(owners.get(ref.blobId())))
                throw new ai.neargo.secret.api.SecretException(
                        ai.neargo.secret.api.SecretException.Reason.OWNER_MISMATCH, "blob " + ref.blobId());
            return blobs.get(ref.blobId()).clone();
        }
    }

    static class FakeCloud implements PrintDispatchPort {
        int submissions;
        PrintDispatch last;

        public String adapterCode() {
            return "ACCEPTANCE_CLOUD";
        }

        public PrintAdapterCapabilities capabilities() {
            return new PrintAdapterCapabilities(
                    adapterCode(),
                    false,
                    false,
                    true,
                    false,
                    Set.of(58, 80),
                    Set.of(PrintEvidenceLevel.PROVIDER_CONFIRMED));
        }

        public DispatchResult submit(PrintDispatch d) {
            submissions++;
            last = d;
            return new DispatchResult(
                    DispatchOutcome.ACCEPTED,
                    "VENDOR-" + d.jobNo(),
                    new PrintJsonCodec()
                            .freeze(Map.of("queueTerminated", false, "partialOutput", false)),
                    null);
        }

        public QueryResult query(PrintAttemptRef r) {
            return new QueryResult(
                    ObservedPrintStatus.CONFIRMED,
                    PrintEvidenceLevel.PROVIDER_CONFIRMED,
                    true,
                    false,
                    new PrintJsonCodec().freeze(Map.of()));
        }

        public CancelResult cancel(PrintAttemptRef r) {
            throw new AssertionError("NO_QUEUE_WIDE_CANCEL");
        }
    }

    // 操作人编号按设计 user_no varchar(32) 取满宽
    PrintActor flowActor(String key) {
        return new PrintActor(
                "T2",
                "E2",
                "S2",
                "MERCHANT",
                "U".repeat(32),
                key,
                Set.of(
                        "SOURCE_ORDER_READ",
                        "biz:print:read",
                        "biz:print:submit",
                        "biz:print:reprint",
                        "biz:print:extra",
                        "biz:print:resolve",
                        "biz:print:export"));
    }

    @Test
    void manualRecoveryReleasesThePrinterRuntimeGate() {
        var device=context.getBean(PrintDeviceService.class);var cloud=context.getBean(FakeCloud.class);
        var actor=new PrintActor("MAIN","EREC","SREC","MERCHANT","ADMIN","recovery-create",Set.of("biz:print:device","biz:print:resolve"));
        var printer=device.createPrinter(new CreatePrinterReq("SREC","recoverable",58,new Connection(
                "CLOUD",cloud.adapterCode(),"testuser","RECOVERY-SN",null,Map.of(),null,Map.of("user","testuser","ukey","testkey"))),actor).targetNo();
        device.changeStatus(printer,new ChangeStatusReq(0L,"ACTIVE","prepare recovery test"),
                new PrintActor("MAIN","EREC","SREC","MERCHANT","ADMIN","recovery-active",actor.dataScopes()));
        var details=device.getPrinter(printer,actor);
        var factory=context.getBean(ai.neargo.shop.printing.center.service.PrintTestJobFactory.class);
        factory.create(printer,details.printer().revision(),"STANDARD",actor);
        var scope=new PrintScope("MAIN","EREC","SREC");
        var leases=context.getBean(ai.neargo.shop.printing.center.dispatch.PrinterLeaseService.class);
        var first=leases.prepare(scope,printer,"WORKER");assertNotNull(first);
        // 运行态并入打印机行（D4 E2）
        var printers=context.getBean(PrinterMapper.class);
        var held=printers.selectOne(new QueryWrapper<PrnPrinter>().eq("tenant_no","MAIN").eq("printer_no",printer));
        assertEquals(first.dispatch().attemptNo(),held.getActiveAttemptNo());
        long versionBefore=held.getVersion();
        // 人工处置只认打印机行上的运行态
        context.getBean(PrintJobCommandService.class).resolveDeviceUncertainty(printer,
                new ResolveDeviceUncertaintyReq(held.getVersion(),first.dispatch().attemptNo(),"CONFIRM_QUEUE_TERMINATED",
                        "queue inspected and terminated","EVIDENCE-REC",true),
                new PrintActor("MAIN","EREC","SREC","MERCHANT","ADMIN","recovery-resolve",actor.dataScopes()));
        var runtime=printers.selectOne(new QueryWrapper<PrnPrinter>().eq("tenant_no","MAIN").eq("printer_no",printer));
        assertNull(runtime.getActiveAttemptNo());
        assertNull(runtime.getBlockedReason());
        // 运行态更新不加管理版本号
        assertEquals(versionBefore,runtime.getVersion());
        assertEquals("UNKNOWN",context.getBean(JobMapper.class).selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ai.neargo.shop.print.core.persistence.entity.PrnJob>()
                .eq("job_no",first.dispatch().jobNo())).getDeliveryStage());
        // 告警由状态算出（R5）：结果未知的任务出现在告警里，确认后改为已放弃、不再出现
        var monitor=context.getBean(PrintMonitorService.class);
        String alertKey="JOB_UNKNOWN:"+first.dispatch().jobNo();
        var alert=monitor.listAlerts(new ai.neargo.shop.print.api.dto.PrintMonitorDtos.ListAlertsQuery("SREC",null),actor).stream()
                .filter(a->a.alertKey().equals(alertKey)).findFirst().orElseThrow();
        assertTrue(alert.acknowledgeable());
        assertThrows(PrintFailure.class,()->monitor.acknowledgeAlert(alertKey,
                new ai.neargo.shop.print.api.dto.PrintMonitorDtos.AcknowledgeAlertReq(alert.revision()+9,"stale"),actor));
        monitor.acknowledgeAlert(alertKey,new ai.neargo.shop.print.api.dto.PrintMonitorDtos.AcknowledgeAlertReq(alert.revision(),"checked"),
                new PrintActor("MAIN","EREC","SREC","MERCHANT","ADMIN","recovery-ack",actor.dataScopes()));
        assertTrue(monitor.listAlerts(new ai.neargo.shop.print.api.dto.PrintMonitorDtos.ListAlertsQuery("SREC",null),actor).stream()
                .noneMatch(a->a.alertKey().equals(alertKey)));
        factory.create(printer,details.printer().revision(),"STANDARD",new PrintActor(
                "MAIN","EREC","SREC","MERCHANT","ADMIN","recovery-second",actor.dataScopes()));
        var next=leases.prepare(scope,printer,"WORKER");assertNotNull(next);
        assertNotEquals(first.dispatch().attemptNo(),next.dispatch().attemptNo());
    }

    @Test
    void physicalIdentityIsUniqueAndReceiptsFromAnOldConnectionAreIgnored() {
        var center=context.getBean(PrintDeviceService.class);var cloud=context.getBean(FakeCloud.class);
        var actor=new PrintActor("MAIN","EPHY","SPHY","MERCHANT","ADMIN","physical-create",Set.of("biz:print:device","biz:print:resolve"));
        var connection=new Connection("CLOUD",cloud.adapterCode(),"testuser","PHYSICAL-SN",null,Map.of(),null,Map.of("user","testuser","ukey","testkey"));
        var printer=center.createPrinter(new CreatePrinterReq("SPHY","front",58,connection),actor).targetNo();
        // 同一台机器只登记一次：本店再登记、别的门店登记都拒
        var again=assertThrows(PrintFailure.class,()->center.createPrinter(new CreatePrinterReq("SPHY","again",58,connection),
                new PrintActor("MAIN","EPHY","SPHY","MERCHANT","ADMIN","physical-again",actor.dataScopes())));
        assertEquals("print.physicalDeviceRegistered",again.getMessage());
        var elsewhere=assertThrows(PrintFailure.class,()->center.createPrinter(new CreatePrinterReq("SOTH","elsewhere",58,connection),
                new PrintActor("MAIN","EPHY","SOTH","MERCHANT","ADMIN","physical-elsewhere",actor.dataScopes())));
        assertEquals("print.physicalDeviceOwnedElsewhere",elsewhere.getMessage());
        center.changeStatus(printer,new ChangeStatusReq(center.getPrinter(printer,actor).printer().revision(),"ACTIVE","go"),
                new PrintActor("MAIN","EPHY","SPHY","MERCHANT","ADMIN","physical-active",actor.dataScopes()));
        context.getBean(ai.neargo.shop.printing.center.service.PrintTestJobFactory.class)
                .create(printer,center.getPrinter(printer,actor).printer().revision(),"STANDARD",actor);
        var budget=new PrintWorkerBudget(100,Duration.ofSeconds(10),"physical");
        var dispatch=context.getBean(PrintDispatchService.class);var receipts=context.getBean(PrintReceiptService.class);
        dispatch.dispatchCloud(budget);receipts.applyPending(budget);
        var at=context.getBean(AttemptMapper.class).selectOne(new QueryWrapper<PrnAttempt>().eq("attempt_kind","SEND").eq("printer_no",printer));
        assertNotNull(at);
        long sentWith=at.getConnectionRevision();
        // 换凭据也是换连接：连接版本加一，之前那次投递的回执作废
        center.rotateCredential(printer,new RotateCredentialReq(center.getPrinter(printer,actor).printer().revision(),
                Map.of("user","testuser","ukey","rotated")),new PrintActor("MAIN","EPHY","SPHY","MERCHANT","ADMIN","physical-rotate",actor.dataScopes()));
        assertEquals(sentWith+1,center.getPrinter(printer,actor).connectionRevision());
        dispatch.reconcileAttempt(new PrintAttemptRef(new PrintScope("MAIN","EPHY","SPHY"),at.getAttemptNo(),at.getProviderScope(),
                at.getProviderJobId(),at.getCredentialRef(),context.getBean(PrintJsonCodec.class).freeze(at.getConnectionSnapshot())));
        receipts.applyPending(budget);
        var job=context.getBean(JobMapper.class).selectOne(new QueryWrapper<PrnJob>().eq("job_no",at.getJobNo()));
        assertNotEquals("COMPLETED",job.getDeliveryStage());
        assertEquals(1,new JdbcTemplate(context.getBean(DataSource.class)).queryForObject(
                "SELECT COUNT(*) FROM prn_attempt WHERE attempt_kind='RECEIPT' AND send_attempt_no=? AND status='IGNORED' AND process_error='CONNECTION_CHANGED'",
                Integer.class,at.getAttemptNo()));
    }

    @Test
    void productionFlowRequiresReceiptEvidenceAndPreservesOriginalAcrossReprint() {
        var codec = context.getBean(PrintJsonCodec.class);
        var device = context.getBean(PrintDeviceService.class);
        var cloud = context.getBean(FakeCloud.class);
        int priorSubmissions = cloud.submissions;
        String printer =
                device.createPrinter(
                                new CreatePrinterReq(
                                        "S2",
                                        "Acceptance printer",
                                        58,
                                        new Connection(
                                                "CLOUD",
                                                cloud.adapterCode(),
                                                "testuser",
                                                "TESTSN001",
                                                null,
                                                Map.of(),
                                                null,
                                                Map.of("user", "testuser", "ukey", "testkey"))),
                                flowActor("device-create"))
                        .targetNo();
        var detail = device.getPrinter(printer, flowActor("read"));
        device.changeStatus(
                printer,
                new ChangeStatusReq(detail.printer().revision(), "ACTIVE", "software acceptance"),
                flowActor("device-active"));
        var routes = context.getBean(PrintRouteService.class);
        String route =
                routes.createRoute(
                                new CreateRouteReq("S2", "ORDER_PAID"), flowActor("route-create"))
                        .targetNo();
        String version =
                routes.createRouteVersion(
                                route,
                                new CreateRouteVersionReq(
                                        0L,
                                        List.of(
                                                new RouteRule(
                                                        "default",
                                                        0,
                                                        new RoutePredicate(List.of()),
                                                        List.of(
                                                                new RouteTarget(
                                                                        "main",
                                                                        printer,
                                                                        1,
                                                                        true,
                                                                        new TemplateSelection(
                                                                                TemplateSelectionMode
                                                                                        .SCENE_DEFAULT,
                                                                                "STANDARD_58",
                                                                                null, null)))))),
                                flowActor("route-version"))
                        .targetNo();
        routes.publishRoute(route, 1, new PublishRouteReq(1L, 0L), flowActor("route-publish"));
        var policy = context.getBean(PrintScenePolicyService.class);
        var definition = context.getBean(PrintSceneRegistry.class).require("ORDER_PAID");
        var triggers = new HashSet<String>();
        definition.definition().path("triggers").forEach(t -> triggers.add(t.asText()));
        var payload = codec.freeze(definition.example());
        var ref =
                new PrintFactRef(
                        "T2",
                        "E2",
                        "S2",
                        "SUB_ORDER",
                        "FACT1",
                        "1",
                        "ORDER_PAID",
                        payload.sha256());
        context.getBean(FakeSource.class).fact =
                new PrintFact(
                        ref,
                        "ORDER1",
                        "SUB1",
                        triggers.iterator().next(),
                        "PAY1",
                        Instant.now(),
                        1,
                        payload,
                        Printability.READY,
                        null,
                        List.of());
        var facade = context.getBean(PrintFacade.class);
        var skipped = facade.onFact(ref);
        assertTrue(skipped.jobNos().isEmpty());
        // 厨房单开着就一定要通知店长：关掉、一条通道都没有、不通知店长，都存不进去
        for (Map<String, Object> silent : List.<Map<String, Object>>of(
                Map.of("onIncident", false, "channels", List.of("IN_APP"), "recipientRoleKeys", List.of("STORE_MANAGER")),
                Map.of("onIncident", true, "channels", List.of(), "recipientRoleKeys", List.of("STORE_MANAGER")),
                Map.of("onIncident", true, "channels", List.of("PUSH"), "recipientRoleKeys", List.of("CLERK"))))
            assertEquals("print.kitchenAlertRequired", assertThrows(PrintFailure.class, () -> policy.saveScenePolicy(
                    "KITCHEN", new SaveScenePolicyReq("S2", 0L, new Policy(true, false, Set.of(), null, 15, 120, 3, 60,
                            600, silent, new PrintOutputOptions(false, PdfOutputProfile.ORIGINAL_ROLL))),
                    flowActor("kitchen-alert"))).key());
        policy.saveScenePolicy(
                "ORDER_PAID",
                new SaveScenePolicyReq(
                        "S2",
                        0L,
                        new Policy(
                                true,
                                false,
                                Set.of(),
                                null,
                                15,
                                120,
                                3,
                                60,
                                600,
                                Map.of(
                                        "onIncident",
                                        true,
                                        "onBatchResolved",
                                        true,
                                        "channels",
                                        List.of("IN_APP"),
                                        "recipientRoleKeys",
                                        List.of("MANAGER")),
                                new PrintOutputOptions(false, PdfOutputProfile.ORIGINAL_ROLL))),
                flowActor("policy"));
        assertTrue(
                facade.onFact(ref).jobNos().isEmpty(),
                "Enabling a policy must not automatically backfill a skipped fact");
        var first =
                facade.submit(
                        new PrintIntent(ref, PrintMode.EXISTING_FACT, null), flowActor("submit"));
        assertEquals(1, first.jobNos().size());
        var actorJdbc = new JdbcTemplate(context.getBean(DataSource.class));
        assertEquals("U".repeat(32), actorJdbc.queryForObject(
                "SELECT created_by FROM prn_batch WHERE request_no=?", String.class, first.requestNo()));
        assertTrue(context.getBean(MemoryAudit.class).rows.stream()
                .anyMatch(r -> r.action().equals("PRINT_CREATE_PRINTER") && r.detail().contains("U".repeat(32))));

        assertEquals(
                first.requestNo(),
                facade.submit(
                                new PrintIntent(ref, PrintMode.EXISTING_FACT, null),
                                flowActor("submit-again"))
                        .requestNo());
        var jobs = context.getBean(JobMapper.class);
        var receipt = context.getBean(PrintReceiptService.class);
        var dispatch = context.getBean(PrintDispatchService.class);
        var budget = new PrintWorkerBudget(100, Duration.ofSeconds(20), "acceptance");
        dispatch.dispatchCloud(budget);
        receipt.applyPending(budget);
        var job =
                jobs.selectOne(
                        new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PrnJob>()
                                .eq("job_no", first.jobNos().getFirst()));
        assertEquals("ACCEPTED", job.getDeliveryStage());
        assertNull(job.getConfirmedAt());
        assertEquals(priorSubmissions + 1, cloud.submissions);
        var at =
                context.getBean(AttemptMapper.class)
                        .selectOne(
                                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<
                                                PrnAttempt>()
                                        .eq("attempt_no", job.getCurrentAttemptNo()));
        dispatch.reconcileAttempt(
                new PrintAttemptRef(
                        new PrintScope("T2", "E2", "S2"),
                        at.getAttemptNo(),
                        at.getProviderScope(),
                        at.getProviderJobId(),
                        at.getCredentialRef(),
                        codec.freeze(at.getConnectionSnapshot())));
        receipt.applyPending(budget);
        job = jobs.selectById(job.getId());
        assertEquals("COMPLETED", job.getDeliveryStage());
        assertNotNull(job.getConfirmedAt());
        var autoPayload = (tools.jackson.databind.node.ObjectNode) definition.example().deepCopy();
        ((tools.jackson.databind.node.ObjectNode) autoPayload.path("source"))
                .put("factNo", "FACT2");
        var frozenAuto = codec.freeze(autoPayload);
        var autoRef =
                new PrintFactRef(
                        "T2",
                        "E2",
                        "S2",
                        "SUB_ORDER",
                        "FACT2",
                        "1",
                        "ORDER_PAID",
                        frozenAuto.sha256());
        var source = context.getBean(FakeSource.class);
        var savedFact = source.fact;
        source.fact =
                new PrintFact(
                        autoRef,
                        "ORDER2",
                        "SUB2",
                        triggers.iterator().next(),
                        "PAY2",
                        Instant.now(),
                        1,
                        frozenAuto,
                        Printability.READY,
                        null,
                        List.of());
        assertTrue(
                facade.onFact(autoRef).jobNos().isEmpty(),
                "Excluded automatic triggers must not create jobs");
        source.fact = savedFact;
        String originalHash = job.getDocumentHash();
        var originalLayout = codec.read(job.getLayoutSnapshot(), PrintLayout.class);
        var copy =
                context.getBean(PrintReprintService.class)
                        .reprint(
                                job.getJobNo(),
                                new ReprintReq(job.getVersion(), "补交顾客", null, false),
                                flowActor("reprint"));
        assertEquals(PrintOperationStatus.SUCCEEDED, copy.status());
        var child =
                jobs.selectOne(
                        new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PrnJob>()
                                .eq("parent_job_no", job.getJobNo()));
        assertEquals("REPRINT", child.getJobKind());
        assertEquals("COMPLETED", jobs.selectById(job.getId()).getDeliveryStage());
        assertEquals(originalHash, jobs.selectById(job.getId()).getDocumentHash());
        assertEquals(
                businessDrawings(originalLayout),
                businessDrawings(codec.read(child.getLayoutSnapshot(), PrintLayout.class)));
    }

    private List<PrintDrawing> businessDrawings(PrintLayout layout) {
        var page = layout.pages().getFirst();
        if (layout.profileVersion().endsWith("_COMPACT_V2")) {
            var codec = context.getBean(PrintJsonCodec.class);
            int start =
                    codec.tree(page.systemSlots().getFirst().geometry()).path("lineCount").asInt()
                            + 1;
            int end = codec.tree(page.systemSlots().get(1).geometry()).path("startIndex").asInt();
            return page.drawings().subList(start, end);
        }
        return page.drawings().subList(8, page.drawings().size());
    }

    @Test
    void jobCursorAdvancesOnlyFromTheVersionItRead() {
        var port = context.getBean(ai.neargo.shop.spi.job.JobCursorPort.class);
        var scope = new PrintScope("TC", "EC", "SC");
        var key = ai.neargo.shop.printing.center.monitor.PrintReconcileJob.cursorKey(scope, "ORDER");
        var t1 = Instant.parse("2026-12-01T00:00:00Z");
        var first = new ai.neargo.shop.spi.job.JobCursorPort.Advance(t1, "A", null, 60, "EC", "SC");
        assertTrue(port.read(key).isEmpty());
        assertTrue(port.advance(key, null, first));
        assertFalse(port.advance(key, null, first), "second insert of the same scope must lose");
        var read = port.read(key).orElseThrow();
        assertEquals(t1, read.at());
        assertEquals(0L, read.version());
        var t2 = t1.plusSeconds(600);
        assertTrue(port.advance(key, 0L, new ai.neargo.shop.spi.job.JobCursorPort.Advance(t2, "", null, 60, "EC", "SC")));
        assertFalse(port.advance(key, 0L, first), "a stale version must not move the watermark back");
        assertEquals(t2, port.read(key).orElseThrow().at());
        assertEquals(
                Set.of(key.scopeNo()),
                port.lastSuccess("TC", key.jobName(), key.scopeType(), List.of(key.scopeNo(), "SC:OTHER")).keySet());
        assertEquals(
                Optional.of(t2.minusSeconds(60)),
                context.getBean(ai.neargo.shop.printing.center.monitor.PrintReconcileJob.class).watermark(scope, "ORDER"));
    }

    @Test
    void createOperationsReplayConflictsAreRejectedAndFailuresReleaseTheKey() {
        var service = context.getBean(PrintOperationService.class);
        var codec = context.getBean(PrintJsonCodec.class);
        var actor = actor("idempotency-1");
        int[] writes = {0};
        var one =
                service.execute(
                        actor,
                        "TEST_PRINT",
                        PrintHashes.sha256("same"),
                        () -> {
                            writes[0]++;
                            return PrintSupport.succeeded(
                                    "TEST_PRINT", "JOB", "J1", codec.freeze(Map.of("jobNo", "J1")));
                        });
        var two =
                service.execute(
                        actor,
                        "TEST_PRINT",
                        PrintHashes.sha256("same"),
                        () -> {
                            throw new AssertionError("MUST_NOT_REPEAT");
                        });
        assertEquals(one, two);
        assertEquals(1, writes[0]);
        assertThrows(
                RuntimeException.class,
                () -> service.execute(actor, "TEST_PRINT", PrintHashes.sha256("changed"), () -> one));
        var failing = actor("rollback-1");
        assertThrows(
                PrintFailure.class,
                () ->
                        service.execute(
                                failing,
                                "TEST_PRINT",
                                PrintHashes.sha256("x"),
                                () -> {
                                    throw new PrintFailure("print.expectedFailure");
                                }));
        // 业务失败释放了占位：同键重试会真正执行
        assertEquals(
                one,
                service.execute(failing, "TEST_PRINT", PrintHashes.sha256("x"), () -> one));
    }

    @Test
    void sampleSimulationAndPdfExportNeverCreateProductionJobs() {
        var simulator = context.getBean(PrintSimulationFacade.class);
        var jobs = context.getBean(JobMapper.class);
        long before = jobs.selectCount(null);
        var simulationNos = new ArrayList<String>();
        for (var fixture : SimulationFixtureCode.values()) {
            var result =
                    simulator.create(
                            new SimulationCommand(
                                    new PrintScope("T1", "E1", "S1"),
                                    "ORDER_PAID",
                                    new SimulationSource(
                                            SimulationSourceType.SAMPLE, null, null, null),
                                    "STANDARD_58",
                                    fixture,
                                    new TemplateSelection(
                                            TemplateSelectionMode.SCENE_DEFAULT,
                                            "STANDARD_58",
                                            null, null),
                                    new PrintOutputOptions(true, PdfOutputProfile.ORIGINAL_ROLL)),
                            actor("sim-" + fixture));
            assertNotNull(result.targetNo());
            simulationNos.add(result.targetNo());
        }
        var runner = context.getBean(SimulationRunner.class);
        var exporter = context.getBean(PrintExportWorker.class);
        var budget = new PrintWorkerBudget(100, Duration.ofSeconds(30), "acceptance");
        assertEquals(0, runner.runNext(budget).failed());
        assertEquals(0, exporter.generateNext(budget).failed());

        // Creation now starts artifact work directly after commit. Recovery reports count only
        // work left for that scan; the durable outcomes must still cover all nine fixtures.
        var simulations = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper.class);
        var simulationQuery = new QueryWrapper<ai.neargo.shop.print.core.persistence.entity.PrnRequest>()
                .eq("tenant_no", "T1").eq("request_type", "SIMULATION").in("request_no", simulationNos);
        var completed = simulations.selectList(simulationQuery);
        assertEquals(SimulationFixtureCode.values().length, completed.size());
        completed.forEach(row -> assertEquals("PASSED", row.getStatus()));

        var exports = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper.class);
        var exportQuery = new QueryWrapper<ai.neargo.shop.file.export.FileExport>()
                .eq("tenant_no", "T1").eq("source_type", "SIMULATION")
                .in("source_no", simulationNos);
        var generated = exports.selectList(exportQuery);
        assertEquals(SimulationFixtureCode.values().length, generated.size());
        assertEquals(new HashSet<>(simulationNos),
                new HashSet<>(generated.stream().map(ai.neargo.shop.file.export.FileExport::getSourceNo).toList()));
        generated.forEach(row -> assertEquals("READY", row.getStatus()));

        assertEquals(new PrintWorkReport(0, 0, 0, false), runner.runNext(budget));
        assertEquals(new PrintWorkReport(0, 0, 0, false), exporter.generateNext(budget));
        completed.forEach(row -> {
            var unchanged = simulations.selectById(row.getId());
            assertEquals("PASSED", unchanged.getStatus());
            assertEquals(row.getVersion(), unchanged.getVersion());
            assertEquals(row.getActualResults(), unchanged.getActualResults());
        });
        generated.forEach(row -> {
            var unchanged = exports.selectById(row.getId());
            assertEquals("READY", unchanged.getStatus());
            assertEquals(row.getRetryCount(), unchanged.getRetryCount());
            assertEquals(row.getUpdatedAt(), unchanged.getUpdatedAt());
            assertEquals(row.getContentHash(), unchanged.getContentHash());
        });
        assertEquals((long) SimulationFixtureCode.values().length, simulations.selectCount(simulationQuery));
        assertEquals((long) SimulationFixtureCode.values().length, exports.selectCount(exportQuery));
        assertEquals(before, jobs.selectCount(null));
    }

    /** 发票打印模拟页（TDD-发票模块 §21）的样例路径：三种发票打印件都能出 PDF，且不产生正式打印任务。 */
    @Test
    void invoiceDocumentsSimulateToReadyPdfWithoutProductionJobs() {
        var simulator = context.getBean(PrintSimulationFacade.class);
        var jobs = context.getBean(JobMapper.class);
        long before = jobs.selectCount(null);
        var simulationNos = new java.util.ArrayList<String>();
        for (var c : java.util.List.of(new String[] {"INVOICE_PROOF", "STANDARD_58", "ORIGINAL_ROLL"},
                new String[] {"INVOICE_DETAIL", "STANDARD_80", "A4_SHEET"},
                new String[] {"INVOICE_ALLOWANCE", "STANDARD_58", "ORIGINAL_ROLL"})) {
            var result = simulator.create(new SimulationCommand(new PrintScope("T1", "E1", "S1"), c[0],
                    new SimulationSource(SimulationSourceType.SAMPLE, null, null, null), c[1],
                    SimulationFixtureCode.SUCCESS, null,
                    new PrintOutputOptions(true, PdfOutputProfile.valueOf(c[2]))), actor("inv-sim-" + c[0]));
            assertEquals("SUCCEEDED", result.status().name(), c[0]);
            simulationNos.add(result.targetNo());
        }
        assertSimulationsPassedWithReadyPdf(simulationNos);
        assertEquals(before, jobs.selectCount(null), "模拟不建正式打印任务");
    }

    private void assertSimulationsPassedWithReadyPdf(java.util.List<String> simulationNos) {
        var runs = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.RequestMapper.class).selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<
                                ai.neargo.shop.print.core.persistence.entity.PrnRequest>()
                        .eq("request_type", "SIMULATION")
                        .in("request_no", simulationNos));
        assertEquals(simulationNos.size(), runs.size());
        assertTrue(runs.stream().allMatch(r -> "PASSED".equals(r.getStatus())),
                () -> runs.stream().map(r -> r.getRequestNo() + "=" + r.getStatus()).toList().toString());
        var worker = context.getBean(PrintExportWorker.class);
        for (int tick = 0; tick < simulationNos.size(); tick++)
            assertEquals(0, worker.generateNext(new PrintWorkerBudget(100, Duration.ofSeconds(30), "acceptance")).failed());
        var exports = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper.class).selectList(
                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<ai.neargo.shop.file.export.FileExport>()
                        .eq("source_type", "SIMULATION").in("source_no", simulationNos));
        assertEquals(simulationNos.size(), exports.size());
        assertTrue(exports.stream().allMatch(e -> "READY".equals(e.getStatus()) && e.getPageCount() != null && e.getPageCount() > 0),
                () -> exports.stream().map(e -> e.getSourceNo() + "=" + e.getStatus()).toList().toString());
    }

    @Test
    void cloudPrinterBeyondFirstPageStillGetsScheduled() {
        var device = context.getBean(PrintDeviceService.class);
        String last = null;
        for (int i = 0; i < 26; i++) {
            last =
                    device.createPrinter(
                                    new CreatePrinterReq(
                                            "S2",
                                            "Fairness " + i,
                                            58,
                                            new Connection(
                                                    "CLOUD",
                                                    "ACCEPTANCE_CLOUD",
                                                    "testuser",
                                                    "FAIRSN" + i,
                                                    null,
                                                    Map.of(),
                                                    null,
                                                    Map.of("user", "testuser", "ukey", "testkey"))),
                                    flowActor("fair-create-" + i))
                            .targetNo();
            var d = device.getPrinter(last, flowActor("read"));
            device.changeStatus(
                    last,
                    new ChangeStatusReq(d.printer().revision(), "ACTIVE", "acceptance"),
                    flowActor("fair-active-" + i));
        }
        var target = device.getPrinter(last, flowActor("read"));
        device.testPrint(
                last,
                new TestPrintReq(target.printer().revision(), "STANDARD"),
                flowActor("fair-test"));
        context.getBean(PrintDispatchService.class)
                .dispatchCloud(new PrintWorkerBudget(25, Duration.ofSeconds(20), "fairness"));
        assertTrue(
                context.getBean(AttemptMapper.class)
                                .selectCount(
                                        new com.baomidou.mybatisplus.core.conditions.query
                                                                .QueryWrapper<
                                                        PrnAttempt>()
                                                .eq("attempt_kind", "SEND")
                                                .eq("printer_no", last))
                        > 0,
                "The printer after 25 idle devices must receive an attempt");
    }

    @Test
    void timedOutGenerationReturnsToPendingAndFencesTheStaleWriter() {
        var rows = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper.class);
        var e = new ai.neargo.shop.file.export.FileExport();
        e.setTenantNo("TFENCE");
        e.setEntityNo("EFENCE");
        e.setStoreNo("SFENCE");
        e.setExportNo("FENCE1");
        e.setModule("PRINT");
        e.setFormat("PDF");
        e.setExportKey(PrintHashes.sha256("FENCE1"));
        e.setSourceType("JOB");
        e.setSourceNo("FENCE1");
        e.setStatus("GENERATING");
        e.setRetryCount(0);
        e.setNextRetryAt(PrintSupport.now().minusSeconds(1));
        e.setExpiresAt(PrintSupport.now().plusDays(1));
        e.setCreatedAt(PrintSupport.now());
        e.setUpdatedAt(PrintSupport.now());
        rows.insert(e);
        try {
            var report = context.getBean(PrintExportRecoveryJob.class)
                    .recover(new PrintWorkerBudget(50, Duration.ofSeconds(5), "fence"));
            assertTrue(report.succeeded() >= 1);
            var back = rows.selectById(e.getId());
            assertEquals("PENDING", back.getStatus());
            assertEquals(1, back.getRetryCount());

            // 超时前认领的生成者（看到的是 retry_count = 0）回写落空
            int stale = rows.update(null, new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<
                            ai.neargo.shop.file.export.FileExport>()
                    .eq("id", e.getId()).eq("status", "GENERATING").eq("retry_count", 0)
                    .set("status", "READY"));
            assertEquals(0, stale);
            assertEquals("PENDING", rows.selectById(e.getId()).getStatus());
        } finally {
            // 这一行没有内容，生成必失败，留着会按时重试，抢掉别的用例的生成名额
            rows.deleteById(e.getId());
        }
    }

    @Test
    void cleanupAdvancesBeyondAlreadyDeletedArtifacts() {
        var rows = context.getBean(ai.neargo.shop.print.core.persistence.mapper.PrnTableMappers.FileExportMapper.class);
        var store = context.getBean(PrintArtifactStorePort.class);
        var scope = new PrintScope("TCLEAN", "ECLEAN", "SCLEAN");
        var keys = new ArrayList<String>();
        for (int i = 0; i < 21; i++) {
            String no = "CLEAN" + i, key = "TCLEAN/ECLEAN/SCLEAN/" + no + ".pdf";
            keys.add(key);
            byte[] bytes = "%PDF-fixture".getBytes();
            store.put(
                    new PrivateArtifact(key, bytes, PrintHashes.sha256(bytes), "application/pdf"));
            var e = new ai.neargo.shop.file.export.FileExport();
            e.setTenantNo(scope.tenantNo());
            e.setEntityNo(scope.entityNo());
            e.setStoreNo(scope.storeNo());
            e.setExportNo(no);
            e.setModule("PRINT");
            e.setFormat("PDF");
            e.setRetryCount(0);
            e.setOperationNo("OP" + no);
            e.setExportKey(PrintHashes.sha256(no));
            e.setSourceType("SIMULATION");
            e.setSourceNo(no);
            e.setSourceRevision(0L);
            e.setSourceSnapshot("{}");
            e.setOutputProfile("ORIGINAL_ROLL");
            e.setArtifactKind("SIMULATION_EXPORT");
            e.setDocumentHash(PrintHashes.sha256(no));
            e.setRendererVersion("1");
            e.setFontBundleVersion("NOTO_SC_V1");
            e.setRequiredDataScopes("[]");
            e.setStatus("READY");
            e.setObjectKey(key);
            e.setExpiresAt(PrintSupport.now().minusDays(1));
            e.setCreatedAt(PrintSupport.now());
            e.setUpdatedAt(PrintSupport.now());
            e.setCreatedBy("acceptance");
            rows.insert(e);
        }
        var cleanup = context.getBean(PrintExportCleanupJob.class);
        var budget = new PrintWorkerBudget(20, Duration.ofSeconds(20), "cleanup");
        cleanup.expire(budget);
        cleanup.expire(budget);
        assertTrue(
                keys.stream().noneMatch(store::exists),
                "Already cleaned metadata must not starve the next expired artifact");
    }

    @Test
    void stableOutboxInsertReturnsDatabaseIdentity() {
        var row = new SysOutbox();
        row.setEventNo("STABLEPRINT1");
        row.setAggregateType("PRINT");
        row.setAggregateId("PRINT1");
        row.setEventType("PRINT_TEST");
        row.setPayload("{}");
        row.setStatus("PENDING");
        row.setRetryCount(0);
        row.setCreatedAt(java.time.LocalDateTime.now());
        assertEquals(1, context.getBean(SysOutboxMapper.class).insertIfAbsent(row));
        assertNotNull(
                row.getId(),
                "Stable publication must provide the identity used by the after-commit pump");
    }

    String unseal(String sealed, java.security.PrivateKey key) throws Exception {
        var c = javax.crypto.Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        c.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                key,
                new javax.crypto.spec.OAEPParameterSpec(
                        "SHA-256",
                        "MGF1",
                        java.security.spec.MGF1ParameterSpec.SHA256,
                        javax.crypto.spec.PSource.PSpecified.DEFAULT));
        return new String(
                c.doFinal(Base64.getDecoder().decode(sealed)),
                java.nio.charset.StandardCharsets.UTF_8);
    }

    @Test
    @SuppressWarnings("unchecked")
    void templateIsOneRowPerVersionAndPublishSwapsTheActiveRow() {
        // 配置段 C2/C3：建模板＝第 1 版草稿；建版本覆盖未发布草稿、已发布则新增下一版；发布时旧生效行改 DISABLED
        var templates = context.getBean(PrintTemplateService.class);
        var scenes = context.getBean(PrintSceneRegistry.class);
        var codec = context.getBean(PrintJsonCodec.class);
        String scene = "ORDER_PAID", variant = "STANDARD_58";
        var builtin = scenes.require(scene).templates().get(variant);
        assertNotNull(builtin, "ORDER_PAID 应有 58 毫米内置模板");
        Map<String, Object> content = codec.read(codec.write(builtin.path("content")), Map.class);
        int schema = builtin.path("payloadSchemaVersion").asInt();
        String no =
                templates
                        .createTemplate(new CreateTemplateReq("S2", scene, variant, "Kitchen 58"), flowActor("tpl-create"))
                        .targetNo();
        var dup =
                assertThrows(
                        PrintFailure.class,
                        () -> templates.createTemplate(
                                new CreateTemplateReq("S2", scene, variant, "Again"), flowActor("tpl-dup")));
        assertEquals("print.templateExists", dup.key());
        templates.createTemplateVersion(
                no,
                new CreateTemplateVersionReq(0L, "PRINT_DOC_V1", 1, schema, 58, content, Set.of()),
                flowActor("tpl-v1"));
        var jdbc = new JdbcTemplate(context.getBean(DataSource.class));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM prn_template_catalog WHERE template_no=?", Integer.class, no));
        templates.publishTemplate(no, 1, new PublishTemplateReq(1L, 0L), flowActor("tpl-pub1"));
        var listed =
                templates.listTemplates(new ListTemplatesQuery("S2", scene, variant, 1, 20), flowActor("read"))
                        .records().stream().filter(t -> t.templateNo().equals(no)).findFirst().orElseThrow();
        assertEquals(1, listed.currentVersionNo());
        templates.createTemplateVersion(
                no,
                new CreateTemplateVersionReq(listed.revision(), "PRINT_DOC_V1", 1, schema, 58, content, Set.of()),
                flowActor("tpl-v2"));
        var stale =
                assertThrows(
                        PrintFailure.class,
                        () -> templates.publishTemplate(no, 2, new PublishTemplateReq(0L, 0L), flowActor("tpl-stale")));
        assertEquals("print.revisionConflict", stale.key());
        templates.publishTemplate(no, 2, new PublishTemplateReq(0L, listed.currentRevision()), flowActor("tpl-pub2"));
        var states =
                jdbc.queryForList(
                        "SELECT version_no, status, effective_to IS NOT NULL AS ended FROM prn_template_catalog"
                                + " WHERE template_no=? ORDER BY version_no", no);
        assertEquals("DISABLED", states.get(0).get("STATUS"));
        assertEquals(Boolean.TRUE, states.get(0).get("ENDED"));
        assertEquals("ACTIVE", states.get(1).get("STATUS"));
        var resolver = context.getBean(PrintTemplateResolver.class);
        var scope = new PrintScope("T2", "E2", "S2");
        var current =
                resolver.resolve(new TemplateResolutionCommand(
                        scope, scene, schema, variant, null, ResolutionPurpose.PRODUCTION, Set.of()));
        assertEquals(no, current.templateNo());
        assertEquals(2, current.templateVersion());
        var pinned =
                resolver.resolve(new TemplateResolutionCommand(
                        scope, scene, schema, variant,
                        new TemplateSelection(TemplateSelectionMode.PINNED_VERSION, variant, no, 1),
                        ResolutionPurpose.PRODUCTION, Set.of()));
        assertEquals(1, pinned.templateVersion());
    }

    @Test
    void agentRevisionIsTheRowVersionAndRevokeClearsSecrets() throws Exception {
        // prn_agent 的 expectedRevision 比的是乐观锁 version；吊销把凭据与配对摘要置空，必须真的写进库
        var management = context.getBean(PrintAgentService.class);
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String publicKey =
                Base64.getEncoder().encodeToString(generator.generateKeyPair().getPublic().getEncoded());
        String agent =
                management
                        .createAgent(
                                new CreateAgentReq("S2", "Revision agent", "WINDOWS"),
                                flowActor("rev-create"))
                        .targetNo();
        assertEquals(0L, management.getAgent(agent, flowActor("read")).agent().revision());
        management.issueEnrollment(agent, new IssueEnrollmentReq(0L, publicKey), flowActor("rev-pair"));
        long current = management.getAgent(agent, flowActor("read")).agent().revision();
        assertEquals(1L, current);
        var stale =
                assertThrows(
                        PrintFailure.class,
                        () -> management.revokeAgent(
                                agent, new RevokeAgentReq(0L, "stale"), flowActor("rev-stale")));
        assertEquals("print.revisionConflict", stale.key());
        management.revokeAgent(agent, new RevokeAgentReq(current, "done"), flowActor("rev-revoke"));
        var row =
                new JdbcTemplate(context.getBean(DataSource.class))
                        .queryForMap(
                                "SELECT status, version, enrollment_hash IS NULL AS no_enroll,"
                                        + " credential_hash IS NULL AS no_cred FROM prn_agent WHERE agent_no=?",
                                agent);
        assertEquals("REVOKED", row.get("STATUS"));
        assertEquals(2, ((Number) row.get("VERSION")).intValue());
        assertEquals(Boolean.TRUE, row.get("NO_ENROLL"));
        assertEquals(Boolean.TRUE, row.get("NO_CRED"));
    }

    @Test
    void takingOverWithAnotherPhoneRenamesTheAgent() throws Exception {
        var management = context.getBean(PrintAgentService.class);
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        String key = Base64.getEncoder().encodeToString(generator.generateKeyPair().getPublic().getEncoded());
        String phone = management.createAgent(new CreateAgentReq("S2", "櫃台 P3", "ANDROID"), flowActor("nm-a")).targetNo();
        String pc = management.createAgent(new CreateAgentReq("S2", "櫃台電腦", "WINDOWS"), flowActor("nm-w")).targetNo();
        management.issueEnrollment(phone, new IssueEnrollmentReq(0L, key), flowActor("nm-1"));
        assertEquals("櫃台 P3", management.getAgent(phone, flowActor("read")).agent().name(), "第一次配对不带名字，沿用登记时的");
        new JdbcTemplate(context.getBean(DataSource.class))
                .update("UPDATE prn_agent SET credential_version=1 WHERE agent_no IN (?,?)", phone, pc);
        management.issueEnrollment(phone, new IssueEnrollmentReq(1L, key, "外場 P3"), flowActor("nm-2"));
        assertEquals("外場 P3", management.getAgent(phone, flowActor("read")).agent().name());
        for (String bad : List.of(" ", "x".repeat(65)))
            assertEquals("print.invalidAgent", assertThrows(PrintFailure.class, () -> management.issueEnrollment(
                    phone, new IssueEnrollmentReq(2L, key, bad), flowActor("nm-bad" + bad.length()))).key());
        management.issueEnrollment(phone, new IssueEnrollmentReq(2L, key), flowActor("nm-3"));
        assertEquals("", management.getAgent(phone, flowActor("read")).agent().name(), "旧版 Pocket 不报名字，不留上一台的");
        management.issueEnrollment(pc, new IssueEnrollmentReq(0L, key), flowActor("nm-4"));
        assertEquals("櫃台電腦", management.getAgent(pc, flowActor("read")).agent().name());
    }

    @Test
    void agentEnrollmentSessionFenceAndClaimAreDurable() throws Exception {
        var management = context.getBean(PrintAgentService.class);
        var protocol = context.getBean(PrintAgentProtocolService.class);
        var auth = context.getBean(PrintAgentAuthenticationService.class);
        var codec = context.getBean(PrintJsonCodec.class);
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        String agent =
                management
                        .createAgent(
                                new CreateAgentReq("S2", "Software agent", "WINDOWS"),
                                flowActor("agent-create"))
                        .targetNo();
        var issued =
                management.issueEnrollment(
                        agent, new IssueEnrollmentReq(0L, publicKey), flowActor("agent-pair"));
        String code =
                unseal(
                        codec.tree(issued.result()).path("sealedEnrollment").asText(),
                        pair.getPrivate());
        var enrolled =
                protocol.enroll(
                        new DeviceEnrollReq(agent, code, publicKey, "WINDOWS", "acceptance"));
        String token = unseal(enrolled.sealedCredential(), pair.getPrivate());
        var identity =
                auth.authenticate(
                        new OpaqueAgentCredential(token), AgentRequestPurpose.OPEN_SESSION);
        var opened =
                protocol.openSession(
                        new DeviceOpenSessionReq("acceptance", null), identity);
        identity =
                auth.authenticate(new OpaqueAgentCredential(token), AgentRequestPurpose.HEARTBEAT);
        protocol.heartbeat(
                new DeviceHeartbeatReq(
                        opened.sessionEpoch(),
                        List.of(),
                        0,
                        List.of(new DiscoveredPrinter("SERIAL001", "QA_QUEUE"))),
                identity);
        var device = context.getBean(PrintDeviceService.class);
        String printer =
                device.createPrinter(
                                new CreatePrinterReq(
                                        "S2",
                                        "Local QA",
                                        58,
                                        new Connection(
                                                "LOCAL",
                                                "LOCAL_SYSTEM_QUEUE",
                                                null,
                                                null,
                                                agent,
                                                Map.of("queueName", "QA_QUEUE"),
                                                "SERIAL001",
                                                Map.of())),
                                flowActor("local-create"))
                        .targetNo();
        var detail = device.getPrinter(printer, flowActor("read"));
        device.changeStatus(
                printer,
                new ChangeStatusReq(detail.printer().revision(), "ACTIVE", "acceptance"),
                flowActor("local-active"));
        detail = device.getPrinter(printer, flowActor("read"));
        device.testPrint(
                printer,
                new TestPrintReq(detail.printer().revision(), "STANDARD"),
                flowActor("local-test"));
        // 领取即受理；重复领取拿回同一投递（幂等由状态给，P4）
        var req = new DeviceClaimReq(opened.sessionEpoch(), List.of(printer), 1, 0);
        var claim = protocol.claim(req, identity);
        assertEquals(1, claim.attempts().size());
        assertEquals(claim, protocol.claim(req, identity));
        var claimed = claim.attempts().getFirst();
        var jobs = context.getBean(JobMapper.class);
        java.util.function.Supplier<PrnJob> job =
                () ->
                        jobs.selectOne(
                                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<
                                                PrnJob>()
                                        .eq("job_no", claimed.jobNo()));
        assertEquals("ACCEPTED", job.get().getDeliveryStage());
        var readIdentity =
                auth.authenticate(new OpaqueAgentCredential(token), AgentRequestPurpose.READ_ATTEMPT);
        var server = protocol.getAttempt(claimed.attemptNo(), readIdentity);
        assertTrue(server.executable());
        assertEquals("ACCEPTED", server.status());
        // 续租并入心跳
        var beat =
                protocol.heartbeat(
                        new DeviceHeartbeatReq(opened.sessionEpoch(), List.of(), 1, List.of()),
                        identity);
        assertEquals(List.of(claimed.attemptNo()), beat.leases().stream().map(LeaseGrant::attemptNo).toList());
        assertTrue(beat.cancelAttemptNos().isEmpty());
        // 探测由状态推出（P3）：标记待探测 → 心跳列出 → 代理观测回报后清掉
        detail = device.getPrinter(printer, flowActor("read"));
        device.probe(printer, new ProbeReq(detail.printer().revision()), flowActor("local-probe"));
        beat =
                protocol.heartbeat(
                        new DeviceHeartbeatReq(opened.sessionEpoch(), List.of(), 1, List.of()),
                        identity);
        assertEquals(List.of(printer), beat.probes().stream().map(ProbeTarget::printerNo).toList());
        var target = beat.probes().getFirst();
        beat =
                protocol.heartbeat(
                        new DeviceHeartbeatReq(
                                opened.sessionEpoch(),
                                List.of(
                                        new PrinterObservation(
                                                printer,
                                                target.connectionRevision(),
                                                Instant.now(),
                                                PrinterHealthStatus.ONLINE,
                                                codec.freeze(Map.of()))),
                                1,
                                List.of()),
                        identity);
        assertTrue(beat.probes().isEmpty());
        // 取消由状态推出：任务记了取消请求、投递未终结 → 心跳列出
        jobs.update(
                null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<PrnJob>()
                        .eq("job_no", claimed.jobNo())
                        .set("cancel_requested_at", java.time.LocalDateTime.now()));
        beat =
                protocol.heartbeat(
                        new DeviceHeartbeatReq(opened.sessionEpoch(), List.of(), 1, List.of()),
                        identity);
        assertEquals(List.of(claimed.attemptNo()), beat.cancelAttemptNos());
        assertFalse(protocol.getAttempt(claimed.attemptNo(), readIdentity).executable());
        // 新会话：旧会话代数的领取与回报被挡（第①道），新会话接着上一会话的投递回报结果
        var next =
                protocol.openSession(
                        new DeviceOpenSessionReq("acceptance", opened.sessionEpoch()), identity);
        assertTrue(next.sessionEpoch() > opened.sessionEpoch());
        var staleIdentity = identity;
        assertThrows(
                PrintFailure.class,
                () ->
                        protocol.claim(
                                new DeviceClaimReq(opened.sessionEpoch(), List.of(printer), 1, 0),
                                staleIdentity));
        var cancelled =
                new DeviceResultReq(
                        0,
                        "EV1",
                        1,
                        ObservedPrintStatus.CANCELLED,
                        PrintEvidenceLevel.NONE,
                        null,
                        Instant.now(),
                        codec.freeze(Map.of("queueTerminated", true, "partialOutput", false)));
        var resultIdentity =
                auth.authenticate(new OpaqueAgentCredential(token), AgentRequestPurpose.REPORT_RESULT);
        assertThrows(
                PrintFailure.class,
                () ->
                        protocol.reportResult(
                                claimed.attemptNo(),
                                new DeviceResultReq(
                                        opened.sessionEpoch(),
                                        cancelled.eventNo(),
                                        cancelled.sequence(),
                                        cancelled.status(),
                                        cancelled.evidenceLevel(),
                                        null,
                                        cancelled.occurredAt(),
                                        cancelled.details()),
                                resultIdentity));
        var current =
                new DeviceResultReq(
                        next.sessionEpoch(),
                        cancelled.eventNo(),
                        cancelled.sequence(),
                        cancelled.status(),
                        cancelled.evidenceLevel(),
                        null,
                        cancelled.occurredAt(),
                        cancelled.details());
        assertEquals("ACK", protocol.reportResult(claimed.attemptNo(), current, resultIdentity).status());
        assertEquals("DUPLICATE", protocol.reportResult(claimed.attemptNo(), current, resultIdentity).status());
        context.getBean(PrintReceiptService.class)
                .applyPending(new PrintWorkerBudget(10, Duration.ofSeconds(5), "acceptance"));
        assertEquals("CANCELLED", job.get().getDeliveryStage());
        // 连续打印：系统队列收下第一张就放开打印机，不等定时任务，第二张当场领得到
        for (String key : List.of("queue-1", "queue-2"))
            device.testPrint(
                    printer,
                    new TestPrintReq(
                            device.getPrinter(printer, flowActor("read")).printer().revision(), "STANDARD"),
                    flowActor(key));
        var again = new DeviceClaimReq(next.sessionEpoch(), List.of(printer), 1, 0);
        var first = protocol.claim(again, identity).attempts().getFirst();
        java.util.function.BiFunction<ObservedPrintStatus, Integer, String> report =
                (status, sequence) ->
                        protocol.reportResult(
                                        first.attemptNo(),
                                        new DeviceResultReq(
                                                next.sessionEpoch(),
                                                "Q" + sequence,
                                                sequence,
                                                status,
                                                PrintEvidenceLevel.NONE,
                                                null,
                                                Instant.now(),
                                                codec.freeze(
                                                        Map.of("queueTerminated", false, "partialOutput", false))),
                                        resultIdentity)
                                .status();
        java.util.function.Supplier<PrnJob> firstJob =
                () ->
                        jobs.selectOne(
                                new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<PrnJob>()
                                        .eq("job_no", first.jobNo()));
        assertEquals("ACK", report.apply(ObservedPrintStatus.SUBMITTING, 1));
        assertEquals("ACCEPTED", firstJob.get().getDeliveryStage());
        assertEquals(first.attemptNo(), protocol.claim(again, identity).attempts().getFirst().attemptNo());
        assertEquals("ACK", report.apply(ObservedPrintStatus.ACCEPTED, 2));
        assertEquals("COMPLETED", firstJob.get().getDeliveryStage());
        assertEquals("QUEUE_ACCEPTED", firstJob.get().getResultEvidence());
        var second = protocol.claim(again, identity).attempts().getFirst();
        assertNotEquals(first.jobNo(), second.jobNo());
        // 旧代理随后还会报一次「结果不明」：不改第一张，也不动第二张占着的打印机
        assertEquals("ACK", report.apply(ObservedPrintStatus.UNKNOWN, 3));
        assertEquals("COMPLETED", firstJob.get().getDeliveryStage());
        assertEquals(second.attemptNo(), protocol.claim(again, identity).attempts().getFirst().attemptNo());
        var agentDetail = management.getAgent(agent, flowActor("read"));
        management.revokeAgent(
                agent,
                new RevokeAgentReq(agentDetail.agent().revision(), "acceptance"),
                flowActor("agent-revoke"));
        assertThrows(
                PrintFailure.class,
                () ->
                        auth.authenticate(
                                new OpaqueAgentCredential(token),
                                AgentRequestPurpose.REPORT_RESULT));
    }

    /** 走完建代理、配对、开会话、登记打印机的一台代理；每个用例自带前缀，互不相干。 */
    final class LocalAgent {
        final PrintAgentProtocolService protocol = context.getBean(PrintAgentProtocolService.class);
        final PrintDeviceService device = context.getBean(PrintDeviceService.class);
        final PrintJsonCodec codec = context.getBean(PrintJsonCodec.class);
        final String key;
        final String agentNo;
        final PrintAgentIdentity identity;
        final long epoch;
        final String printerNo;
        private int sequence;

        LocalAgent(String key, String platform) throws Exception {
            this.key = key;
            var generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            agentNo = createAgent(key, platform);
            String code = enrollmentCode(key, agentNo, pair);
            var enrolled =
                    protocol.enroll(new DeviceEnrollReq(agentNo, code, publicKey, platform, "acceptance"));
            var credential = new OpaqueAgentCredential(unseal(enrolled.sealedCredential(), pair.getPrivate()));
            var auth = context.getBean(PrintAgentAuthenticationService.class);
            identity = auth.authenticate(credential, AgentRequestPurpose.OPEN_SESSION);
            epoch = protocol.openSession(new DeviceOpenSessionReq("acceptance", null), identity).sessionEpoch();
            String queue = "192.168.1.50:9100";
            beat(queue);
            printerNo =
                    device.createPrinter(
                                    new CreatePrinterReq("S2", key, 80, new Connection(
                                            "LOCAL", "LOCAL_SYSTEM_QUEUE", null, null, agentNo,
                                            Map.of("queueName", queue), key + "-SERIAL", Map.of())),
                                    flowActor(key + "-printer"))
                            .targetNo();
            device.changeStatus(printerNo, new ChangeStatusReq(revision(), "ACTIVE", "acceptance"), flowActor(key + "-active"));
        }

        private long revision() {
            return device.getPrinter(printerNo, flowActor("read")).printer().revision();
        }

        void testPrint(String job) {
            device.testPrint(printerNo, new TestPrintReq(revision(), "STANDARD"), flowActor(key + "-" + job));
        }

        List<ClaimedAttempt> claim() {
            return protocol.claim(new DeviceClaimReq(epoch, List.of(printerNo), 1, 0), identity).attempts();
        }

        void beat(String address) {
            protocol.heartbeat(
                    new DeviceHeartbeatReq(epoch, List.of(), 0, List.of(new DiscoveredPrinter(key + "-SERIAL", address))),
                    identity);
        }

        void changeAddress(String step, String address) {
            device.changeConnection(printerNo, new ChangeConnectionReq(revision(), new Connection(
                    "LOCAL", "LOCAL_SYSTEM_QUEUE", null, null, agentNo,
                    Map.of("queueName", address), key + "-SERIAL", Map.of()), "acceptance"), flowActor(key + "-" + step));
        }

        String report(ClaimedAttempt attempt, ObservedPrintStatus status, PrintEvidenceLevel evidence) {
            return report(attempt, status, evidence, false);
        }

        String report(ClaimedAttempt attempt, ObservedPrintStatus status, PrintEvidenceLevel evidence, boolean terminated) {
            sequence++;
            return protocol.reportResult(
                            attempt.attemptNo(),
                            new DeviceResultReq(epoch, key + "-EV" + sequence, sequence, status, evidence, null, Instant.now(),
                                    codec.freeze(Map.of("queueTerminated", terminated, "partialOutput", false))),
                            identity)
                    .status();
        }
    }

    private String createAgent(String key, String platform) {
        return context.getBean(PrintAgentService.class)
                .createAgent(new CreateAgentReq("S2", key, platform), flowActor(key + "-create"))
                .targetNo();
    }

    private String enrollmentCode(String key, String agentNo, java.security.KeyPair pair) throws Exception {
        String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
        var issued =
                context.getBean(PrintAgentService.class)
                        .issueEnrollment(agentNo, new IssueEnrollmentReq(0L, publicKey), flowActor(key + "-pair"));
        return unseal(
                context.getBean(PrintJsonCodec.class).tree(issued.result()).path("sealedEnrollment").asText(),
                pair.getPrivate());
    }

    private PrnJob jobRow(String jobNo) {
        return context.getBean(JobMapper.class).selectOne(new QueryWrapper<PrnJob>().eq("job_no", jobNo));
    }

    @Test
    void androidAgentPairsClaimsAndReportsLikeTheDesktopOne() throws Exception {
        var phone = new LocalAgent("android-flow", "ANDROID");
        phone.testPrint("t1");
        phone.testPrint("t2");
        var first = phone.claim().getFirst();
        assertEquals("ACK", phone.report(first, ObservedPrintStatus.ACCEPTED, PrintEvidenceLevel.NONE));
        assertEquals("COMPLETED", jobRow(first.jobNo()).getDeliveryStage());
        assertEquals("QUEUE_ACCEPTED", jobRow(first.jobNo()).getResultEvidence());
        assertNotEquals(first.jobNo(), phone.claim().getFirst().jobNo());
    }

    /** 登记成哪种平台就只能用哪种平台配对；配错不消耗配对码。 */
    @Test
    void enrollmentPlatformMustMatchTheRegisteredOne() throws Exception {
        var protocol = context.getBean(PrintAgentProtocolService.class);
        for (var platforms : List.of(List.of("ANDROID", "WINDOWS"), List.of("WINDOWS", "ANDROID"))) {
            String key = "mismatch-" + platforms.getFirst();
            var generator = java.security.KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            var pair = generator.generateKeyPair();
            String publicKey = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            String agent = createAgent(key, platforms.getFirst());
            String code = enrollmentCode(key, agent, pair);
            assertEquals("print.agentUnauthorized", assertThrows(PrintFailure.class,
                    () -> protocol.enroll(new DeviceEnrollReq(agent, code, publicKey, platforms.getLast(), "acceptance"))).key());
            assertEquals(agent, protocol.enroll(
                    new DeviceEnrollReq(agent, code, publicKey, platforms.getFirst(), "acceptance")).agentNo());
        }
        assertEquals("print.invalidAgent", assertThrows(PrintFailure.class, () -> createAgent("ios", "IOS")).key());
        assertEquals("print.invalidAgent", assertThrows(PrintFailure.class, () -> createAgent("none", null)).key());
    }

    private List<PrnJob> jobsOf(String printerNo) {
        return context.getBean(JobMapper.class).selectList(
                new QueryWrapper<PrnJob>().eq("printer_no", printerNo).orderByAsc("printer_sequence"));
    }

    private void passDeadline(PrnJob job) {
        context.getBean(JobMapper.class).update(null,
                new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<PrnJob>()
                        .eq("job_no", job.getJobNo())
                        .set("deadline_at", LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1)));
    }

    /** 代理停了一阵再回来：过时的票一次清掉，当场领到没过时的那张。 */
    @Test
    void claimSkipsStaleJobsAndReturnsTheFreshOne() throws Exception {
        var phone = new LocalAgent("stale-skip", "ANDROID");
        for (String job : List.of("old-1", "old-2", "new")) phone.testPrint(job);
        var queued = jobsOf(phone.printerNo);
        assertEquals(3, queued.size());
        queued.subList(0, 2).forEach(this::passDeadline);
        assertEquals(List.of(queued.get(2).getJobNo()), phone.claim().stream().map(ClaimedAttempt::jobNo).toList());
        assertEquals(List.of("STALE", "STALE", "ACCEPTED"),
                jobsOf(phone.printerNo).stream().map(PrnJob::getDeliveryStage).toList());
    }

    /** 全都过时：一次清完，领不到票，打印机不被占住。 */
    @Test
    void claimWithOnlyStaleJobsLeavesThePrinterFree() throws Exception {
        var phone = new LocalAgent("stale-only", "ANDROID");
        phone.testPrint("old-1");
        phone.testPrint("old-2");
        jobsOf(phone.printerNo).forEach(this::passDeadline);
        assertTrue(phone.claim().isEmpty());
        assertEquals(List.of("STALE", "STALE"),
                jobsOf(phone.printerNo).stream().map(PrnJob::getDeliveryStage).toList());
        phone.testPrint("new");
        assertEquals(1, phone.claim().size());
    }

    /** 把测试票改挂到订单来源上，好走来源那一道检查。 */
    private PrnJob asOrderJob(PrnJob job) {
        var codec = context.getBean(PrintJsonCodec.class);
        var requests = context.getBean(RequestMapper.class);
        var request = requests.selectOne(new QueryWrapper<PrnRequest>().eq("request_no", job.getRequestNo()));
        var ref = codec.read(request.getSourceRef(), PrintFactRef.class);
        request.setSourceRef(codec.write(new PrintFactRef(ref.tenantNo(), ref.entityNo(), ref.storeNo(),
                "SUB_ORDER", ref.factNo(), "7", "ORDER_PAID", ref.snapshotHash())));
        requests.updateById(request);
        job.setScene("ORDER_PAID");
        context.getBean(JobMapper.class).updateById(job);
        return jobRow(job.getJobNo());
    }

    private PrintJobVO jobView(String jobNo, Set<String> permissions) {
        return context.getBean(PrintQueryService.class)
                .getJob(new PrintJobRef("T2", "E2", "S2", jobNo, null), new PrintActor("T2", "E2", "S2", "MERCHANT", "U".repeat(32), "read", permissions)).job();
    }

    private void release(PrnJob job, String sourceRevision, String key) {
        context.getBean(PrintJobCommandService.class).releaseStale(
                job.getJobNo(), new ReleaseStaleReq(job.getVersion(), "kitchen still needs it", sourceRevision), flowActor(key));
    }

    /** 过时的票可以重打：页面拿不到来源版本，不填就按现在的来源放行；填了仍要对得上。 */
    @Test
    void staleJobIsReleasedWithoutSourceRevisionAndPrintsAgain() throws Exception {
        var phone = new LocalAgent("stale-release", "ANDROID");
        phone.testPrint("old");
        String jobNo = asOrderJob(jobsOf(phone.printerNo).getFirst()).getJobNo();
        assertFalse(jobView(jobNo, Set.of("biz:print:read", "biz:print:resolve")).allowedActions().contains("RELEASE"));
        passDeadline(jobRow(jobNo));
        assertTrue(phone.claim().isEmpty());
        assertTrue(jobView(jobNo, Set.of("biz:print:read", "biz:print:resolve")).allowedActions().contains("RELEASE"));
        assertFalse(jobView(jobNo, Set.of("biz:print:read", "biz:print:submit")).allowedActions().contains("RELEASE"));

        assertEquals("print.sourceRevisionConflict",
                assertThrows(PrintFailure.class, () -> release(jobRow(jobNo), "6", "release-wrong")).key());
        var source = context.getBean(FakeSource.class);
        source.blocked = true;
        try {
            assertEquals("print.sourceExecutionHeld",
                    assertThrows(PrintFailure.class, () -> release(jobRow(jobNo), null, "release-blocked")).key());
        } finally {
            source.blocked = false;
        }
        assertEquals("STALE", jobRow(jobNo).getDeliveryStage());

        release(jobRow(jobNo), null, "release-ok");
        assertEquals("PENDING", jobRow(jobNo).getDeliveryStage());
        assertEquals(List.of(jobNo), phone.claim().stream().map(ClaimedAttempt::jobNo).toList());
        assertEquals("print.jobNotStale",
                assertThrows(PrintFailure.class, () -> release(jobRow(jobNo), null, "release-again")).key());
    }

    /** 测试票没有来源可查，过时了再按一次试印就行，不给重打。 */
    @Test
    void staleTestPrintOffersNoRelease() throws Exception {
        var phone = new LocalAgent("stale-test", "ANDROID");
        phone.testPrint("old");
        var job = jobsOf(phone.printerNo).getFirst();
        passDeadline(job);
        phone.claim();
        assertEquals("STALE", jobRow(job.getJobNo()).getDeliveryStage());
        assertFalse(jobView(job.getJobNo(), Set.of("biz:print:read", "biz:print:resolve")).allowedActions().contains("RELEASE"));
    }

    /** 来源已作废的票，领票时就地取消，不挡后面那张。 */
    @Test
    void claimSkipsJobsWhoseSourceIsNoLongerPrintable() throws Exception {
        var phone = new LocalAgent("held-skip", "ANDROID");
        phone.testPrint("voided");
        phone.testPrint("next");
        var queued = jobsOf(phone.printerNo);
        asOrderJob(queued.getFirst());
        var source = context.getBean(FakeSource.class);
        source.blocked = true;
        try {
            assertEquals(List.of(queued.getLast().getJobNo()), phone.claim().stream().map(ClaimedAttempt::jobNo).toList());
        } finally {
            source.blocked = false;
        }
        assertEquals("CANCELLED", jobRow(queued.getFirst().getJobNo()).getDeliveryStage());
    }

    /** 安卓代理：打印机回话确认过的记「设备已确认」，当场放开；没回话的仍是「已交出」，两种分得开。 */
    @Test
    void androidAgentMayConfirmWhatThePrinterAnswered() throws Exception {
        var phone = new LocalAgent("confirm", "ANDROID");
        phone.testPrint("answered");
        phone.testPrint("silent");
        var answered = phone.claim().getFirst();
        assertEquals("ACK", phone.report(answered, ObservedPrintStatus.CONFIRMED, PrintEvidenceLevel.DEVICE_CONFIRMED));
        assertEquals("COMPLETED", jobRow(answered.jobNo()).getDeliveryStage());
        assertEquals("DEVICE_CONFIRMED", jobRow(answered.jobNo()).getResultEvidence());
        var silent = phone.claim().getFirst();
        assertNotEquals(answered.jobNo(), silent.jobNo());
        assertEquals("ACK", phone.report(silent, ObservedPrintStatus.ACCEPTED, PrintEvidenceLevel.NONE));
        assertEquals("QUEUE_ACCEPTED", jobRow(silent.jobNo()).getResultEvidence());
    }

    /** 等装纸等太久，先记成结果不明；之后打印机回话了，照样改成完成。 */
    @Test
    void lateDeviceConfirmationSettlesAnUncertainJob() throws Exception {
        var phone = new LocalAgent("confirm-late", "ANDROID");
        phone.testPrint("paper-out");
        var attempt = phone.claim().getFirst();
        assertEquals("ACK", phone.report(attempt, ObservedPrintStatus.UNKNOWN, PrintEvidenceLevel.NONE));
        assertEquals("UNKNOWN", jobRow(attempt.jobNo()).getDeliveryStage());
        assertEquals("ACK", phone.report(attempt, ObservedPrintStatus.CONFIRMED, PrintEvidenceLevel.DEVICE_CONFIRMED));
        assertEquals("COMPLETED", jobRow(attempt.jobNo()).getDeliveryStage());
        phone.testPrint("next");
        assertEquals(1, phone.claim().size());
    }

    /** 能报的只有这一种组合；电脑代理看不到出纸，仍然什么凭证都不能报。 */
    @Test
    void deviceConfirmationIsRefusedFromDesktopAndForOtherStatuses() throws Exception {
        var desktop = new LocalAgent("confirm-desktop", "WINDOWS");
        desktop.testPrint("job");
        var onDesktop = desktop.claim().getFirst();
        assertEquals("REJECTED", desktop.report(onDesktop, ObservedPrintStatus.CONFIRMED, PrintEvidenceLevel.DEVICE_CONFIRMED));
        assertEquals("ACCEPTED", jobRow(onDesktop.jobNo()).getDeliveryStage());

        var phone = new LocalAgent("confirm-other", "ANDROID");
        phone.testPrint("job");
        var onPhone = phone.claim().getFirst();
        assertEquals("REJECTED", phone.report(onPhone, ObservedPrintStatus.ACCEPTED, PrintEvidenceLevel.DEVICE_CONFIRMED));
        assertEquals("REJECTED", phone.report(onPhone, ObservedPrintStatus.UNKNOWN, PrintEvidenceLevel.DEVICE_CONFIRMED));
        for (var level : List.of(PrintEvidenceLevel.PROVIDER_CONFIRMED, PrintEvidenceLevel.MANUAL_CONFIRMED, PrintEvidenceLevel.QUEUE_ACCEPTED))
            assertEquals("REJECTED", phone.report(onPhone, ObservedPrintStatus.CONFIRMED, level));
        assertEquals("ACCEPTED", jobRow(onPhone.jobNo()).getDeliveryStage());
    }

    /** 试印不重试：没送出去就直接失败，再按一次才有下一张。 */
    @Test
    void testPrintThatNeverReachedThePrinterFailsAtOnce() throws Exception {
        var phone = new LocalAgent("test-no-retry", "ANDROID");
        phone.testPrint("first");
        var attempt = phone.claim().getFirst();
        assertEquals("ACK", phone.report(attempt, ObservedPrintStatus.NOT_ACCEPTED, PrintEvidenceLevel.NONE, true));
        assertEquals("FAILED", jobRow(attempt.jobNo()).getDeliveryStage());
        assertTrue(phone.claim().isEmpty());
        phone.testPrint("again");
        assertNotEquals(attempt.jobNo(), phone.claim().getFirst().jobNo());
    }

    /** 改地址：手机先在心跳里报过新地址、打印机手上没有没了结的票，才改得了；还没领的票跟着去新地址。 */
    @Test
    void addressChangeWaitsForTheHeartbeatAndAFreePrinter() throws Exception {
        var phone = new LocalAgent("readdress", "ANDROID");
        String next = "192.168.1.60:9100";
        phone.testPrint("held");
        var held = phone.claim().getFirst();
        phone.testPrint("waiting");
        assertEquals("print.printerUncertain",
                assertThrows(PrintFailure.class, () -> phone.changeAddress("busy", next)).key());
        assertEquals("ACK", phone.report(held, ObservedPrintStatus.ACCEPTED, PrintEvidenceLevel.NONE));
        assertEquals("print.physicalRegistrationRequired",
                assertThrows(PrintFailure.class, () -> phone.changeAddress("unseen", next)).key());
        phone.beat(next);
        phone.changeAddress("seen", next);
        var moved = phone.claim().getFirst();
        assertEquals(held.connectionRevision() + 1, moved.connectionRevision());
        assertEquals(next, phone.codec.tree(moved.connection()).path("config").path("queueName").asText());
    }

    /** 进程不是 UTC 时，开关存过第二次，之后的单照样自动出；存之前的单仍然不补。 */
    @Test
    void savingThePolicyAgainDoesNotSilenceTicketsOutsideUtc() {
        var zone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Taipei"));
        try {
            var actor = new PrintActor("MAIN", "EZONE", "SZONE", "MERCHANT", "ADMIN", "zone", Set.of("biz:print:device",
                    "biz:print:config", "biz:print:read", "SOURCE_ORDER_READ"));
            var devices = context.getBean(PrintDeviceService.class);
            var printer = devices.createPrinter(new CreatePrinterReq("SZONE", "Zone", 58,
                    new Connection("CLOUD", context.getBean(FakeCloud.class).adapterCode(), "testuser", "ZONESN01", null,
                            Map.of(), null, Map.of("user", "testuser", "ukey", "testkey"))), proofAction(actor, "zone-printer"))
                    .targetNo();
            devices.changeStatus(printer, new ChangeStatusReq(devices.getPrinter(printer, actor).printer().revision(),
                    "ACTIVE", "acceptance"), proofAction(actor, "zone-active"));
            var routes = context.getBean(PrintRouteService.class);
            var route = routes.createRoute(new CreateRouteReq("SZONE", "ORDER_PAID"), proofAction(actor, "zone-route")).targetNo();
            routes.createRouteVersion(route, new CreateRouteVersionReq(0L, List.of(new RouteRule("default", 0,
                    new RoutePredicate(List.of()), List.of(new RouteTarget("main", printer, 1, true,
                            new TemplateSelection(TemplateSelectionMode.SCENE_DEFAULT, "STANDARD_58", null, null)))))),
                    proofAction(actor, "zone-version"));
            routes.publishRoute(route, 1, new PublishRouteReq(1L, 0L), proofAction(actor, "zone-publish"));
            var trigger = context.getBean(PrintSceneRegistry.class).require("ORDER_PAID").definition()
                    .path("triggers").get(0).asText();
            // 新建后的版本号也是 0，两次都带 0：第一次新建，第二次更新
            for (int save = 1; save <= 2; save++)
                context.getBean(PrintScenePolicyService.class).saveScenePolicy("ORDER_PAID",
                        new SaveScenePolicyReq("SZONE", 0L, new Policy(true, false, Set.of(trigger), null, 15, 120, 3,
                                60, 600, Map.of(), new PrintOutputOptions(false, PdfOutputProfile.ORIGINAL_ROLL))),
                        proofAction(actor, "zone-policy-" + save));

            var facade = context.getBean(PrintFacade.class);
            assertEquals(1, facade.onFact(zoneFact("AFTER", trigger, Instant.now().plusSeconds(2))).jobNos().size());
            assertTrue(facade.onFact(zoneFact("BEFORE", trigger, Instant.now().minusSeconds(60))).jobNos().isEmpty());
        } finally {
            TimeZone.setDefault(zone);
        }
    }

    private PrintFactRef zoneFact(String no, String trigger, Instant at) {
        var payload = context.getBean(PrintJsonCodec.class)
                .freeze(context.getBean(PrintSceneRegistry.class).require("ORDER_PAID").example());
        var ref = new PrintFactRef("MAIN", "EZONE", "SZONE", "SUB_ORDER", no, "1", "ORDER_PAID", payload.sha256());
        context.getBean(FakeSource.class).fact = new PrintFact(ref, "ORDER-" + no, "SUB-" + no, trigger, "PAY-" + no, at, 1,
                payload, Printability.READY, null, List.of());
        return ref;
    }

    @Test
    void negativePaginationCannotDisableQueryBounds() {
        var devices = context.getBean(PrintDeviceService.class);
        assertThrows(
                PrintFailure.class,
                () ->
                        devices.listPrinters(
                                new ListPrintersQuery("S2", null, null, null, 1, -1),
                                flowActor("read")));
        assertThrows(
                PrintFailure.class,
                () ->
                        devices.listPrinters(
                                new ListPrintersQuery("S2", null, null, null, 0, 20),
                                flowActor("read")));
    }

    /** 公共请求防重的内存版：同键同人返回首次结果，内容不同报冲突，失败释放占位。 */
    static final class MemoryIdempotency implements ai.neargo.shop.spi.idempotency.RequestIdempotencyPort {
        record Receipt(String userNo, String hash, Object result) {}

        final Map<String, Receipt> rows = new java.util.concurrent.ConcurrentHashMap<>();

        public <T> T execute(String key, String endpoint, String userNo, Class<T> type, java.util.function.Supplier<T> action) {
            return execute(key, endpoint, userNo, null, type, action);
        }

        public <T> T execute(String key, String endpoint, String userNo, String hash, Class<T> type,
                java.util.function.Supplier<T> action) {
            if (key == null || key.isBlank()) return action.get();
            String id = endpoint + "|" + key;
            var prior = rows.putIfAbsent(id, new Receipt(userNo, hash, null));
            if (prior != null) {
                if (!java.util.Objects.equals(prior.userNo(), userNo)) throw new IllegalStateException("NOT_FOUND");
                if (prior.hash() != null && !prior.hash().equals(hash)) throw new IllegalStateException("CONFLICT");
                if (prior.result() == null) throw new ConcurrentRequestException();
                return type.cast(prior.result());
            }
            T result = action.get();
            rows.put(id, new Receipt(userNo, hash, result));
            return result;
        }

        public <T> java.util.Optional<T> findCompleted(String key, String endpoint, String userNo, String hash, Class<T> type) {
            var r = rows.get(endpoint + "|" + key);
            return r == null || r.result() == null ? java.util.Optional.empty() : java.util.Optional.of(type.cast(r.result()));
        }

        public void releasePending(String key, String endpoint, String userNo) {
            rows.computeIfPresent(endpoint + "|" + key,
                    (k, r) -> r.result() == null && java.util.Objects.equals(r.userNo(), userNo) ? null : r);
        }
    }

    /** 统一审计的内存版。 */
    static final class MemoryAudit implements ai.neargo.shop.spi.platform.AuditLogPort {
        record Row(String action, String target, String detail) {}

        final List<Row> rows = new java.util.concurrent.CopyOnWriteArrayList<>();

        public void record(String action, String target, String detail) {
            rows.add(new Row(action, target, detail));
        }

        public long countSince(String action, long since) {
            return rows.stream().filter(r -> r.action().equals(action)).count();
        }
    }
}
