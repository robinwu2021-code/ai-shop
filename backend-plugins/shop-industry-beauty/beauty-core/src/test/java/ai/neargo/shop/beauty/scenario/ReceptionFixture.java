package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.config.BeautyAppointmentConfiguration;
import ai.neargo.shop.beauty.config.BeautyCatalogConfiguration;
import ai.neargo.shop.beauty.config.BeautyWriteGuardConfiguration;
import ai.neargo.shop.beauty.dto.AppointmentItemReq;
import ai.neargo.shop.beauty.dto.CheckInReq;
import ai.neargo.shop.beauty.dto.CreateMyAppointmentReq;
import ai.neargo.shop.beauty.dto.MyAppointmentVO;
import ai.neargo.shop.beauty.dto.PreviewMyAppointmentReq;
import ai.neargo.shop.beauty.dto.PublishServiceDefinitionVersionReq;
import ai.neargo.shop.beauty.dto.ReceptionIdentityProof;
import ai.neargo.shop.beauty.entity.BtyServiceSubmission;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.ServiceCatalogFactsPort;
import ai.neargo.shop.spi.product.StoreSalesCatalogPort;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/** Real private MySQL/source/fence/services. External catalog/personnel/resource owner are explicit controlled
 * fixtures.
 */
abstract class ReceptionFixture extends BeautyExecutionFixture {
    final ObjectMapper json = new ObjectMapper();
    boolean allowed = true;
    /** 别的主体的会员号，会员域说不存在。 */
    static final String FOREIGN_MEMBER = "M-FOREIGN";
    String proofUser = "USR1";
    volatile Instant clockAt;
    final Clock receptionClock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return clockAt == null ? Instant.now() : clockAt; }
    };
    boolean customerAllowed = true;
    /** 平台回答的主体、门店与任职；要让人停用或离职的用例换掉它。 */
    StaffEmploymentFactsPort employments = BookingSeed.platform();
    String catalogEntity = "E";
    String catalogStatus = "ACTIVE";
    boolean guestClaimed;
    String revokedActor;
    /** Fails the audit row written in the same transaction as a reception state change. */
    /** 在哪一步注入失败：ARRIVE 标到店、EXCEPTION 接待异常核对、OPEN 开单写提交；空 = 不注入。 */
    String failAt;
    long quotePrice = 1000;
    Long goodsRevision = 7L;
    final OffsetDateTime start = OffsetDateTime.now(ZoneId.of("Asia/Taipei")).plusDays(1)
            .truncatedTo(ChronoUnit.DAYS).plusHours(18).withOffsetSameInstant(ZoneOffset.UTC);

    @BeforeEach
    void database() throws Exception {
        initialize("BtyAppointmentArrangement", "BtyReceptionOperation",
                "BtyArrivalChallenge");
        new ResourceDatabasePopulator(new ClassPathResource("platform-write-fixture.sql")).execute(database.source);
        login(LoginUser.consumer("USR1", "customer"));
        seed("ind_store_policy", "industry_code", "BEAUTY", "policy_no", "P", "store_no", "S", "current_policy_version_no", "PV",
                "status", "ACTIVE", "version", 1L);
        seed("ind_config_revision", "config_kind", "STORE_POLICY", "store_no", "S", "policy_version_no", "PV", "policy_no", "P", "revision_index", 1,
                "booking_ahead_days", 30, "cancel_rule", "{\"freeCancelBeforeMinutes\":60,"
                        + "\"allowCustomerCancel\":true}", "allowed_modes", "[\"PREPAID_SINGLE\"]",
                "effective_at", T0.minusYears(1), "schema_version", 1, "snapshot_hash", "a".repeat(64));
        // 服务定义归商品域（TDD §2.8 P5）：第 1 版，美业字段里的版本号就是 "1"
        definition(17, 3, 4, List.of(), "REQ");
        sql.update("UPDATE ind_config_revision SET snapshot_hash=?", IdempotencyScope.requestHash(
                T0.minusYears(1).atOffset(ZoneOffset.UTC).toString(), "30", "60", "true", "PREPAID_SINGLE"));
        BookingSeed.staff(sql, 2);
    }
    /** 平台认的本店在职人员。 */
    List<String> staff = List.of("P1", "P2");
    /** 不对顾客公开的。 */
    Set<String> hiddenStaff = Set.of();
    /** 查任职时抛它（平台暂时读不到）。 */
    RuntimeException personnelFailure;
    /** 本店两间共享房（容量 2），全天可约；有房间需求的服务用。 */
    void rooms() {
        for (String room : List.of("ROOM1", "ROOM2")) {
            sql.update("INSERT INTO rsv_resource (tenant_no,entity_no,resource_no,store_no,resource_type,name,capacity,"
                    + "status) VALUES ('MAIN','E',?,'S','ROOM',?,2,'ACTIVE')", room, room);
            sql.update("INSERT INTO rsv_schedule_rule (tenant_no,entity_no,rule_no,rule_type,resource_no,store_no,"
                    + "timezone,weekday_mask,start_minute,end_minute,end_day_offset,valid_from,status) VALUES "
                    + "('MAIN','E',?,'WEEKLY',?,'S','UTC',127,0,0,1,'2020-01-01','ACTIVE')", "W" + room, room);
        }
    }
    void login(LoginUser user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null,
                List.of()));
    }
    ApplicationContextRunner business() {
        return runner().withUserConfiguration(BeautyCatalogConfiguration.class, BeautyAppointmentConfiguration.class,
                        BeautyWriteGuardConfiguration.class)
                .withBean(ObjectMapper.class, () -> json)
                .withBean(StaffEmploymentFactsPort.class, () -> employments)
                .withBean(CustomerIdentityPort.class, () -> new CustomerIdentityPort() {
                    @Override public ResolvedCustomer resolveReference(
                            EntitlementContext context, ReferenceQuery q) {
                        throw new AssertionError("legacy reference cannot authorize reception");
                    }
                    @Override public ResolvedCustomer verifyConsumerProof(EntitlementContext context, String code) {
                        outside(); return new ResolvedCustomer(proofUser);
                    }
                    @Override public ResolvedCustomer resolveCounterReference(
                            EntitlementContext context, CounterReferenceQuery q) {
                        outside();
                        if (FOREIGN_MEMBER.equals(q.memberNo())) { throw BizException.of(ErrorCode.NOT_FOUND); }
                        return new ResolvedCustomer("USR1");
                    }
                    @Override public ResolvedCustomer resolveClaimReference(
                            EntitlementContext context, ReferenceQuery q) {
                        outside(); return new ResolvedCustomer("USR1");
                    }
                })
                .withBean(MerchantOperatorAccessPort.class, () -> q -> allowed && !q.operatorNo().equals(revokedActor)
                        && Set.of("biz:booking:manage", "biz:customer").contains(q.permission())
                        && (customerAllowed || !"biz:customer".equals(q.permission())))
                .withBean(ServiceCatalogFactsPort.class, () -> new ServiceCatalogFactsPort() {
                    @Override public Store store(String number) {
                        outside();
                        return new Store(catalogEntity, number, "Store", null, catalogStatus, "always", "address",
                                new StoreSalesCatalogPort.Snapshot(catalogEntity, number, null, 0, null, 0, null,
                                        false, null,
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
                    outside();
                    if (personnelFailure != null) throw personnelFailure;
                    return staff.stream().map(p -> new PersonnelFactsPort.PersonnelFact(p,
                            "A" + p, "S", p, "L", !hiddenStaff.contains(p), Instant.EPOCH, null, List.of("TECH"))).toList();
                }).withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                        new BeanPostProcessor() {
                            // 业务步骤里注入失败（原来挂在操作日志上，日志退役后挂到同一步的业务写入上，TDD §2.6 第 12 项）
                            private final List<BeanPostProcessor> faults = List.of(
                                    BeautyFailureInjection.afterAnyCall(BeautyMappers.AppointmentMapper.class,
                                            "markArrived", args -> "ARRIVE".equals(failAt), this::fail),
                                    // 接待异常在锁住预约单之后失败（原来挂在锁资源围栏上，围栏已由修订的在途闸门取代）
                                    BeautyFailureInjection.afterAnyCall(BeautyMappers.AppointmentMapper.class,
                                            "selectScopedForUpdate", args -> "EXCEPTION".equals(failAt), this::fail),
                                    BeautyFailureInjection.afterCall(BeautyMappers.ServiceSubmissionMapper.class,
                                            "insert", row -> "OPEN".equals(failAt)
                                                    && row instanceof BtyServiceSubmission submission
                                                    && "OPEN".equals(submission.getAction()), this::fail));
                            private void fail() { throw new IllegalStateException("reception-step-rollback"); }
                            @Override public Object postProcessAfterInitialization(Object bean, String name) {
                                if ("beautyReceptionClock".equals(name)) { return receptionClock; }
                                Object wrapped = bean;
                                for (var fault : faults) { wrapped = fault.postProcessAfterInitialization(wrapped, name); }
                                return wrapped;
                            }
                        }));
    }
    void outside() { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); }
    PreviewMyAppointmentReq preview(int qty) {
        return new PreviewMyAppointmentReq("S", List.of(new AppointmentItemReq("SKU", qty)), start, "P1");
    }
    MyAppointmentVO create(
            AssertableApplicationContext c) {
        login(LoginUser.consumer("USR1", "customer"));
        var service = c.getBean(AppointmentService.class);
        var p = service.previewMyAppointment("USR1", preview(1));
        return service.createMyAppointment("USR1", new CreateMyAppointmentReq(p.previewNo(), List.of(), null),
                "CREATE");
    }
    CheckInReq request(String number, long revision) {
        return new CheckInReq(number, new ReceptionIdentityProof("cr1_" + "c".repeat(43), null, null), revision);
    }
}
