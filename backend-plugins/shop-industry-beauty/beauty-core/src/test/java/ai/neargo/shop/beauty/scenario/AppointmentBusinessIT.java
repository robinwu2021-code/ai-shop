package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.config.BeautyAppointmentConfiguration;
import ai.neargo.shop.beauty.config.BeautyCatalogConfiguration;
import ai.neargo.shop.beauty.config.BeautyWriteGuardConfiguration;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.entity.BtyAppointmentOperation;
import ai.neargo.shop.beauty.job.AppointmentRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.beauty.service.impl.AppointmentRecovery;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.member.GuestRegistrationPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.spi.resource.ResourceBookingPort;
import ai.neargo.shop.spi.resource.ResourceCandidatesPort;
import ai.neargo.shop.spi.resource.ResourceFactsPort;
import ai.neargo.shop.spi.resource.ResourcePlanContract;
import ai.neargo.shop.spi.resource.ResourceSourceAuthorityPort;
import ai.neargo.shop.spi.schedule.ScheduleWindowsPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import java.nio.file.Path;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Real private MySQL/source/fence/services. External catalog/personnel/resource owner are explicit controlled
 * fixtures.
 */
class AppointmentBusinessIT extends BeautyExecutionFixture {
    private final ObjectMapper json = new ObjectMapper();
    private final ControlledOwner owner = new ControlledOwner();
    private boolean allowed = true;
    private boolean customerAllowed = true;
    private boolean guestClaimed;
    private String revokedActor;
    private boolean occupied;
    private boolean otherOccupied;
    private boolean failTerminal;
    private long quotePrice = 1000;
    private Long goodsRevision = 7L;
    private final OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1)
            .truncatedTo(ChronoUnit.DAYS).plusHours(10);

    @BeforeEach
    void database() throws Exception {
        initialize("BtyAppointmentArrangement", "BtyAppointmentOperation");
        new ResourceDatabasePopulator(new ClassPathResource("platform-write-fixture.sql")).execute(database.source);
        login(LoginUser.consumer("USR1", "customer"));
        seed("ind_store_policy", "industry_code", "BEAUTY", "policy_no", "P", "store_no", "S", "current_policy_version_no", "PV",
                "status", "ACTIVE", "version", 1L);
        seed("ind_config_revision", "config_kind", "STORE_POLICY", "store_no", "S", "policy_version_no", "PV", "policy_no", "P", "revision_index", 1,
                "booking_ahead_days", 30, "cancel_rule", "{\"freeCancelBeforeMinutes\":60,"
                        + "\"allowCustomerCancel\":true}", "allowed_modes", "[\"PREPAID_SINGLE\"]",
                "effective_at", T0.minusYears(1), "schema_version", 1, "snapshot_hash", "a".repeat(64));
        definition(17, 3, 4, List.of(), "REQ");
    }
    private void login(LoginUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null,
                List.of()));
    }
    private ApplicationContextRunner business() {
        return business(owner);
    }

    private ApplicationContextRunner business(ResourceBookingPort resources) {
        return business(resources, null);
    }

    private ApplicationContextRunner business(ResourceBookingPort resources,
            Function<ResourceCandidatesPort.CapacityQuery, List<ResourceCandidatesPort.Capacity>> nativeCapacity) {
        return runner().withUserConfiguration(BeautyCatalogConfiguration.class, BeautyAppointmentConfiguration.class,
                        BeautyWriteGuardConfiguration.class)
                .withBean(ObjectMapper.class, () -> json)
                .withBean(ResourceBookingPort.class, () -> resources)
                .withBean(CustomerIdentityPort.class, () -> (context, q) -> {
                    outside();
                    assertThat(q.customerRef()).isEqualTo("MEMBER_TICKET");
                    return new CustomerIdentityPort.ResolvedCustomer("USR1");
                })
                .withBean(MerchantOperatorAccessPort.class, () -> q -> allowed && !q.operatorNo().equals(revokedActor)
                        && Set.of("biz:booking:manage", "biz:customer").contains(q.permission())
                        && (customerAllowed || !"biz:customer".equals(q.permission())))
                .withBean(ServiceCatalogFactsPort.class, () -> new ServiceCatalogFactsPort() {
                    @Override public Store store(String number) {
                        outside();
                        return new Store("E", number, "Store", null, "ACTIVE", "always", "address",
                                new StoreSalesCatalogPort.Snapshot("E", number, null, 0, null, 0, null, false, null,
                                        null));
                    }
                    @Override public Service service(String store, String sku) {
                        outside();
                        return new Service(store(store), sku, "G", "Service", null, quotePrice, 17,
                                goodsRevision, 0L);
                    }
                })
                .withBean(ResourceCandidatesPort.class, () -> new ResourceCandidatesPort() {
                    @Override public List<ResourceFactsPort.ResourceFact> candidates(Query query) {
                        outside(); return List.of(new ResourceFactsPort.ResourceFact("R1", ResourceFactsPort.Type.STAFF,
                                null, "P1", "Technician", 1, false),
                                new ResourceFactsPort.ResourceFact("R2", ResourceFactsPort.Type.STAFF,
                                null, "P2", "Second", 1, false));
                    }
                    @Override public List<Capacity> capacity(CapacityQuery query) {
                        outside();
                        if (nativeCapacity != null) {
                            return nativeCapacity.apply(query);
                        }
                        if (!occupied) { return List.of(); }
                        boolean excluded = query.replacement() != null;
                        if (excluded) {
                            var proof = query.replacement();
                            assertThat(proof.binding().sourceType()).isEqualTo("BEAUTY_APPOINTMENT");
                            assertThat(owner.receipts.values()).anySatisfy(receipt ->
                                    assertThat(receipt.binding()).isEqualTo(proof.binding()));
                            assertThat(owner.allHolds.get(proof.target().holdNo()).status()).isEqualTo("CONFIRMED");
                        }
                        assertThat(query.factAt()).isAfter(query.from());
                        int used = (excluded ? 0 : 1) + (otherOccupied ? 1 : 0);
                        return List.of(new Capacity("R1", start.minusMinutes(5).toInstant(),
                                start.plusMinutes(25).toInstant(), 1, used));
                    }
                })
                .withBean(PersonnelFactsPort.class, () -> q -> {
                    outside(); return List.of("P1", "P2").stream().map(p -> new PersonnelFactsPort.PersonnelFact(p,
                            "A" + p, "S", p, "L", true, Instant.EPOCH, null, List.of("TECH"),
                            List.of(new PersonnelFactsPort.Qualification("Q" + p, "S", "G", "SKU", "L",
                                    Instant.EPOCH, null)))).toList();
                })
                .withBean(ScheduleWindowsPort.class, () -> q -> {
                    outside(); return q.resourceNos().stream().map(no -> new ScheduleWindowsPort.Window(no, "S",
                            "A", q.startAt(), q.endAt(), List.of("RULE"))).toList();
                });
    }
    private void outside() { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); }
    private PreviewMyAppointmentReq preview(int qty) {
        return new PreviewMyAppointmentReq("S", List.of(new AppointmentItemReq("SKU", qty)), start, "P1");
    }
    @Test
    void createsOnlyAfterIndependentConfirmAndKeepsSeparateArrangementRevision() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(2));
            assertThat(p.policyVersionNo()).isEqualTo("PV");
            assertThat(p.items()).hasSize(2);
            assertThat(p.assignments().get(1).startAt()).isAfterOrEqualTo(p.assignments().getFirst().endAt());
            var result = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "CREATE");
            assertThat(result.status()).isEqualTo("CONFIRMED");
            assertThat(owner.accepts.values().stream().map(ResourceBookingPort.Accept::action))
                    .containsExactly("RESERVE", "CONFIRM");
            var detail = service.getMyAppointment("USR1", result.appointmentNo());
            assertThat(detail.appointment().arrangementRevision()).isEqualTo(1);
            assertThat(detail.appointment().revision()).isGreaterThan(1);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_command WHERE status IN ('SUCCEEDED','REJECTED')",
                    Integer.class)).isEqualTo(2);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_revision "
                    + "WHERE applying_key IS NOT NULL", Integer.class)).isZero();
            // 按交易库设计填值（美业-预约功能 Y3、Y4、Y5）：预约类型、人数，预约内容的行类型与状态
            assertThat(sql.queryForMap("SELECT appointment_kind, party_size FROM ord_appointment"))
                    .containsEntry("appointment_kind", "SERVICE").containsEntry("party_size", 1);
            assertThat(sql.queryForList("SELECT DISTINCT party_size FROM ord_appointment_revision", Integer.class))
                    .containsExactly(1);
            assertThat(sql.queryForList("SELECT CONCAT(item_kind,'/',status) FROM ord_appointment_item", String.class))
                    .containsExactly("SERVICE/CONFIRMED", "SERVICE/CONFIRMED");
            for (var original : owner.decisions.values()) {
                assertThat(owner.authority.query(new ResourceSourceAuthorityPort.Request(original.binding(), "USR1",
                        "CONSUMER", "USR"))).isEqualTo(original);
            }
            assertThatThrownBy(() -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(p.previewNo(), List.of(), null), "REUSE"))
                    .isInstanceOf(BizException.class);
        });
    }
    @Test
    void lostAcceptResponseReplaysIdenticalPersistedKeyAndPayload() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(p.previewNo(), List.of(), null);
            owner.loseAccept = true;
            var first = service.createMyAppointment("USR1", req, "LOST");
            assertThat(first.status()).isEqualTo("HELD"); assertThat(first.operationState()).isEqualTo("PENDING");
            var accepted = owner.accepts.values().iterator().next();
            assertThat(sql.queryForObject("SELECT status FROM ord_appointment_command WHERE request_key=?",
                    String.class, accepted.key())).isEqualTo("SENT");
            var next = service.createMyAppointment("USR1", req, "LOST");
            assertThat(next.appointmentNo()).isEqualTo(first.appointmentNo());
            assertThat(next.status()).isEqualTo("CONFIRMED");
            assertThat(owner.replayed).contains(accepted);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment", Integer.class)).isEqualTo(1);
        });
    }
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void recoveryReconcilesOriginalWithoutMintingUserThenAwaitsAuthenticatedConfirm(CapturedOutput output) {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(p.previewNo(), List.of(), null);
            owner.loseExecute = true;
            var pending = service.createMyAppointment("USR1", req, "UNKNOWN");
            assertThat(pending.operationState()).isEqualTo("PENDING");
            SecurityContextHolder.clearContext();
            sql.update("UPDATE bty_appointment_operation SET next_retry_at=?", T0);
            var run = new AppointmentRecoveryJob(context.getBean(AppointmentRecovery.class)).run(null);
            assertThat(run.status()).isEqualTo(JobStatus.FAILED);
            assertThat(run.error()).isEqualTo("APPOINTMENT_RECOVERY_PENDING");
            assertThat(run.detail()).contains("attempted=1 completed=0 pending=1 failed=0");
            assertThat(output).contains("beauty.appointment.recovery_handoff operationNo="
                    + pending.operationNo() + " nextAction=AUTHENTICATED_SAME_KEY_REPLAY");
            assertThat(owner.accepts).hasSize(1);
            assertThat(sql.queryForObject("SELECT status FROM ord_appointment", String.class)).isEqualTo("HELD");
            login(LoginUser.consumer("USR1", "customer"));
            assertThat(service.createMyAppointment("USR1", req, "UNKNOWN").status()).isEqualTo("CONFIRMED");
        });
    }
    @Test
    void recoveryReplaysFromTheBoundCommandWhenTheLegacyReceiptCopyIsMissing() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var preview = service.previewMyAppointment("USR1", preview(1));
            owner.loseExecute = true;
            var pending = service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(preview.previewNo(), List.of(), null), "BOUND-COMMAND");
            assertThat(pending.operationState()).isEqualTo("PENDING");
            sql.update("UPDATE bty_appointment_operation SET receipt=NULL,next_retry_at=? WHERE operation_no=?",
                    T0, pending.operationNo());
            SecurityContextHolder.clearContext();

            context.getBean(AppointmentRecovery.class).scanReport();

            assertThat(sql.queryForObject("SELECT status FROM ord_appointment_command WHERE change_no=? AND action='RESERVE'",
                    String.class, pending.operationNo())).isEqualTo("SUCCEEDED");
            assertThat(owner.accepts).hasSize(1);
        });
    }

    @Test
    void canonicalRecoveryClaimsTheDueRevisionEvenWhenTheOldScannerWouldSkipIt() {
        business().withPropertyValues("shop.booking.rsv-canonical.enabled=true").run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            owner.loseExecute = true;
            var pending = service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(p.previewNo(), List.of(), null), "REVISION-SCAN");
            sql.update("UPDATE ord_appointment_revision SET next_retry_at=? WHERE change_no=?", T0,
                    pending.operationNo());
            sql.update("UPDATE bty_appointment_operation SET next_retry_at='2099-01-01' WHERE operation_no=?",
                    pending.operationNo());
            SecurityContextHolder.clearContext();

            var scan = context.getBean(AppointmentRecovery.class).scanReport();

            assertThat(scan.attempted()).isOne();
            assertThat(scan.pending()).isOne();
            assertThat(sql.queryForObject("SELECT status FROM ord_appointment_command WHERE change_no=? "
                    + "AND action='RESERVE'", String.class, pending.operationNo())).isEqualTo("SUCCEEDED");
            assertThat(context.getBean(AppointmentRecovery.class).scanReport().attempted()).isZero();
        });
    }

    @Test
    void canonicalCreationReplayAndRecoveryNeedNoLegacyOperationTable() {
        sql.execute("DROP TABLE bty_appointment_operation");
        business().withPropertyValues("shop.booking.rsv-canonical.enabled=true").run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var preview = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(preview.previewNo(), List.of(), null);
            owner.loseExecuteAction = "CONFIRM";
            var first = service.createMyAppointment("USR1", req, "CANONICAL-CREATE");
            assertThat(first.operationState()).isEqualTo("PENDING");
            assertThat(owner.accepts).hasSize(2);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment", Integer.class)).isOne();
            SecurityContextHolder.clearContext();
            sql.update("UPDATE ord_appointment_revision SET next_retry_at=? WHERE change_no=?",
                    T0, first.operationNo());

            var scan = context.getBean(AppointmentRecovery.class).scanReport();
            assertThat(scan.completed()).isOne();
            login(LoginUser.consumer("USR1", "customer"));
            var replay = service.createMyAppointment("USR1", req, "CANONICAL-CREATE");
            assertThat(replay.status()).isEqualTo("CONFIRMED");
            assertThat(replay.appointmentNo()).isEqualTo(first.appointmentNo());
            assertThat(replay.operationNo()).isEqualTo(first.operationNo());
            assertThat(service.getMyAppointment("USR1", first.appointmentNo()).appointment().status())
                    .isEqualTo("CONFIRMED");
            var another = service.previewMyAppointment("USR1", preview(1));
            assertThatThrownBy(() -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(another.previewNo(), List.of(), null), "CANONICAL-CREATE"))
                    .isInstanceOf(BizException.class);
            assertThat(owner.accepts).hasSize(2);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM sys_idempotent", Integer.class)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment", Integer.class)).isOne();
        });
    }

    @Test
    @EnabledIfSystemProperty(named = "beauty.test.canonical-host-classes", matches = ".+")
    void staffBookingRecoversAndReplacesRealCanonicalReservationsWithoutAnOperationTable() throws Exception {
        sql.execute("DROP TABLE bty_appointment_operation");
        int created = 0;
        for (String ddl : BeautyIndustryDatabaseIT.statements("db/n_trade/V1__trade_design.sql")) {
            if (ddl.startsWith("CREATE TABLE `rsv_")) {
                sql.execute(ddl);
                created++;
            }
        }
        assertThat(created).isEqualTo(7);
        for (int n = 1; n <= 2; n++) {
            sql.update("""
                    INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,resource_type,personnel_no,name,
                        capacity,status) VALUES ('MAIN','E',?,'STAFF',?,'Technical QA',1,'ACTIVE')
                    """, "R" + n, "P" + n);
            sql.update("""
                    INSERT INTO rsv_personnel_skill (tenant_no,entity_no,skill_no,personnel_no,store_no,
                        goods_no,sku_no,status,valid_from) VALUES ('MAIN','E',?,?,'S','G','SKU','VERIFIED',?)
                    """, "K" + n, "P" + n, T0.minusYears(1));
        }
        var location = Path.of(System.getProperty("beauty.test.canonical-host-classes"));
        try (var fixture = new CanonicalResourceNativeFixture(location)) {
            business(fixture.port(), fixture::capacity).withPropertyValues("shop.booking.rsv-canonical.enabled=true").run(context -> {
                fixture.connect(context, sql.queryForObject("SELECT DATABASE()", String.class));
                login(LoginUser.merchantByUser("M1", "QA"));
                var service = context.getBean(AppointmentService.class);
                var p = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                        List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
                var req = new CreateAppointmentReq(p.previewNo(), null, List.of(), null);
                var submitted = service.createAppointment("E", "S", "M1", req, "NATIVE-HOST-QA");
                assertThat(submitted.operationState()).isEqualTo("PENDING");
                sql.update("UPDATE ord_appointment_revision SET next_retry_at=? WHERE change_no=?",
                        T0, submitted.operationNo());
                SecurityContextHolder.clearContext();
                assertThat(context.getBean(AppointmentRecovery.class).scanReport().completed()).isOne();
                login(LoginUser.merchantByUser("M1", "QA"));
                var replay = service.createAppointment("E", "S", "M1", req, "NATIVE-HOST-QA");
                assertThat(replay.appointmentNo()).isEqualTo(submitted.appointmentNo());
                assertThat(replay.status()).isEqualTo("CONFIRMED");
                assertThat(service.getAppointment("E", "S", "M1", submitted.appointmentNo())
                        .appointment().status()).isEqualTo("CONFIRMED");
                assertThat(sql.queryForObject("SELECT status FROM rsv_booking", String.class)).isEqualTo("CONFIRMED");
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking_unit WHERE status='CONFIRMED'",
                        Integer.class)).isPositive();
                assertThat(sql.queryForObject("SELECT COALESCE(SUM(held_qty),0) FROM rsv_resource_bucket",
                        Integer.class)).isZero();
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment", Integer.class)).isOne();

                var items = List.of(new AppointmentItemReq("SKU", 1));
                var rejectedStart = start.plusHours(2);
                var resource = sql.queryForObject("SELECT DISTINCT resource_no FROM rsv_booking_unit", String.class);
                var sameTech = List.of(new AppointmentAssignmentReq(0, "REQ", resource, null));
                var rejectedPreview = service.previewAppointmentChange("E", "S", "M1", replay.appointmentNo(),
                        new PreviewAppointmentChangeReq(replay.revision(), items, rejectedStart, sameTech));
                sql.update("""
                        INSERT INTO rsv_resource_bucket (tenant_no,entity_no,resource_no,bucket_no,start_at,end_at,
                            capacity,status,unit) VALUES ('MAIN','E',?,'CLOSED-QA',?, ?,1,'CLOSED','SLOT')
                        """, resource, rejectedStart.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                        rejectedStart.plusMinutes(5).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime());
                var rejected = service.changeAppointment("E", "S", "M1", replay.appointmentNo(),
                        new ChangeAppointmentReq(rejectedPreview.previewNo(), replay.revision(), "QA closed", null),
                        "NATIVE-REPLACE-REJECTED");
                assertThat(rejected.operationState()).isEqualTo("REJECTED");
                assertThat(service.getAppointment("E", "S", "M1", replay.appointmentNo())
                        .appointment().startAt()).isEqualTo(start);
                assertThat(sql.queryForList("SELECT status FROM rsv_booking", String.class))
                        .containsExactly("CONFIRMED");

                var changedStart = start.plusMinutes(5);
                var change = service.previewAppointmentChange("E", "S", "M1", replay.appointmentNo(),
                        new PreviewAppointmentChangeReq(replay.revision(), items, changedStart, sameTech));
                var changeReq = new ChangeAppointmentReq(change.previewNo(), replay.revision(), "QA overlap", null);
                fixture.dropResponseFor("REPLACE");
                var changing = service.changeAppointment("E", "S", "M1", replay.appointmentNo(), changeReq,
                        "NATIVE-REPLACE");
                assertThat(changing.operationState()).isEqualTo("PENDING");
                sql.update("UPDATE ord_appointment_revision SET next_retry_at=? WHERE change_no=?",
                        T0, changing.operationNo());
                SecurityContextHolder.clearContext();
                assertThat(context.getBean(AppointmentRecovery.class).scanReport().completed()).isOne();
                login(LoginUser.merchantByUser("M1", "QA"));
                var changed = service.changeAppointment("E", "S", "M1", replay.appointmentNo(), changeReq,
                        "NATIVE-REPLACE");
                assertThat(changed.operationNo()).isEqualTo(changing.operationNo());
                assertThatThrownBy(() -> service.changeAppointment("E", "S", "M1", replay.appointmentNo(),
                        new ChangeAppointmentReq(change.previewNo(), replay.revision(), "different", null),
                        "NATIVE-REPLACE")).isInstanceOf(BizException.class);
                assertThat(sql.queryForObject("""
                        SELECT COUNT(*) FROM rsv_booking old JOIN rsv_booking next
                          ON old.replaced_by_hold_no=next.hold_no AND next.replaces_hold_no=old.hold_no
                        WHERE old.is_current=0 AND old.termination_reason='RESCHEDULED' AND next.is_current=1
                        """, Integer.class)).isOne();
                assertThat(service.getAppointment("E", "S", "M1", replay.appointmentNo())
                        .appointment().startAt()).isEqualTo(changedStart);
                assertThat(sql.queryForList("SELECT status FROM rsv_booking ORDER BY id", String.class))
                        .containsExactly("RELEASED", "CONFIRMED");
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_command "
                        + "WHERE action='REPLACE' AND status='SUCCEEDED'", Integer.class)).isOne();

                String otherResource = "R1".equals(resource) ? "R2" : "R1";
                var otherTech = List.of(new AppointmentAssignmentReq(0, "REQ", otherResource, null));
                var swap = service.previewAppointmentChange("E", "S", "M1", replay.appointmentNo(),
                        new PreviewAppointmentChangeReq(changed.revision(), items, changedStart, otherTech));
                fixture.dropResponseFor("RELEASE");
                var swapped = service.changeAppointment("E", "S", "M1", replay.appointmentNo(),
                        new ChangeAppointmentReq(swap.previewNo(), changed.revision(), "QA swap tech", null),
                        "NATIVE-REPLACE-TECH");
                assertThat(swapped.operationState()).isEqualTo("SUCCEEDED");
                assertThat(sql.queryForList("""
                        SELECT DISTINCT resource_no FROM rsv_booking_unit WHERE status='CONFIRMED'
                        """, String.class)).containsExactly(otherResource);
                assertThat(sql.queryForObject("""
                        SELECT SUM(confirmed_qty) FROM rsv_resource_bucket WHERE resource_no=?
                        """, Integer.class, resource)).isZero();

                var request = new CancelAppointmentReq(swapped.revision(), "QA release");
                var cancel = service.cancelAppointment("E", "S", "M1", replay.appointmentNo(), request, "NATIVE-CANCEL");
                assertThat(cancel.operationState()).isEqualTo("PENDING");
                assertThat(sql.queryForList("SELECT status FROM rsv_booking", String.class))
                        .containsExactly("RELEASED", "RELEASED", "RELEASED");
                sql.update("UPDATE ord_appointment_revision SET next_retry_at=? WHERE change_no=?",
                        T0, cancel.operationNo());
                SecurityContextHolder.clearContext();
                assertThat(context.getBean(AppointmentRecovery.class).scanReport().completed()).isOne();
                login(LoginUser.merchantByUser("M1", "QA"));
                var cancelled = service.cancelAppointment("E", "S", "M1", replay.appointmentNo(), request,
                        "NATIVE-CANCEL");
                assertThat(cancelled.operationNo()).isEqualTo(cancel.operationNo());
                assertThat(cancelled.status()).isEqualTo("CANCELLED");
                assertThat(service.getAppointment("E", "S", "M1", replay.appointmentNo()).appointment().status())
                        .isEqualTo("CANCELLED");
                assertThatThrownBy(() -> service.cancelAppointment("E", "S", "M1", replay.appointmentNo(),
                        new CancelAppointmentReq(replay.revision(), "Changed reason"), "NATIVE-CANCEL"))
                        .isInstanceOf(BizException.class);
                assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_command "
                        + "WHERE action='RELEASE' AND status='SUCCEEDED'", Integer.class)).isOne();
                assertThat(sql.queryForObject("SELECT COALESCE(SUM(held_qty+confirmed_qty),0) FROM rsv_resource_bucket",
                        Integer.class)).isZero();
            });
        }
    }

    @Test
    void failedReplaceKeepsOriginalArrangementAndSuccessfulChangePreservesHistory() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var root = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "FIRST");
            var change = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new
                    PreviewMyAppointmentChangeReq(
                    root.revision(), start.plusHours(2), List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            owner.reject = "REPLACE";
            var rejected = service.changeMyAppointment("USR1", root.appointmentNo(),
                    new ChangeAppointmentReq(change.previewNo(), root.revision(), "change", null), "REJECT");
            assertThat(rejected.operationState()).isEqualTo("REJECTED");
            assertThat(service.getMyAppointment("USR1", root.appointmentNo()).appointment().startAt()).isEqualTo(start);
            owner.reject = null;
            var accepted = service.changeMyAppointment("USR1", root.appointmentNo(),
                    new ChangeAppointmentReq(change.previewNo(), root.revision(), "change", null), "CHANGE");
            assertThat(accepted.status()).isEqualTo("CONFIRMED");
            // 每次变更一行修订（§2.6 第 4–6 项）：新约生效后被取代、被拒的改约留作历史、重试的改约生效
            assertThat(sql.queryForList("SELECT status FROM ord_appointment_revision ORDER BY id", String.class))
                    .containsExactly("SUPERSEDED", "REJECTED", "CONFIRMED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_item", Integer.class)).isEqualTo(2);
            // 改约生效后，被取代那一版的预约内容取消，当前版的为已确认（Y5）
            assertThat(sql.queryForList("SELECT status FROM ord_appointment_item ORDER BY id", String.class))
                    .containsExactly("CANCELLED", "CONFIRMED");
            assertThatThrownBy(() -> service.cancelMyAppointment("USR1", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "old"), "STALE")).isInstanceOf(BizException.class);
        });
    }
    @Test
    void exactConsumerNamespaceSourceSpoofAndCurrentMerchantRevocationAreRejected() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var root = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "FIRST");
            login(LoginUser.consumer("OTHER", "other"));
            assertThatThrownBy(() -> service.getMyAppointment("OTHER",
                    root.appointmentNo())).isInstanceOf(BizException.class);
            login(LoginUser.merchantByUser("USR1", "merchant"));
            assertThatThrownBy(() -> service.getMyAppointment("USR1",
                    root.appointmentNo())).isInstanceOf(BizException.class);
            allowed = false;
            assertThatThrownBy(() -> service.getAppointment("E", "S", "USR1",
                    root.appointmentNo())).isInstanceOf(BizException.class);
            login(LoginUser.consumer("USR1", "customer"));
            var b = owner.receipts.values().iterator().next().binding();
            var forged = new ResourceSourceAuthorityPort.Binding(b.tenantNo(), b.entityNo(), b.storeNo(), "FAKE",
                    b.sourceType(), b.sourceNo(), b.sourceRevision(), b.action(), b.commandHash(), b.planHash());
            assertThat(owner.authority.freeze(new ResourceSourceAuthorityPort.Request(forged, "USR1", "CONSUMER",
                    "USR"))
                    .state()).isEqualTo(ResourceSourceAuthorityPort.State.UNKNOWN);
        });
    }
    @Test
    void confirmRejectionRequiresActualReleaseAndNoMoneySourceMayBypassProof() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            assertThatThrownBy(() -> service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of("FAKE_PAYMENT"), null), "MONEY")).isInstanceOf(BizException.class);
            owner.reject = "CONFIRM";
            var held = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "HELD");
            assertThat(held.status()).isEqualTo("HELD");
                    assertThat(held.operationState()).isEqualTo("RELEASE_REQUIRED");
            owner.reject = null;
            var cancelled = service.cancelMyAppointment("USR1", held.appointmentNo(),
                    new CancelAppointmentReq(held.revision(), "cleanup"), "RELEASE");
            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            assertThat(owner.hold.status()).isEqualTo("RELEASED");
        });
    }
    @Test
    void immutableExpiredPermissionDoesNotReleaseFenceOrRenewOnQuery() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(p.previewNo(), List.of(), null);
            owner.freezeOnly = true;
            var pending = service.createMyAppointment("USR1", req, "EXPIRED");
            assertThat(pending.operationState()).isEqualTo("PENDING");
            var binding = owner.receipts.values().iterator().next().binding();
            sql.update("UPDATE ord_appointment_command SET permitted_at=?,valid_until=?", T0.minusDays(2),
                    T0.minusDays(1));
            var request = new ResourceSourceAuthorityPort.Request(binding, "USR1", "CONSUMER", "USR");
            String previous = sql.queryForObject("SELECT receipt FROM bty_appointment_operation WHERE operation_no=?",
                    String.class, pending.operationNo());
            sql.update("UPDATE bty_appointment_operation SET receipt=NULL WHERE operation_no=?", pending.operationNo());
            var first = owner.authority.query(request);
            var second = owner.authority.freeze(request);
            sql.update("UPDATE bty_appointment_operation SET receipt=? WHERE operation_no=?",
                    previous, pending.operationNo());
            assertThat(second).isEqualTo(first);
            assertThat(second.validUntil()).isBefore(Instant.now());
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_revision "
                    + "WHERE applying_key IS NOT NULL", Integer.class)).isOne();
            owner.freezeOnly = false;
            assertThat(service.createMyAppointment("USR1", req, "EXPIRED").operationState()).isEqualTo("REJECTED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_revision "
                    + "WHERE applying_key IS NOT NULL", Integer.class)).isZero();
        });
    }
    @Test
    void concurrentlyPreparedDifferentChangeKeysSerializeOnDurableRootBeforeOwnerIo() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var root = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "BASE");
            var a = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new PreviewMyAppointmentChangeReq(
                    root.revision(), start.plusHours(1), List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            var b = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new PreviewMyAppointmentChangeReq(
                    root.revision(), start.plusHours(2), List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            owner.entered = new CountDownLatch(1); owner.proceed = new CountDownLatch(1); owner.freezeOnly = true;
            try (var executor = Executors.newSingleThreadExecutor()) {
                var first = executor.submit(() -> {
                    login(LoginUser.consumer("USR1", "customer"));
                    return service.changeMyAppointment("USR1", root.appointmentNo(),
                            new ChangeAppointmentReq(a.previewNo(), root.revision(), "first", null), "ONE");
                });
                assertThat(owner.entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> service.changeMyAppointment("USR1", root.appointmentNo(),
                        new ChangeAppointmentReq(b.previewNo(), root.revision(), "second", null), "TWO"))
                        .isInstanceOf(BizException.class);
                owner.proceed.countDown();
                assertThat(first.get(5, TimeUnit.SECONDS).operationState()).isEqualTo("PENDING");
            } finally { owner.proceed.countDown(); }
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation WHERE action='CHANGE'",
                    Integer.class)).isOne();
            assertThat(service.getMyAppointment("USR1", root.appointmentNo()).appointment().startAt()).isEqualTo(start);
        });
    }
    @Test
    void requirementQuantitySelectsDistinctQualifiedPeopleAndOldPolicyChangesDoNotRewritePreview() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            sql.update("UPDATE prd_fulfillment_requirement SET qty=2");
            var p = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1)), start, null));
            assertThat(p.assignments()).extracting(a -> a.personnelNo()).containsExactlyInAnyOrder("P1", "P2");
            String bytes = sql.queryForObject("SELECT frozen_plan FROM ord_appointment_revision WHERE preview_no=?",
                    String.class, p.previewNo());
            assertThat(ResourcePlanContract.decode(bytes).demands()).hasSize(2);
            assertThatThrownBy(() -> service.previewMyAppointment("USR1", preview(1))).isInstanceOf(BizException.class);
        });
    }

    @Test
    void merchantCustomerResolutionGuestReferencesReadAndNoShowUseCurrentBookingPermissions() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchantByUser("OWNER_USER", "owner"));
            var p = service.previewAppointment("E", "S", "OWNER_USER", new PreviewAppointmentReq("S", "MEMBER_TICKET",
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            assertThat(sql.queryForObject("SELECT customer_ref FROM ord_appointment_revision WHERE preview_no=?",
                    String.class, p.previewNo())).isEqualTo("USR1");
            var guest = service.previewAppointment("E", "S", "OWNER_USER", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            assertThat(sql.queryForObject("SELECT guest_ref FROM ord_appointment_revision WHERE preview_no=?",
                    String.class, guest.previewNo())).startsWith("BTG");
            var root = service.createAppointment("E", "S", "OWNER_USER",
                    new CreateAppointmentReq(p.previewNo(), "MEMBER_TICKET", List.of(), null), "STAFF_CREATE");
            assertThat(service.listAppointments("E", "S", "OWNER_USER", new AppointmentQuery("S", null, null,
                    "CONFIRMED", "P1", 1, 20, "ASSIGNED")).total()).isEqualTo(1);
            allowed = false;
            assertThatThrownBy(() -> service.cancelAppointment("E", "S", "OWNER_USER", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "revoked"), "REVOKED")).isInstanceOf(BizException.class);
            allowed = true;
            sql.update("UPDATE ord_appointment SET start_at=?", T0.minusDays(1));
            var noShow = service.recordNoShow("E", "S", "OWNER_USER", root.appointmentNo(),
                    new RecordNoShowReq(root.revision(), "not arrived", "EVIDENCE"), "NO_SHOW");
            assertThat(noShow.status()).isEqualTo("NO_SHOW");
            // 爽约的原因与凭证记在预约上（TDD §2.6 第 12 项，原来只在操作日志里）
            assertThat(sql.queryForMap("SELECT cancel_reason, cancel_evidence_ref FROM ord_appointment"))
                    .containsEntry("cancel_reason", "not arrived").containsEntry("cancel_evidence_ref", "EVIDENCE");
            assertThat(owner.hold.status()).isEqualTo("RELEASED");
            // 爽约（取消同理）释放后，预约内容一并取消（Y5）
            assertThat(sql.queryForList("SELECT DISTINCT status FROM ord_appointment_item", String.class))
                    .containsExactly("CANCELLED");
        });
    }
    @Test
    void foreignStoreAppointmentLooksLikeAMissingOne() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchantByUser("OWNER_USER", "owner"));
            var p = service.previewAppointment("E", "S", "OWNER_USER", new PreviewAppointmentReq("S", "MEMBER_TICKET",
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            var root = service.createAppointment("E", "S", "OWNER_USER",
                    new CreateAppointmentReq(p.previewNo(), "MEMBER_TICKET", List.of(), null), "FOREIGN_STORE");
            // 别的门店、别的主体取本店的预约，与取不存在的单号一样回 NOT_FOUND，不泄露单号是否存在
            assertThatThrownBy(() -> service.getAppointment("E", "S2", "OWNER_USER", root.appointmentNo()))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThatThrownBy(() -> service.cancelAppointment("E2", "S", "OWNER_USER", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "foreign"), "FOREIGN_CANCEL"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThatThrownBy(() -> service.getAppointment("E", "S", "OWNER_USER", "MISSING"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThat(service.getAppointment("E", "S", "OWNER_USER", root.appointmentNo()).appointment()
                    .status()).isEqualTo("CONFIRMED");
        });
    }

    @Test
    void explicitOwnerGuestIdentitySurvivesCreationAndClaimedGuestMapsToUser() {
        var guestOwner = org.mockito.Mockito.mock(GuestRegistrationPort.class);
        org.mockito.Mockito.when(guestOwner.get(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.anyString())).thenAnswer(invocation -> {
            outside(); String guest = invocation.getArgument(1);
            if (!"GUE1".equals(guest)) { throw BizException.of(ErrorCode.NOT_FOUND); }
            return new GuestRegistrationPort.GuestFact(guest, guestClaimed ? "CLAIMED" : "REGISTERED",
                    guestClaimed ? "USR1" : null, guestClaimed ? 2 : 1);
        });
        business().withBean(GuestRegistrationPort.class, () -> guestOwner).run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "staff"));
            var request = new PreviewAppointmentReq("S", null, List.of(new AppointmentItemReq("SKU", 1)),
                    List.of(), start, "GUE1");
            var preview = service.previewAppointment("E", "S", "M1", request);
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), "missing"))
                    .isInstanceOf(BizException.class);
            var created = service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, "GUE1"), "guest");
            assertThat(sql.queryForObject("SELECT guest_ref FROM ord_appointment WHERE appointment_no=?",
                    String.class, created.appointmentNo())).isEqualTo("GUE1");
            var beforeClaim = service.previewAppointment("E", "S", "M1", request);
            guestClaimed = true;
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(beforeClaim.previewNo(), null, List.of(), null, "GUE1"), "changed"))
                    .isInstanceOf(BizException.class);
            var claimed = service.previewAppointment("E", "S", "M1", request);
            assertThat(sql.queryForObject("SELECT customer_ref FROM ord_appointment_revision WHERE preview_no=?",
                    String.class, claimed.previewNo())).isEqualTo("USR1");
            assertThatThrownBy(() -> service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S",
                    null, request.items(), List.of(), start, "UNKNOWN"))).isInstanceOf(BizException.class);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void guestCreationReplaysOriginalOperationAfterClaim(boolean unknown) {
        var guests = org.mockito.Mockito.mock(GuestRegistrationPort.class);
        org.mockito.Mockito.when(guests.get(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.eq("GUE1"))).thenAnswer(invocation ->
                new GuestRegistrationPort.GuestFact("GUE1", guestClaimed ? "CLAIMED" : "REGISTERED",
                        guestClaimed ? "USR1" : null, guestClaimed ? 2 : 1));
        business().withBean(GuestRegistrationPort.class, () -> guests).run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "staff"));
            var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start, "GUE1"));
            var request = new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, "GUE1");
            owner.freezeOnly = unknown;
            var original = service.createAppointment("E", "S", "M1", request, "ORIGINAL");
            assertThat(original.operationState()).isEqualTo(unknown ? "PENDING" : "SUCCEEDED");
            guestClaimed = true; owner.freezeOnly = false;
            var replay = assertDoesNotThrow(() -> service.createAppointment("E", "S", "M1", request, "ORIGINAL"));
            assertThat(replay.appointmentNo()).isEqualTo(original.appointmentNo());
            assertThat(replay.operationNo()).isEqualTo(original.operationNo());
            assertThat(replay.operationState()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment", Integer.class)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation", Integer.class)).isOne();
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, "OTHER"), "ORIGINAL"))
                    .isInstanceOf(BizException.class);
            customerAllowed = false;
            assertThat(context.getBean(MerchantOperatorAccessPort.class).allowed(new MerchantOperatorAccessPort.Query(
                    "MAIN", "E", "S", "M1", "MERCHANT", "MCH", "biz:booking:manage"))).isTrue();
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1", request, "ORIGINAL"))
                    .isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation", Integer.class)).isOne();
            customerAllowed = true;
            allowed = false;
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1", request, "ORIGINAL"))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test
    void anotherCurrentlyAuthorizedManagerRecoversRevokedInitiatorsExactCommand() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "first"));
            var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            owner.freezeOnly = true;
            var pending = service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), "ORIGINAL");
            var original = owner.receipts.values().iterator().next().binding();
            revokedActor = "M1";
            var recovery = context.getBean(ServiceOperationRecoveryService.class);
            assertThatThrownBy(() -> recovery.recoverOperation("E", "S", "M1", pending.operationNo()))
                    .isInstanceOf(BizException.class);
            login(LoginUser.merchantByUser("M2", "second"));
            owner.freezeOnly = false;
            assertThat(recovery.recoverOperation("E", "S", "M2", pending.operationNo()).state()).isEqualTo("SUCCEEDED");
            assertThat(owner.receipts.values()).anySatisfy(receipt -> {
                assertThat(receipt.binding()).isEqualTo(original); assertThat(receipt.status()).isEqualTo("SUCCEEDED");
            });
            assertThat(sql.queryForObject("SELECT actor_no FROM bty_appointment_operation WHERE operation_no=?",
                    String.class, pending.operationNo())).isEqualTo("M1");
            assertThat(owner.accepts).hasSize(2);
        });
    }

    @Test
    void bookingRequiresObservedProductRevisionsAndRevalidatesQuoteAtSubmission() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            goodsRevision = null;
            assertThatThrownBy(() -> service.previewMyAppointment("USR1", preview(1))).isInstanceOf(BizException.class);
            goodsRevision = 7L;
            var p = service.previewMyAppointment("USR1", preview(1));
            assertThat(p.items().getFirst().goodsRevision()).isEqualTo(7);
            assertThat(p.items().getFirst().skuRevision()).isZero();
            quotePrice = 1500;
            assertThatThrownBy(() -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(p.previewNo(), List.of(), null), "PRICE_CHANGED"))
                    .isInstanceOf(BizException.class);
            assertThat(owner.accepts).isEmpty();
        });
    }


    @Test
    void terminalSourceRollsBackWithFenceAndReplaysExactlyOnce() {
        business().withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                BeautyFailureInjection.afterCall(BeautyMappers.AppointmentOperationMapper.class, "updateById",
                        row -> failTerminal && row instanceof BtyAppointmentOperation op
                                && Set.of("SUCCEEDED", "REJECTED", "RELEASE_REQUIRED").contains(op.getState()),
                        () -> BeautyFailureInjection.failBeforeCommit("source-terminal-rollback"))))
                .run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(p.previewNo(), List.of(), null);
            failTerminal = true;
            assertThatThrownBy(() -> service.createMyAppointment("USR1", req, "TERMINAL"))
                    .hasMessage("source-terminal-rollback");
            assertThat(sql.queryForObject("SELECT status FROM ord_appointment", String.class)).isEqualTo("HELD");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_revision "
                    + "WHERE applying_key IS NOT NULL", Integer.class)).isOne();
            failTerminal = false;
            var done = service.createMyAppointment("USR1", req, "TERMINAL");
            assertThat(done.status()).isEqualTo("CONFIRMED");
            assertThat(service.createMyAppointment("USR1", req, "TERMINAL").operationNo())
                    .isEqualTo(done.operationNo());
        });
    }

    @Test
    void overlappingReplacementExcludesOnlyItsVerifiedCurrentHold() {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var root = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(), null),
                    "OVERLAP");
            occupied = true;
            var req = new PreviewMyAppointmentChangeReq(root.revision(), start.plusMinutes(5),
                    List.of(new AppointmentItemReq("SKU", 1)), "P1");
            assertThat(service.previewMyAppointmentChange("USR1", root.appointmentNo(), req).previewNo()).isNotBlank();
            otherOccupied = true;
            assertThatThrownBy(() -> service.previewMyAppointmentChange("USR1", root.appointmentNo(), req))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void recoveryFailureDoesNotStarveLaterOriginalTerminal(CapturedOutput output) {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            for (String key : List.of("BROKEN", "PENDING", "LATER")) {
                var p = service.previewMyAppointment("USR1", preview(1));
                owner.freezeOnly = "PENDING".equals(key);
                owner.loseExecute = !owner.freezeOnly;
                owner.reject = "LATER".equals(key) ? "RESERVE" : null;
                service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(), null), key);
            }
            owner.brokenSource = owner.receipts.values().iterator().next().binding().sourceNo();
            sql.update("UPDATE bty_appointment_operation SET next_retry_at='2020-01-01'");
            SecurityContextHolder.clearContext();
            var run = new AppointmentRecoveryJob(context.getBean(AppointmentRecovery.class)).run(null);
            assertThat(run.status()).isEqualTo(JobStatus.FAILED);
            assertThat(run.detail()).contains("attempted=3 completed=1 pending=1 failed=1");
            assertThat(run.error()).isEqualTo("APPOINTMENT_RECOVERY_FAILED");
            assertThat(output).contains("Appointment recovery deferred operation=", "failure=IllegalStateException")
                    .doesNotContain("unavailable original");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation "
                    + "WHERE appointment_no=? AND lease_until IS NULL "
                    + "AND next_retry_at>UTC_TIMESTAMP()+INTERVAL 40 SECOND",
                    Integer.class, owner.brokenSource)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation "
                    + "WHERE state='REJECTED'", Integer.class)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_revision "
                    + "WHERE applying_key IS NOT NULL", Integer.class)).isEqualTo(2);
        });
    }

    @Test
    void defaultMinuteCadenceMakesProgressBeyondFiftyAuthenticationDependentOperations() {
        recoveryAcrossBatches(false);
    }

    @Test
    void liveLeasesAreExcludedBeforeBatchLimitWithoutStealingThem() {
        recoveryAcrossBatches(true);
    }

    private void recoveryAcrossBatches(boolean leased) {
        business().run(context -> {
            owner.authority = context.getBean(ResourceSourceAuthorityPort.class);
            var service = context.getBean(AppointmentService.class);
            for (int i = 0; i < 51; i++) {
                var p = service.previewMyAppointment("USR1", preview(1));
                owner.loseAccept = true;
                var waiting = service.createMyAppointment("USR1",
                        new CreateMyAppointmentReq(p.previewNo(), List.of(), null), "WAIT-" + i);
                assertThat(waiting.operationState()).isEqualTo("PENDING");
            }
            var at = AppointmentPersistence.now();
            sql.update("UPDATE bty_appointment_operation SET next_retry_at=?", at.minusMinutes(1));
            if (leased) {
                sql.update("UPDATE bty_appointment_operation SET lease_until=?", at.plusMinutes(5));
            }
            owner.loseExecuteAction = "CONFIRM";
            var p = service.previewMyAppointment("USR1", preview(1));
            var terminal = service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(p.previewNo(), List.of(), null), "LATER-TERMINAL");
            assertThat(terminal.operationState()).isEqualTo("PENDING");
            sql.update("UPDATE bty_appointment_operation SET next_retry_at=? WHERE operation_no=?",
                    at.minusSeconds(30), terminal.operationNo());
            SecurityContextHolder.clearContext();
            try (var clock = mockStatic(AppointmentPersistence.class, CALLS_REAL_METHODS)) {
                clock.when(AppointmentPersistence::now).thenReturn(at);
                context.getBean(AppointmentRecovery.class).scan();
                if (!leased) {
                    assertThat(sql.queryForObject("SELECT state FROM bty_appointment_operation WHERE operation_no=?",
                            String.class, terminal.operationNo())).isEqualTo("PENDING");
                    // Next default cron, not an immediate second scan before the first batch becomes due again.
                    clock.when(AppointmentPersistence::now).thenReturn(at.plusSeconds(60));
                    context.getBean(AppointmentRecovery.class).scan();
                }
            }
            assertThat(sql.queryForObject("SELECT state FROM bty_appointment_operation WHERE operation_no=?",
                    String.class, terminal.operationNo())).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT status FROM ord_appointment WHERE appointment_no=?",
                    String.class, terminal.appointmentNo())).isEqualTo("CONFIRMED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation "
                    + "WHERE receipt IS NULL AND state='PENDING'", Integer.class)).isEqualTo(51);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation "
                    + "WHERE lease_until IS NOT NULL",
                    Integer.class)).isEqualTo(leased ? 51 : 0);
            assertThat(owner.accepts).hasSize(53); // 51 waiting RESERVE, then the terminal's RESERVE and CONFIRM.
        });
    }

    @Test
    void preservedLegacyRootReadsWithoutInventingArrangementEvidence() throws Exception {
        database = new BeautySchemaMigrationIT();
        database.isolatedDatabase();
        sql = database.sql();
        // 按设计建库（美业私有迁移已退役，第 15 项）；预约在门店交易库的定稿表：没有安排记录的旧预约照样能读
        database.initialize("migrate");
        appointment("LEGACY", "S");
        sql.update("UPDATE ord_appointment SET customer_ref='USR1'");
        new ResourceDatabasePopulator(new ClassPathResource("platform-write-fixture.sql")).execute(database.source);
        business().run(context -> {
            login(LoginUser.merchantByUser("OWNER_USER", "owner"));
            var service = context.getBean(AppointmentService.class);
            var page = service.listAppointments("E", "S", "OWNER_USER",
                    new AppointmentQuery("S", null, null, null, null, 1, 20, null));
            assertThat(page.total()).isOne();
            var detail = service.getAppointment("E", "S", "OWNER_USER", "LEGACY");
            assertThat(detail.appointment().status()).isEqualTo("CONFIRMED");
            assertThat((Object) detail.appointment().arrangementRevision()).isNull();
            assertThat(detail.items()).isEmpty();
            assertThat(detail.availableActions()).isEmpty();
            assertThat(sql.queryForObject("SELECT hold_no FROM ord_appointment", String.class)).isEqualTo("HOLD");
            login(LoginUser.consumer("USR1", "customer"));
            assertThat(service.getMyAppointment("USR1", "LEGACY").availableActions()).isEmpty();
            assertThatThrownBy(() -> service.cancelMyAppointment("USR1", "LEGACY",
                    new CancelAppointmentReq(0L, "legacy"), "LEGACY-CANCEL")).isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM ord_appointment_revision WHERE applying_key IS NOT NULL",
                    Integer.class)).isZero();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_operation", Integer.class)).isZero();
        });
    }

    /** An explicit external-owner fixture. It is never installed as a production provider or admission proof. */
    private final class ControlledOwner implements ResourceBookingPort {
        ResourceSourceAuthorityPort authority;
        final Map<String, Accept> accepts = new LinkedHashMap<>();
        final Map<String, Receipt> receipts = new LinkedHashMap<>();
        final Map<String, ResourceSourceAuthorityPort.Decision> decisions = new LinkedHashMap<>();
        final List<Accept> replayed = new ArrayList<>();
        final AtomicInteger sequence = new AtomicInteger();
        boolean loseAccept; boolean loseExecute; boolean loseQuery; boolean freezeOnly; String reject;
        CountDownLatch entered; CountDownLatch proceed;
        Hold hold;
        String brokenSource;
        String loseExecuteAction;
        final Map<String, Hold> allHolds = new LinkedHashMap<>();
        @Override public Receipt accept(Actor actor, Accept req) {
            outside();
            if (entered != null) {
                entered.countDown();
                try { if (!proceed.await(5, TimeUnit.SECONDS)) { throw new IllegalStateException("fixture timeout"); } }
                catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new
                        IllegalStateException(failure); }
            }
            var previous = accepts.putIfAbsent(req.key(), req);
            if (previous != null) { assertThat(req).isEqualTo(previous); replayed.add(req); }
            var receipt = receipts.computeIfAbsent(req.key(), key -> {
                var b = new ResourceSourceAuthorityPort.Binding("MAIN", "E", "S", "CMD" + sequence.incrementAndGet(),
                        req.sourceType(), req.sourceNo(), req.sourceRevision(), req.action(),
                        IdempotencyScope.requestHash(json.writeValueAsString(req)),
                                ResourcePlanContract.hash(req.frozenPayload()));
                return new Receipt(b, "OWNER", "ACCEPTED", 0, req.expectedOwnerVersion(), req.target(),
                        req.frozenPayload(), null, null);
            });
            if (loseAccept) { loseAccept = false; throw new IllegalStateException("controlled lost accept response"); }
            return receipt;
        }
        @Override public Optional<Receipt> query(Actor actor, Scope scope, String command) {
            outside();
            if (loseQuery) { loseQuery = false; throw new IllegalStateException("controlled unavailable query"); }
            return receipts.values().stream().filter(r -> r.binding().commandNo().equals(command)).findFirst();
        }
        @Override public Receipt execute(Actor actor, Scope scope, String command) {
            outside();
            var original = query(actor, scope, command).orElseThrow();
            if (!"ACCEPTED".equals(original.status())) { return original; }
            var b = original.binding();
            var decision = authority.freeze(new ResourceSourceAuthorityPort.Request(b, actor.operatorNo(),
                    actor.realm(), actor.subjectKind()));
            assertThat(decision.state()).isEqualTo(ResourceSourceAuthorityPort.State.AUTHORIZED);
            decisions.put(b.commandNo(), decision);
            if (freezeOnly) { throw new IllegalStateException("controlled pending original command"); }
            boolean rejected = b.action().equals(reject) || !decision.validUntil().isAfter(Instant.now());
            String result;
            if (rejected) { result = "{}"; }
            else {
                String state = "RESERVE".equals(b.action()) ? "HELD" : "RELEASE".equals(b.action()) ? "RELEASED" :
                        "CONFIRMED";
                String no = hold == null || "REPLACE".equals(b.action()) ? "H" + sequence.incrementAndGet() :
                        hold.holdNo();
                hold = new Hold(no, state, hold == null ? 0 : hold.version() + 1, 1, b.sourceRevision(),
                        original.expectedOwnerVersion() + 1, b.planHash());
                allHolds.put(no, hold);
                result = json.writeValueAsString(Map.of("holdNo", no, "status", state, "ownerRevision",
                        hold.ownerVersion()));
            }
            var terminal = new Receipt(b, "OWNER", rejected ? "REJECTED" : "SUCCEEDED", 1,
                    original.expectedOwnerVersion(), original.target(), original.frozenPayload(), result,
                    rejected ? "CAPACITY_UNAVAILABLE" : null);
            receipts.replaceAll((key, value) -> value.binding().equals(b) ? terminal : value);
            if (loseExecute || b.action().equals(loseExecuteAction)) {
                loseExecuteAction = null; loseExecute = false; loseQuery = true; throw new
                    IllegalStateException("controlled lost execute response"); }
            return terminal;
        }
        @Override public Hold queryHold(Actor actor, ResourceSourceAuthorityPort.Binding binding, String no) {
            outside(); assertThat(hold.holdNo()).isEqualTo(no); return hold;
        }
        @Override public Optional<Receipt> reconcile(ResourceSourceAuthorityPort.Binding binding) {
            outside();
            if (binding.sourceNo().equals(brokenSource)) { throw new IllegalStateException("unavailable original"); }
            return receipts.values().stream().filter(r -> r.binding().equals(binding)).findFirst();
        }
        @Override public Hold reconcileHold(ResourceSourceAuthorityPort.Binding binding, String no) {
            outside(); return allHolds.get(no);
        }
    }
}
