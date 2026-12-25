package ai.neargo.shop.beauty.scenario;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.beauty.config.BeautyAppointmentConfiguration;
import ai.neargo.shop.beauty.config.BeautyCatalogConfiguration;
import ai.neargo.shop.beauty.config.BeautyWriteGuardConfiguration;
import ai.neargo.shop.beauty.dto.ClaimGuestReq;
import ai.neargo.shop.beauty.dto.MyAppointmentQuery;
import ai.neargo.shop.beauty.dto.RegisterGuestReq;
import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.CustomerAllergyStore;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.beauty.service.AppointmentService;
import ai.neargo.shop.beauty.service.GuestRegistrationService;
import ai.neargo.shop.beauty.service.ReceptionService;
import ai.neargo.shop.beauty.service.ServiceOperationQueryService;
import ai.neargo.shop.beauty.service.impl.GuestRegistrationServiceImpl;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.member.CustomerIdentityPort;
import ai.neargo.shop.spi.entitlement.EntitlementContext;
import ai.neargo.shop.spi.user.MerchantOperatorAccessPort;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 散客登记与认领，真实 MySQL 与事务；账号核验是受控的，真实票据由宿主的用例覆盖。 */
class GuestClaimReceiptIT extends BeautyExecutionFixture {
    private final ObjectMapper json = new ObjectMapper();
    private static final String KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private String credentialKey = KEY;
    private final ClaimGuestReq claim = new ClaimGuestReq("cr1_" + "c".repeat(43), "t".repeat(43));
    private boolean allowed = true;
    private boolean proofValid = true;
    private boolean failAudit;
    private String target = "U1";
    @BeforeEach void database() throws Exception {
        initialize("BtyReceptionOperation", "BtyGuestClaimReceipt", "BtyArrivalChallenge", "IndGuestRegistration");
        new ResourceDatabasePopulator(new ClassPathResource("platform-write-fixture.sql")).execute(database.source);
        login("A");
    }
    private void login(String actor) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant(actor, "operator"), null, List.of()));
    }
    private void consumer(String user) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.consumer(user, "customer"), null, List.of()));
    }
    private ApplicationContextRunner business() {
        return runner().withUserConfiguration(BeautyCatalogConfiguration.class, BeautyAppointmentConfiguration.class,
                        BeautyWriteGuardConfiguration.class)
                .withBean(ObjectMapper.class, () -> json)
                .withPropertyValues("shop.member.guest.credential-key=" + credentialKey)
                .withBean(MerchantOperatorAccessPort.class, () -> q -> {
                    outside(); return allowed && "E".equals(q.entityNo()) && "S".equals(q.storeNo());
                })
                .withBean(CustomerIdentityPort.class, () -> new CustomerIdentityPort() {
                    @Override public ResolvedCustomer resolveReference(EntitlementContext context, ReferenceQuery query) {
                        throw new AssertionError("legacy reference must not authorize a new claim");
                    }
                    @Override public ResolvedCustomer resolveClaimReference(EntitlementContext context,
                            ReferenceQuery query) {
                        outside(); if (!proofValid) { throw BizException.of(ErrorCode.NOT_FOUND); }
                        assertThat(query.customerRef()).isEqualTo(claim.verifiedIdentity());
                        return new ResolvedCustomer(target);
                    }
                }).withInitializer(application -> application.getBeanFactory().addBeanPostProcessor(
                        // 本地回执写入之后注入失败（原来挂在操作日志上，TDD §2.6 第 12 项）
                        BeautyFailureInjection.afterCall(BeautyMappers.GuestClaimReceiptMapper.class, "insert",
                                row -> failAudit,
                                () -> { throw new IllegalStateException("receipt-audit-rollback"); })));
    }
    private void outside() { assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); }
    private int count(String table) { return sql.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class); }
    private String text(String query) { return sql.queryForObject(query, String.class); }
    private static void conflict(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) { rejected(ErrorCode.CONFLICT, call); }
    private static void rejected(ErrorCode code, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }

    /** 登记：同一请求重发返回同一散客与同一令牌；内容不同报冲突；联系方式与令牌不留明文。 */
    @Test void registrationReplaysTheOriginalTokenAndKeepsNoPlaintext() {
        business().run(c -> {
            var service = c.getBean(GuestRegistrationService.class);
            var request = new RegisterGuestReq("0912-345-678", "王小姐", true);
            var first = service.registerGuest("E", "S", "A", request, "R");
            assertThat(first.claimToken()).matches("[A-Za-z0-9_-]{43}");
            assertThat(first.state()).isEqualTo("REGISTERED"); assertThat(first.revision()).isEqualTo(1L);
            assertThat(service.registerGuest("E", "S", "A", request, "R")).isEqualTo(first);
            conflict(() -> service.registerGuest("E", "S", "A", new RegisterGuestReq("other", "王小姐", true), "R"));
            assertThat(count("ind_guest_registration")).isOne(); assertThat(count("bty_reception_operation")).isOne();
            for (var row : List.of(sql.queryForMap("SELECT * FROM ind_guest_registration"),
                    sql.queryForMap("SELECT * FROM bty_reception_operation"))) {
                assertThat(row.toString()).doesNotContain("0912-345-678").doesNotContain(first.claimToken());
            }
            assertThat(text("SELECT CONCAT(frozen_payload,result) FROM bty_reception_operation")).doesNotContain("王小姐");
            var operation = c.getBean(ServiceOperationQueryService.class).getOperation("E", "S", "A",
                    text("SELECT operation_no FROM bty_reception_operation"));
            assertThat(operation.state()).isEqualTo("SUCCEEDED");
            // 认领之后再重发原登记请求，仍返回登记当时的结果
            service.claimGuest("E", "S", "A", first.guestNo(),
                    new ClaimGuestReq(claim.verifiedIdentity(), first.claimToken()), "K");
            assertThat(service.registerGuest("E", "S", "A", request, "R")).isEqualTo(first);
            allowed = false;
            assertThatThrownBy(() -> service.registerGuest("E", "S", "A", request, "R"))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test void concurrentSameRequestRegistersOneGuest() {
        business().run(c -> {
            var service = c.getBean(GuestRegistrationService.class);
            var request = new RegisterGuestReq(null, null, true);
            var all = java.util.stream.IntStream.range(0, 6).mapToObj(i -> CompletableFuture.supplyAsync(() -> {
                login("A");
                try { return service.registerGuest("E", "S", "A", request, "R"); }
                finally { SecurityContextHolder.clearContext(); }
            })).toList();
            assertThat(all.stream().map(CompletableFuture::join).distinct()).hasSize(1);
            assertThat(count("ind_guest_registration")).isOne(); assertThat(count("bty_reception_operation")).isOne();
        });
    }

    /** 没配密钥：只有登记不可用，什么都不留下；认领不需要密钥。 */
    @Test void missingCredentialKeyRefusesOnlyRegistration() {
        credentialKey = "";
        business().run(c -> {
            var service = c.getBean(GuestRegistrationService.class);
            rejected(ErrorCode.MEMBER_GUEST_UNAVAILABLE, () -> service.registerGuest("E", "S", "A",
                    new RegisterGuestReq("contact", "name", true), "K"));
            assertThat(count("bty_reception_operation")).isZero(); assertThat(count("ind_guest_registration")).isZero();
            guest("GUE1");
            assertThat(service.claimGuest("E", "S", "A", "GUE1", claim, "K").operationState()).isEqualTo("SUCCEEDED");
        });
    }

    /** 认领、回执、操作结果同一个事务：回执那步失败，登记也退回未认领；重新核验身份后用原键能做完。 */
    @Test void failedClaimLeavesTheGuestUnclaimedAndCanBeRetried() {
        guest("GUE1");
        business().run(c -> {
            var service = c.getBean(GuestRegistrationServiceImpl.class);
            failAudit = true;
            assertThatThrownBy(() -> service.claimGuest("E", "S", "A", "GUE1", claim, "K"))
                    .hasMessage("receipt-audit-rollback");
            assertThat(text("SELECT status FROM ind_guest_registration")).isEqualTo("REGISTERED");
            assertThat(count("bty_reception_operation")).isOne();
            assertThat(count("bty_guest_claim_receipt")).isZero();
            String number = text("SELECT operation_no FROM bty_reception_operation");
            assertThat(text("SELECT frozen_payload FROM bty_reception_operation"))
                    .contains("GUE1", "U1").doesNotContain("cr1_", "tttt", "contact");
            failAudit = false; login("B");
            assertThat(service.recoverClaim("E", "S", "B", number).recoveryAction())
                    .isEqualTo("REQUIRES_FRESH_IDENTITY_PROOF");
            assertThatThrownBy(() -> service.recoverClaim("E", "OTHER", "B", number)).isInstanceOf(BizException.class);
            login("A");
            var result = service.claimGuest("E", "S", "A", "GUE1", claim, "K");
            assertThat(result.operationNo()).isEqualTo(number); assertThat(result.claimRevision()).isEqualTo(2L);
            assertThat(sql.queryForMap("SELECT status,claimed_user_no,claim_actor_no,claim_actor_kind,version"
                    + " FROM ind_guest_registration")).containsEntry("status", "CLAIMED")
                    .containsEntry("claimed_user_no", "U1").containsEntry("claim_actor_no", "A")
                    .containsEntry("claim_actor_kind", "MCH").containsEntry("version", 2L);
            assertThat(count("bty_guest_claim_receipt")).isOne();
        });
    }

    /** 从会员库搬来的半截认领（登记已认领、回执没写）：现任店员不用重新核验就能收尾；认给了别人的收不了。 */
    @Test void claimedBeforeTheMoveIsFinishedByTheCurrentEmployee() {
        guest("GUE1");
        business().run(c -> {
            var service = c.getBean(GuestRegistrationServiceImpl.class);
            failAudit = true;
            assertThatThrownBy(() -> service.claimGuest("E", "S", "A", "GUE1", claim, "K"))
                    .hasMessage("receipt-audit-rollback");
            failAudit = false; proofValid = false;
            String number = text("SELECT operation_no FROM bty_reception_operation");
            claimed("GUE1", "OTHER"); login("B");
            conflict(() -> service.recoverClaim("E", "S", "B", number));
            assertThat(count("bty_guest_claim_receipt")).isZero();
            claimed("GUE1", "U1");
            var result = service.recoverClaim("E", "S", "B", number);
            assertThat(result.userNo()).isEqualTo("U1");
            assertThat(service.recoverClaim("E", "S", "B", number)).isEqualTo(result);
            assertThat(count("bty_guest_claim_receipt")).isOne();
            allowed = false;
            assertThatThrownBy(() -> service.recoverClaim("E", "S", "B", number)).isInstanceOf(BizException.class);
        });
    }

    @Test void receiptCannotRebindAndSuccessReplayNeedsCurrentPermissionButNoFreshTicket() {
        guest("GUE1");
        business().run(c -> {
            var service = c.getBean(GuestRegistrationService.class);
            rejected(ErrorCode.NOT_FOUND, () -> service.claimGuest("E", "S", "A", "GUE1",
                    new ClaimGuestReq(claim.verifiedIdentity(), "x".repeat(43)), "WRONG"));
            rejected(ErrorCode.NOT_FOUND, () -> service.claimGuest("E", "S", "A", "GUE2", claim, "MISSING"));
            assertThat(count("bty_reception_operation")).isZero();
            var first = service.claimGuest("E", "S", "A", "GUE1", claim, "K");
            proofValid = false;
            assertThat(service.claimGuest("E", "S", "A", "GUE1", claim, "K")).isEqualTo(first);
            proofValid = true; target = "U2";
            conflict(() -> service.claimGuest("E", "S", "A", "GUE1", claim, "OTHER"));
            claimed("GUE1", "U2");
            conflict(() -> service.claimGuest("E", "S", "A", "GUE1", claim, "OTHER"));
            assertThat(text("SELECT user_no FROM bty_guest_claim_receipt")).isEqualTo("U1");
        });
    }
    @Test void receiptOwnershipIsAppliedBeforePagingAndRequiresCompleteScope() {
        guest("GUE1");
        business().run(c -> {
            c.getBean(GuestRegistrationService.class).claimGuest("E", "S", "A", "GUE1", claim, "K");
            appointment("DIRECT", "S"); appointment("GUEST", "S"); appointment("ANON", "S");
            appointment("FOREIGN_STORE", "OTHER"); appointment("DELETED", "S"); appointment("OTHER_USER", "S");
            appointment("FOREIGN_ENTITY", "S");
            sql.update("UPDATE bty_appointment SET entity_no='OTHER',guest_ref='GUE1' "
                    + "WHERE appointment_no='FOREIGN_ENTITY'");
            sql.update("UPDATE bty_appointment SET customer_ref='U1' WHERE appointment_no='DIRECT'");
            sql.update("UPDATE bty_appointment SET guest_ref='GUE1' "
                    + "WHERE appointment_no IN ('GUEST','FOREIGN_STORE','DELETED')");
            sql.update("UPDATE bty_appointment SET deleted=1 WHERE appointment_no='DELETED'");
            sql.update("UPDATE bty_appointment SET guest_ref='BTG-OLD' WHERE appointment_no='ANON'");
            sql.update("UPDATE bty_appointment SET customer_ref='U2' WHERE appointment_no='OTHER_USER'");
            consumer("U1"); var service = c.getBean(AppointmentService.class);
            var page = service.listMyAppointments("U1", new MyAppointmentQuery(null, null, null, 1, 1, null));
            assertThat(page.total()).isEqualTo(2); assertThat(page.records()).hasSize(1);
            var next = service.listMyAppointments("U1", new MyAppointmentQuery(null, null, null, 2, 1, null));
            assertThat(next.total()).isEqualTo(2);
            assertThat(List.of(page.records().getFirst().appointmentNo(), next.records().getFirst().appointmentNo()))
                    .containsExactlyInAnyOrder("DIRECT", "GUEST");
            assertThat(service.getMyAppointment("U1", "GUEST").appointment().appointmentNo()).isEqualTo("GUEST");
            for (String number : List.of("ANON", "FOREIGN_STORE", "FOREIGN_ENTITY", "DELETED", "OTHER_USER")) {
                assertThatThrownBy(() -> service.getMyAppointment("U1", number)).isInstanceOf(BizException.class);
            }
        });
    }
    @Test void arrivalCodeHasFixedTtlStableOriginalKeyAndNoAuditLeakage() {
        business().run(c -> {
            var service = c.getBean(ReceptionService.class);
            var first = service.issueArrivalChallenge("E", "S", "A", "K");
            assertThat(first.code()).matches("[A-Za-z0-9_-]{43}");
            assertThat(first.expiresAt()).isEqualTo(first.issuedAt().plusSeconds(90));
            assertThat(service.issueArrivalChallenge("E", "S", "A", "K")).isEqualTo(first);
            assertThat(service.issueArrivalChallenge("E", "S", "A", "OTHER").code()).isNotEqualTo(first.code());
            assertThat(count("bty_reception_operation")).isZero();
            login("B"); assertThat(service.issueArrivalChallenge("E", "S", "B", "K").code()).isNotEqualTo(first.code());
            assertThatThrownBy(() -> service.issueArrivalChallenge("E", "OTHER", "B", "K"))
                    .isInstanceOf(BizException.class);
            allowed = false;
            assertThatThrownBy(() -> service.issueArrivalChallenge("E", "S", "B", "K"))
                    .isInstanceOf(BizException.class);
        });
    }

    private CustomerAllergyStore.Entry allergyOf(org.springframework.context.ApplicationContext c, String kind, String ref) {
        var who = new VerifiedIdentity(kind, ref);
        return c.getBean(CustomerAllergyStore.class).find("E", "S", List.of(who)).get(who);
    }

    private void allergy(org.springframework.context.ApplicationContext c, String kind, String ref, String text) {
        industryTx(c, () -> c.getBean(CustomerAllergyStore.class).save("E", new VerifiedIdentity(kind, ref), text, 0));
    }

    /** 过敏提醒跟着认领走：只有散客有就归到账号；认领失败的一起退回；重复认领不变。 */
    @Test void allergyFollowsTheClaimedGuest() {
        guest("GUE1");
        business().run(c -> {
            var service = c.getBean(GuestRegistrationService.class);
            allergy(c, "GUEST", "GUE1", "對染髮劑過敏");
            failAudit = true;
            assertThatThrownBy(() -> service.claimGuest("E", "S", "A", "GUE1", claim, "K"))
                    .hasMessage("receipt-audit-rollback");
            assertThat(text("SELECT identity_ref FROM bty_customer_allergy")).isEqualTo("GUE1");
            failAudit = false;
            service.claimGuest("E", "S", "A", "GUE1", claim, "K");
            service.claimGuest("E", "S", "A", "GUE1", claim, "K");
            assertThat(text("SELECT CONCAT(identity_kind,':',identity_ref) FROM bty_customer_allergy"))
                    .isEqualTo("USER:U1");
            assertThat(allergyOf(c, "USER", "U1").text()).isEqualTo("對染髮劑過敏");
            // 旧单上记的仍是散客号，读到的是账号名下那一份
            assertThat(allergyOf(c, "GUEST", "GUE1").text()).isEqualTo("對染髮劑過敏");
        });
    }

    /** 两边都有：不一样的都留，超过 200 字也不丢；一样的留一份；第二位散客认到同一账号接在后面。 */
    @Test void allergiesOnBothSidesAreKept() {
        guest("GUE1"); guest("GUE2"); guest("GUE3");
        business().run(c -> {
            var service = c.getBean(GuestRegistrationService.class);
            String known = "會".repeat(150), another = "客".repeat(150);
            allergy(c, "USER", "U1", known);
            allergy(c, "GUEST", "GUE1", another);
            allergy(c, "GUEST", "GUE2", known + "\n" + another);
            service.claimGuest("E", "S", "A", "GUE1", claim, "K1");
            assertThat(allergyOf(c, "USER", "U1").text()).isEqualTo(known + "\n" + another);
            service.claimGuest("E", "S", "A", "GUE2", claim, "K2");
            service.claimGuest("E", "S", "A", "GUE3", claim, "K3");
            assertThat(allergyOf(c, "USER", "U1").text()).isEqualTo(known + "\n" + another);
            assertThat(count("bty_customer_allergy")).isOne();
        });
    }

    /** 认领与填写同时发生，填的内容不会留在旧散客号下。 */
    @Test void savingDuringAClaimEndsUpOnTheAccount() {
        guest("GUE1");
        business().run(c -> {
            var store = c.getBean(CustomerAllergyStore.class);
            var claiming = CompletableFuture.runAsync(() -> {
                login("A");
                try { c.getBean(GuestRegistrationService.class).claimGuest("E", "S", "A", "GUE1", claim, "K"); }
                finally { SecurityContextHolder.clearContext(); }
            });
            industryTx(c, () -> store.save("E", store.settle("E", "S", new VerifiedIdentity("GUEST", "GUE1")),
                    "對染髮劑過敏", 0));
            claiming.join();
            assertThat(text("SELECT CONCAT(identity_kind,':',identity_ref) FROM bty_customer_allergy"))
                    .isEqualTo("USER:U1");
        });
    }
}
