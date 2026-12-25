package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import ai.neargo.job.api.JobStatus;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.config.BeautyAppointmentConfiguration;
import ai.neargo.shop.beauty.config.BeautyCatalogConfiguration;
import ai.neargo.shop.beauty.config.BeautyWriteGuardConfiguration;
import ai.neargo.shop.beauty.dto.PreviewAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.AppointmentAssignmentReq;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.AppointmentPreviewVO;
import ai.neargo.shop.beauty.dto.AppointmentQuery;
import ai.neargo.shop.beauty.dto.AppointmentVO;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.CancelAppointmentReq;
import ai.neargo.shop.beauty.dto.ChangeAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateAppointmentReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewAppointmentReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentChangeReq;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.RecordNoShowReq;
import ai.neargo.shop.beauty.job.AppointmentRecoveryJob;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.ServiceOperationRecoveryService;
import ai.neargo.shop.beauty.service.impl.AppointmentRecovery;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.beauty.booking.policy.ResourcePlanContract;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 预约在行业库的本地事务（TDD-美业预约收口行业库 §2.2、§2.5 B3）：真 MySQL、真资源预约引擎（{@code rsv_*} 与
 * {@code bty_appointment*} 同库同事务）；商品目录、人员资格、平台任职、权限是受控夹具。
 */
class AppointmentBusinessIT extends BeautyExecutionFixture {
    private final ObjectMapper json = new ObjectMapper();
    private boolean allowed = true;
    private boolean customerAllowed = true;
    private String revokedActor;
    private boolean failSettle;
    private long quotePrice = 1000;
    private Long goodsRevision = 7L;
    private final OffsetDateTime start = OffsetDateTime.now(ZoneId.of("Asia/Taipei")).plusDays(1)
            .truncatedTo(ChronoUnit.DAYS).plusHours(18).withOffsetSameInstant(ZoneOffset.UTC);

    @BeforeEach
    void database() throws Exception {
        initialize("BtyAppointmentArrangement");
        new ResourceDatabasePopulator(new ClassPathResource("platform-write-fixture.sql")).execute(database.source);
        login(LoginUser.consumer("USR1", "customer"));
        seed("ind_store_policy", "industry_code", "BEAUTY", "policy_no", "P", "store_no", "S", "current_policy_version_no", "PV",
                "status", "ACTIVE", "version", 1L);
        seed("ind_config_revision", "config_kind", "STORE_POLICY", "store_no", "S", "policy_version_no", "PV", "policy_no", "P", "revision_index", 1,
                "booking_ahead_days", 30, "cancel_rule", "{\"freeCancelBeforeMinutes\":60,"
                        + "\"allowCustomerCancel\":true}", "allowed_modes", "[\"PREPAID_SINGLE\"]",
                "effective_at", T0.minusYears(1), "schema_version", 1, "snapshot_hash", "a".repeat(64));
        definition(17, 3, 4, List.of(), "REQ");
        BookingSeed.staff(sql, 2);
    }
    private void login(LoginUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null,
                List.of()));
    }
    private ApplicationContextRunner business() {
        return runner().withUserConfiguration(BeautyCatalogConfiguration.class, BeautyAppointmentConfiguration.class,
                        BeautyWriteGuardConfiguration.class)
                .withBean(ObjectMapper.class, () -> json)
                .withBean(StaffEmploymentFactsPort.class, BookingSeed::platform)
                .withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                        BeautyFailureInjection.afterAnyCall(BeautyMappers.AppointmentArrangementMapper.class, "settle",
                                args -> failSettle,
                                () -> BeautyFailureInjection.failBeforeCommit("settle-rollback"))))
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
                                        null), null);
                    }
                    @Override public Service service(String store, String sku) {
                        outside();
                        return new Service(store(store), sku, "G", "Service", null, quotePrice, 17,
                                goodsRevision, 0L, null);
                    }
                    @Override public StoreServices services(String store) {
                        throw new AssertionError("booking never lists services");
                    }
                })
                .withBean(PersonnelFactsPort.class, () -> q -> {
                    outside(); return List.of("P1", "P2").stream().map(p -> new PersonnelFactsPort.PersonnelFact(p,
                            "A" + p, "S", p, "L", true, Instant.EPOCH, null, List.of("TECH"))).toList();
                });
    }
    private void outside() { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); }
    private PreviewMyAppointmentReq preview(int qty) {
        return preview(qty, start, "P1");
    }
    private PreviewMyAppointmentReq preview(int qty, OffsetDateTime at, String personnel) {
        return new PreviewMyAppointmentReq("S", List.of(new AppointmentItemReq("SKU", qty)), at, personnel);
    }
    private int count(String query, Object... args) {
        return sql.queryForObject(query, Integer.class, args);
    }

    @Test
    void createConfirmsTheBookingInTheSameIndustryTransaction() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(2));
            assertThat(p.policyVersionNo()).isEqualTo("PV");
            assertThat(p.items()).hasSize(2);
            assertThat(p.assignments().get(1).startAt()).isAfterOrEqualTo(p.assignments().getFirst().endAt());
            var result = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(),
                    null), "CREATE");
            assertThat(result.status()).isEqualTo("CONFIRMED");
            assertThat(result.operationState()).isEqualTo("SUCCEEDED");
            var detail = service.getMyAppointment("USR1", result.appointmentNo());
            assertThat(detail.appointment().arrangementRevision()).isEqualTo(1);
            // 预约单、修订、占用同一提交：确认的占用挂在预约单上，修订行就是这次变更（变更号即操作号）
            assertThat(sql.queryForMap("SELECT b.status, b.is_current, b.source_no FROM rsv_booking b "
                    + "JOIN bty_appointment a ON a.hold_no=b.hold_no"))
                    .containsEntry("status", "CONFIRMED").containsEntry("source_no", result.appointmentNo());
            assertThat(sql.queryForMap("SELECT status, action, change_no FROM bty_appointment_revision"))
                    .containsEntry("status", "CONFIRMED").containsEntry("action", "CREATE")
                    .containsEntry("change_no", result.operationNo());
            assertThat(count("SELECT COALESCE(SUM(held_qty),0) FROM rsv_resource_bucket")).isZero();
            assertThat(sql.queryForObject("SELECT party_size FROM bty_appointment", Integer.class)).isEqualTo(1);
            // 记门店时区；时刻照旧存 UTC（5.48）
            assertThat(sql.queryForMap("SELECT timezone, start_at FROM bty_appointment"))
                    .containsEntry("timezone", "Asia/Taipei").containsEntry("start_at", start.toLocalDateTime());
            assertThat(sql.queryForObject("SELECT timezone FROM bty_appointment_revision", String.class))
                    .isEqualTo("Asia/Taipei");
            assertThat(sql.queryForList("SELECT status FROM bty_appointment_item", String.class))
                    .containsExactly("CONFIRMED", "CONFIRMED");
            // 同一预览不能被另一个请求键再用一次
            assertThatThrownBy(() -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(p.previewNo(), List.of(), null), "REUSE"))
                    .isInstanceOf(BizException.class);
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isOne();
        });
    }

    @Test
    void sameKeySameBodyReplaysAndSameKeyDifferentBodyConflicts() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(p.previewNo(), List.of(), null);
            var first = service.createMyAppointment("USR1", req, "KEY");
            var replay = service.createMyAppointment("USR1", req, "KEY");
            assertThat(replay).isEqualTo(first);
            var other = service.previewMyAppointment("USR1", preview(1, start.plusHours(3), "P1"));
            assertThatThrownBy(() -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(other.previewNo(), List.of(), null), "KEY"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            assertThat(count("SELECT COUNT(*) FROM bty_appointment")).isOne();
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isOne();
            // 请求键按操作者分开：另一位顾客用同一个键是另一个请求
            login(LoginUser.consumer("USR2", "second"));
            var second = service.previewMyAppointment("USR2", preview(1, start.plusHours(3), "P1"));
            assertThat(service.createMyAppointment("USR2", new CreateMyAppointmentReq(second.previewNo(), List.of(),
                    null), "KEY").status()).isEqualTo("CONFIRMED");
        });
    }

    @Test
    void createLosingTheSlotIsRejectedAndLeavesNoHold() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var mine = service.previewMyAppointment("USR1", preview(1));
            login(LoginUser.consumer("USR2", "second"));
            var theirs = service.previewMyAppointment("USR2", preview(1));
            assertThat(service.createMyAppointment("USR2", new CreateMyAppointmentReq(theirs.previewNo(), List.of(),
                    null), "THEIRS").status()).isEqualTo("CONFIRMED");
            login(LoginUser.consumer("USR1", "customer"));
            var lost = service.createMyAppointment("USR1", new CreateMyAppointmentReq(mine.previewNo(), List.of(),
                    null), "MINE");
            assertThat(lost.operationState()).isEqualTo("REJECTED");
            assertThat(lost.status()).isEqualTo("CANCELLED");
            assertThat(sql.queryForObject("SELECT reject_code FROM bty_appointment_revision WHERE change_no=?",
                    String.class, lost.operationNo())).isEqualTo("CAPACITY_UNAVAILABLE");
            assertThat(count("SELECT COUNT(*) FROM rsv_booking WHERE is_current=1")).isOne();
            assertThat(count("SELECT COALESCE(SUM(held_qty),0) FROM rsv_resource_bucket")).isZero();
            // 被拒的结果同键重放照原样返回
            assertThat(service.createMyAppointment("USR1", new CreateMyAppointmentReq(mine.previewNo(), List.of(),
                    null), "MINE")).isEqualTo(lost);
        });
    }

    @Test
    void rejectedChangeKeepsTheOriginalAndASuccessfulChangePreservesHistory() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var root = create(service, start, "FIRST");
            var change = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new
                    PreviewMyAppointmentChangeReq(root.revision(), start.plusHours(2),
                    List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            // 预览之后别人先占了新时段：改约在引擎里被拒，原来的占用与安排不动
            login(LoginUser.consumer("USR2", "second"));
            var blocker = create(service, start.plusHours(2), "BLOCK");
            login(LoginUser.consumer("USR1", "customer"));
            var rejected = service.changeMyAppointment("USR1", root.appointmentNo(),
                    new ChangeAppointmentReq(change.previewNo(), root.revision(), "change", null), "REJECT");
            assertThat(rejected.operationState()).isEqualTo("REJECTED");
            assertThat(rejected.status()).isEqualTo("CONFIRMED");
            assertThat(service.getMyAppointment("USR1", root.appointmentNo()).appointment().startAt()).isEqualTo(start);
            login(LoginUser.consumer("USR2", "second"));
            service.cancelMyAppointment("USR2", blocker.appointmentNo(),
                    new CancelAppointmentReq(blocker.revision(), "free"), "FREE");
            login(LoginUser.consumer("USR1", "customer"));
            sql.update("UPDATE bty_appointment SET timezone='UTC'"); // 以前存成 UTC 的预约，改期后跟着记对
            var again = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new
                    PreviewMyAppointmentChangeReq(root.revision(), start.plusHours(2),
                    List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            var accepted = service.changeMyAppointment("USR1", root.appointmentNo(),
                    new ChangeAppointmentReq(again.previewNo(), root.revision(), "change", null), "CHANGE");
            assertThat(accepted.status()).isEqualTo("CONFIRMED");
            assertThat(accepted.revision()).isGreaterThan(root.revision());
            assertThat(sql.queryForMap("SELECT timezone, start_at FROM bty_appointment WHERE appointment_no=?",
                    root.appointmentNo())).containsEntry("timezone", "Asia/Taipei")
                    .containsEntry("start_at", start.plusHours(2).toLocalDateTime());
            assertThat(sql.queryForList("SELECT status FROM bty_appointment_revision WHERE appointment_no=? "
                    + "AND change_no IS NOT NULL ORDER BY arrangement_revision", String.class, root.appointmentNo()))
                    .containsExactly("SUPERSEDED", "REJECTED", "CONFIRMED");
            assertThat(sql.queryForList("SELECT status FROM bty_appointment_item WHERE appointment_no=? ORDER BY id",
                    String.class, root.appointmentNo())).containsExactly("CANCELLED", "CONFIRMED");
            // 旧占用改约释放，新占用确认；当前占用只有一条
            assertThat(sql.queryForList("SELECT CONCAT(status,'/',COALESCE(termination_reason,'-')) FROM rsv_booking "
                    + "WHERE source_no=? ORDER BY id", String.class, root.appointmentNo()))
                    .containsExactly("RELEASED/RESCHEDULED", "CONFIRMED/-");
            assertThatThrownBy(() -> service.cancelMyAppointment("USR1", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "old"), "STALE")).isInstanceOf(BizException.class);
        });
    }

    @Test
    void overlappingChangeCreditsItsOwnHoldButNotOthers() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var root = create(service, start, "OVERLAP");
            var req = new PreviewMyAppointmentChangeReq(root.revision(), start.plusMinutes(5),
                    List.of(new AppointmentItemReq("SKU", 1)), "P1");
            var shifted = service.previewMyAppointmentChange("USR1", root.appointmentNo(), req);
            assertThat(service.changeMyAppointment("USR1", root.appointmentNo(), new ChangeAppointmentReq(
                    shifted.previewNo(), root.revision(), "shift", null), "SHIFT").status()).isEqualTo("CONFIRMED");
            login(LoginUser.consumer("USR2", "second"));
            create(service, start.plusHours(1), "OTHER");
            login(LoginUser.consumer("USR1", "customer"));
            long revision = service.getMyAppointment("USR1", root.appointmentNo()).appointment().revision();
            assertThatThrownBy(() -> service.previewMyAppointmentChange("USR1", root.appointmentNo(),
                    new PreviewMyAppointmentChangeReq(revision, start.plusMinutes(50),
                            List.of(new AppointmentItemReq("SKU", 1)), "P1"))).isInstanceOf(BizException.class);
        });
    }

    @Test
    void concurrentChangesOfOneAppointmentSerializeOnTheRootRow() throws Exception {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var root = create(service, start, "BASE");
            var a = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new PreviewMyAppointmentChangeReq(
                    root.revision(), start.plusHours(1), List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            var b = service.previewMyAppointmentChange("USR1", root.appointmentNo(), new PreviewMyAppointmentChangeReq(
                    root.revision(), start.plusHours(2), List.of(new AppointmentItemReq("SKU", 1)), "P1"));
            var go = new CountDownLatch(1);
            List<Future<MyAppointmentVO>> racers = new ArrayList<>();
            try (var executor = Executors.newFixedThreadPool(2)) {
                for (var pair : List.of(List.of(a.previewNo(), "ONE"), List.of(b.previewNo(), "TWO"))) {
                    racers.add(executor.submit(() -> {
                        login(LoginUser.consumer("USR1", "customer"));
                        go.await(5, TimeUnit.SECONDS);
                        return service.changeMyAppointment("USR1", root.appointmentNo(),
                                new ChangeAppointmentReq(pair.get(0), root.revision(), pair.get(1), null), pair.get(1));
                    }));
                }
                go.countDown();
                int won = 0, lost = 0;
                for (var racer : racers) {
                    try {
                        assertThat(racer.get(10, TimeUnit.SECONDS).status()).isEqualTo("CONFIRMED");
                        won++;
                    } catch (java.util.concurrent.ExecutionException e) {
                        assertThat(e.getCause()).isInstanceOf(BizException.class);
                        lost++;
                    }
                }
                assertThat(won).isOne();
                assertThat(lost).isOne();
            }
            assertThat(count("SELECT COUNT(*) FROM bty_appointment_revision WHERE action='CHANGE' AND status='CONFIRMED'"))
                    .isOne();
            assertThat(count("SELECT COUNT(*) FROM rsv_booking WHERE is_current=1")).isOne();
        });
    }

    @Test
    void cancelReleasesTheHoldAndMoneySourcesCannotBypassProof() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            assertThatThrownBy(() -> service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(),
                    List.of("FAKE_PAYMENT"), null), "MONEY")).isInstanceOf(BizException.class);
            var root = service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(), null),
                    "CREATE");
            var cancelled = service.cancelMyAppointment("USR1", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "cleanup"), "RELEASE");
            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            assertThat(service.cancelMyAppointment("USR1", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "cleanup"), "RELEASE")).isEqualTo(cancelled);
            assertThat(sql.queryForMap("SELECT status, is_current FROM rsv_booking"))
                    .containsEntry("is_current", 0);
            assertThat(count("SELECT COALESCE(SUM(confirmed_qty),0) FROM rsv_resource_bucket")).isZero();
        });
    }

    @Test
    void failureBeforeCommitRollsBackTheWholeChangeAndTheSameKeyRetries() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var p = service.previewMyAppointment("USR1", preview(1));
            var req = new CreateMyAppointmentReq(p.previewNo(), List.of(), null);
            failSettle = true;
            assertThatThrownBy(() -> service.createMyAppointment("USR1", req, "TERMINAL"))
                    .hasMessage("settle-rollback");
            // 一个事务：预约单、修订认领、引擎占用一起回滚
            assertThat(count("SELECT COUNT(*) FROM bty_appointment")).isZero();
            assertThat(count("SELECT COUNT(*) FROM rsv_booking")).isZero();
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment_revision", String.class))
                    .isEqualTo("DRAFT");
            failSettle = false;
            var done = service.createMyAppointment("USR1", req, "TERMINAL");
            assertThat(done.status()).isEqualTo("CONFIRMED");
            assertThat(service.createMyAppointment("USR1", req, "TERMINAL").operationNo())
                    .isEqualTo(done.operationNo());
        });
    }

    @Test
    void recoveryOnlyExpiresStaleDrafts() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var stale = service.previewMyAppointment("USR1", preview(1));
            var live = service.previewMyAppointment("USR1", preview(1, start.plusHours(3), "P1"));
            create(service, start.plusHours(5), "DONE");
            sql.update("UPDATE bty_appointment_revision SET expires_at=? WHERE preview_no=?", T0, stale.previewNo());
            SecurityContextHolder.clearContext();
            var run = new AppointmentRecoveryJob(context.getBean(AppointmentRecovery.class)).run(null);
            assertThat(run.status()).isEqualTo(JobStatus.SUCCESS);
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment_revision WHERE preview_no=?",
                    String.class, stale.previewNo())).isEqualTo("EXPIRED");
            assertThat(sql.queryForObject("SELECT status FROM bty_appointment_revision WHERE preview_no=?",
                    String.class, live.previewNo())).isEqualTo("DRAFT");
            assertThat(context.getBean(AppointmentRecovery.class).scanReport().attempted()).isZero();
            login(LoginUser.consumer("USR1", "customer"));
            assertThatThrownBy(() -> service.createMyAppointment("USR1",
                    new CreateMyAppointmentReq(stale.previewNo(), List.of(), null), "LATE"))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test
    void operationRecoveryReadsTheSettledChangeForAnyCurrentManager() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "first"));
            var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            var created = service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), "ORIGINAL");
            revokedActor = "M1";
            var recovery = context.getBean(ServiceOperationRecoveryService.class);
            assertThatThrownBy(() -> recovery.recoverOperation("E", "S", "M1", created.operationNo()))
                    .isInstanceOf(BizException.class);
            login(LoginUser.merchantByUser("M2", "second"));
            var view = recovery.recoverOperation("E", "S", "M2", created.operationNo());
            assertThat(view.state()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT actor_no FROM bty_appointment_revision WHERE change_no=?",
                    String.class, created.operationNo())).isEqualTo("M1");
        });
    }

    /** 顾客在自己这端指定的人写在每一项上；没指定、由系统排的留空。 */
    @Test
    void consumerChoiceOfTechnicianIsKeptOnEveryItem() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var chosen = service.previewMyAppointment("USR1", preview(2));
            var root = service.createMyAppointment("USR1", new CreateMyAppointmentReq(chosen.previewNo(), List.of(),
                    null), "CHOSEN");
            assertThat(requestedPersonnel(root.appointmentNo())).containsExactly("P1", "P1");

            var any = service.previewMyAppointment("USR1", preview(1, start.plusHours(3), null));
            var open = service.createMyAppointment("USR1", new CreateMyAppointmentReq(any.previewNo(), List.of(),
                    null), "ANY");
            assertThat(requestedPersonnel(open.appointmentNo())).containsOnlyNulls().hasSize(1);
        });
    }

    /** 顾客自己改约是重新说一遍要什么：换了人算新的，不再指定就留空。 */
    @Test
    void consumerChangeReplacesTheChoiceOfTechnician() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var root = create(service, start, "BASE");
            var second = consumerChange(service, root.appointmentNo(), root.revision(), "P2", "TO-P2");
            assertThat(requestedPersonnel(root.appointmentNo())).containsExactly("P2");
            consumerChange(service, root.appointmentNo(), second.revision(), null, "TO-ANY");
            assertThat(requestedPersonnel(root.appointmentNo())).containsOnlyNulls().hasSize(1);
        });
    }

    /** 店里改约、换技师只是安排：顾客原来指定的人不变，店里添的项目没有指定。 */
    @Test
    void storeChangeKeepsTheCustomersChoice() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            var root = create(service, start, "BASE");
            login(LoginUser.merchant("M1", "first"));
            var preview = service.previewAppointmentChange("E", "S", "M1", root.appointmentNo(),
                    new PreviewAppointmentChangeReq(root.revision(), List.of(new AppointmentItemReq("SKU", 2)), start,
                            List.of(new AppointmentAssignmentReq(0, "REQ", null, "P2"))));
            assertThat(preview.preview().assignments().getFirst().personnelNo()).isEqualTo("P2");
            service.changeAppointment("E", "S", "M1", root.appointmentNo(),
                    new ChangeAppointmentReq(preview.previewNo(), root.revision(), "swap", null), "SWAP");
            assertThat(requestedPersonnel(root.appointmentNo())).containsExactly("P1", null);
        });
    }

    /** 店里只说由谁做：是店员的安排，留空，不当成顾客指定。 */
    @Test
    void storeBookingDoesNotClaimTheCustomerChose() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "first"));
            var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)),
                    List.of(new AppointmentAssignmentReq(0, "REQ", null, "P2")), start));
            var root = service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), "STORE");
            assertThat(requestedPersonnel(root.appointmentNo())).containsOnlyNulls().hasSize(1);
        });
    }

    /** 店里标明的顾客指定写到每一项；由谁做另说，两者可以不同。店里再改约换人，指定不变。 */
    @Test
    void storeBookingRecordsWhomTheCustomerAskedFor() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "first"));
            var asked = storeBooking(service, List.of(), "P2", start, "ASKED");
            assertThat(asked.preview().assignments().getFirst().personnelNo()).isEqualTo("P2");
            assertThat(requestedPersonnel(asked.root().appointmentNo())).containsExactly("P2");
            var instead = storeBooking(service, List.of(new AppointmentAssignmentReq(0, "REQ", null, "P1")), "P2",
                    start.plusDays(1), "INSTEAD");
            assertThat(instead.preview().assignments().getFirst().personnelNo()).isEqualTo("P1");
            assertThat(requestedPersonnel(instead.root().appointmentNo())).containsExactly("P2");
            assertThatThrownBy(() -> new PreviewAppointmentReq("S", null, List.of(new AppointmentItemReq("SKU", 1)),
                    List.of(), start, null, " ")).isInstanceOf(BizException.class);
        });
    }

    @Test
    void storeChangeKeepsWhatTheStoreRecorded() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "first"));
            var root = storeBooking(service, List.of(), "P2", start, "ASKED").root();
            var preview = service.previewAppointmentChange("E", "S", "M1", root.appointmentNo(),
                    new PreviewAppointmentChangeReq(root.revision(), List.of(new AppointmentItemReq("SKU", 1)), start,
                            List.of(new AppointmentAssignmentReq(0, "REQ", null, "P1"))));
            service.changeAppointment("E", "S", "M1", root.appointmentNo(),
                    new ChangeAppointmentReq(preview.previewNo(), root.revision(), "swap", null), "SWAP");
            assertThat(requestedPersonnel(root.appointmentNo())).containsExactly("P2");
        });
    }

    /** 第三批 AC6、AC7、AC8：两项各指定各的；改约没说的沿用、说了的按这次，说明全按这次时没标的就取消；清单按项返回。 */
    @Test
    void eachItemKeepsItsOwnRequestedPerson() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "first"));
            var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1, "P2"), new AppointmentItemReq("SKU", 1, "P1"),
                            new AppointmentItemReq("SKU", 1)), List.of(), start));
            assertThat(preview.assignments()).extracting(each -> each.personnelNo()).startsWith("P2", "P1");
            String no = service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), "ITEMS").appointmentNo();
            assertThat(requestedPersonnel(no)).containsExactly("P2", "P1", null);
            assertThat(service.getAppointment("E", "S", "M1", no).appointment().items())
                    .extracting(item -> item.requestedStaff() == null ? null : item.requestedStaff().personnelNo())
                    .containsExactly("P2", "P1", null);

            var plain = new AppointmentItemReq("SKU", 1);
            var third = new AppointmentItemReq("SKU", 1, "P2");
            restate(service, no, List.of(plain, plain, third), null, "KEEP");
            assertThat(requestedPersonnel(no)).containsExactly("P2", "P1", "P2");
            restate(service, no, List.of(plain, plain, third), true, "STATED");
            assertThat(requestedPersonnel(no)).containsExactly(null, null, "P2");
        });
    }

    private void restate(AppointmentService service, String no, List<AppointmentItemReq> items, Boolean stated,
            String key) {
        long revision = sql.queryForObject("SELECT version FROM bty_appointment WHERE appointment_no=?", Long.class, no);
        var preview = service.previewAppointmentChange("E", "S", "M1", no,
                new PreviewAppointmentChangeReq(revision, items, start, List.of(), stated));
        service.changeAppointment("E", "S", "M1", no,
                new ChangeAppointmentReq(preview.previewNo(), revision, "change", null), key);
    }

    private record StoreBooking(AppointmentPreviewVO preview, AppointmentVO root) { }

    private StoreBooking storeBooking(AppointmentService service, List<AppointmentAssignmentReq> assignments,
            String asked, OffsetDateTime at, String key) {
        var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                List.of(new AppointmentItemReq("SKU", 1)), assignments, at, null, asked));
        return new StoreBooking(preview, service.createAppointment("E", "S", "M1",
                new CreateAppointmentReq(preview.previewNo(), null, List.of(), null), key));
    }

    private MyAppointmentVO consumerChange(AppointmentService service, String appointment, long revision,
            String personnel, String key) {
        var preview = service.previewMyAppointmentChange("USR1", appointment, new PreviewMyAppointmentChangeReq(
                revision, start, List.of(new AppointmentItemReq("SKU", 1)), personnel));
        return service.changeMyAppointment("USR1", appointment,
                new ChangeAppointmentReq(preview.previewNo(), revision, "change", null), key);
    }

    /** 当前生效的各项上顾客指定的人，按服务先后。 */
    private List<String> requestedPersonnel(String appointment) {
        return sql.queryForList("SELECT requested_personnel_no FROM bty_appointment_item WHERE appointment_no=? "
                + "AND status='CONFIRMED' ORDER BY sequence_no", String.class, appointment);
    }

    private MyAppointmentVO create(AppointmentService service, OffsetDateTime at, String key) {
        var actor = ai.neargo.shop.auth.SecurityUtils.requireUser().userNo();
        var p = service.previewMyAppointment(actor, preview(1, at, "P1"));
        var created = service.createMyAppointment(actor, new CreateMyAppointmentReq(p.previewNo(), List.of(), null), key);
        assertThat(created.status()).isEqualTo("CONFIRMED");
        return created;
    }


    @Test
    void requirementQuantitySelectsDistinctQualifiedPeopleAndOldPolicyChangesDoNotRewritePreview() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            sql.update("UPDATE prd_fulfillment_requirement SET qty=2");
            var p = service.previewMyAppointment("USR1", new PreviewMyAppointmentReq("S",
                    List.of(new AppointmentItemReq("SKU", 1)), start, null));
            assertThat(p.assignments()).extracting(a -> a.personnelNo()).containsExactlyInAnyOrder("P1", "P2");
            String bytes = sql.queryForObject("SELECT frozen_plan FROM bty_appointment_revision WHERE preview_no=?",
                    String.class, p.previewNo());
            assertThat(ResourcePlanContract.decode(bytes).demands()).hasSize(2);
            assertThatThrownBy(() -> service.previewMyAppointment("USR1", preview(1))).isInstanceOf(BizException.class);
        });
    }

    @Test
    void merchantCustomerResolutionGuestReferencesReadAndNoShowUseCurrentBookingPermissions() {
        business().run(context -> {
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchantByUser("OWNER_USER", "owner"));
            var p = service.previewAppointment("E", "S", "OWNER_USER", new PreviewAppointmentReq("S", "MEMBER_TICKET",
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            assertThat(sql.queryForObject("SELECT customer_ref FROM bty_appointment_revision WHERE preview_no=?",
                    String.class, p.previewNo())).isEqualTo("USR1");
            var guest = service.previewAppointment("E", "S", "OWNER_USER", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start));
            assertThat(sql.queryForObject("SELECT guest_ref FROM bty_appointment_revision WHERE preview_no=?",
                    String.class, guest.previewNo())).startsWith("BTG");
            var root = service.createAppointment("E", "S", "OWNER_USER",
                    new CreateAppointmentReq(p.previewNo(), "MEMBER_TICKET", List.of(), null), "STAFF_CREATE");
            assertThat(service.listAppointments("E", "S", "OWNER_USER", new AppointmentQuery("S", null, null,
                    "CONFIRMED", "P1", 1, 20, "ASSIGNED", null)).total()).isEqualTo(1);
            allowed = false;
            assertThatThrownBy(() -> service.cancelAppointment("E", "S", "OWNER_USER", root.appointmentNo(),
                    new CancelAppointmentReq(root.revision(), "revoked"), "REVOKED")).isInstanceOf(BizException.class);
            allowed = true;
            sql.update("UPDATE bty_appointment SET start_at=?", T0.minusDays(1));
            var noShow = service.recordNoShow("E", "S", "OWNER_USER", root.appointmentNo(),
                    new RecordNoShowReq(root.revision(), "not arrived", "EVIDENCE"), "NO_SHOW");
            assertThat(noShow.status()).isEqualTo("NO_SHOW");
            // 爽约的原因与凭证记在预约上（TDD §2.6 第 12 项，原来只在操作日志里）
            assertThat(sql.queryForMap("SELECT cancel_reason, cancel_evidence_ref FROM bty_appointment"))
                    .containsEntry("cancel_reason", "not arrived").containsEntry("cancel_evidence_ref", "EVIDENCE");
            assertThat(sql.queryForObject("SELECT is_current FROM rsv_booking", Integer.class)).isZero();
            // 爽约（取消同理）释放后，预约内容一并取消（Y5）
            assertThat(sql.queryForList("SELECT DISTINCT status FROM bty_appointment_item", String.class))
                    .containsExactly("CANCELLED");
        });
    }

    @Test
    void foreignStoreAppointmentLooksLikeAMissingOne() {
        business().run(context -> {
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
        business().run(context -> {
            guest("GUE1");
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
            assertThat(sql.queryForObject("SELECT guest_ref FROM bty_appointment WHERE appointment_no=?",
                    String.class, created.appointmentNo())).isEqualTo("GUE1");
            var beforeClaim = service.previewAppointment("E", "S", "M1", request);
            claimed("GUE1", "USR1");
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(beforeClaim.previewNo(), null, List.of(), null, "GUE1"), "changed"))
                    .isInstanceOf(BizException.class);
            var claimed = service.previewAppointment("E", "S", "M1", request);
            assertThat(sql.queryForObject("SELECT customer_ref FROM bty_appointment_revision WHERE preview_no=?",
                    String.class, claimed.previewNo())).isEqualTo("USR1");
            assertThatThrownBy(() -> service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S",
                    null, request.items(), List.of(), start, "UNKNOWN"))).isInstanceOf(BizException.class);
        });
    }

    @Test
    void guestCreationReplaysOriginalOperationAfterClaim() {
        business().run(context -> {
            guest("GUE1");
            var service = context.getBean(AppointmentService.class);
            login(LoginUser.merchant("M1", "staff"));
            var preview = service.previewAppointment("E", "S", "M1", new PreviewAppointmentReq("S", null,
                    List.of(new AppointmentItemReq("SKU", 1)), List.of(), start, "GUE1"));
            var request = new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, "GUE1");
            var original = service.createAppointment("E", "S", "M1", request, "ORIGINAL");
            assertThat(original.operationState()).isEqualTo("SUCCEEDED");
            claimed("GUE1", "USR1");
            var replay = assertDoesNotThrow(() -> service.createAppointment("E", "S", "M1", request, "ORIGINAL"));
            assertThat(replay.appointmentNo()).isEqualTo(original.appointmentNo());
            assertThat(replay.operationNo()).isEqualTo(original.operationNo());
            assertThat(replay.operationState()).isEqualTo("SUCCEEDED");
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment", Integer.class)).isOne();
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_revision WHERE change_no IS NOT NULL", Integer.class)).isOne();
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1",
                    new CreateAppointmentReq(preview.previewNo(), null, List.of(), null, "OTHER"), "ORIGINAL"))
                    .isInstanceOf(BizException.class);
            customerAllowed = false;
            assertThat(context.getBean(MerchantOperatorAccessPort.class).allowed(new MerchantOperatorAccessPort.Query(
                    "MAIN", "E", "S", "M1", "MERCHANT", "MCH", "biz:booking:manage"))).isTrue();
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1", request, "ORIGINAL"))
                    .isInstanceOf(BizException.class);
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM bty_appointment_revision WHERE change_no IS NOT NULL", Integer.class)).isOne();
            customerAllowed = true;
            allowed = false;
            assertThatThrownBy(() -> service.createAppointment("E", "S", "M1", request, "ORIGINAL"))
                    .isInstanceOf(BizException.class);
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
            assertThat(sql.queryForObject("SELECT COUNT(*) FROM rsv_booking", Integer.class)).isZero();
        });
    }

    @Test
    void exactConsumerNamespaceSourceSpoofAndCurrentMerchantRevocationAreRejected() {
        business().run(context -> {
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
        });
    }
}
