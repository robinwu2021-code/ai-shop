package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.merchant.service.EntityRegistrationProjection;
import ai.neargo.shop.merchant.service.EntityRegistrationProjection.Target;
import ai.neargo.shop.merchantbridge.EntityRegistrationProjectionCoordinator;
import ai.neargo.shop.merchantbridge.EntityRegistrationProjectionTimer;
import ai.neargo.shop.payclient.PayEntityProfileApi;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.ResourceAccessException;

@SpringBootTest(
    properties = {
      "shop.pay.entity-profiles.enabled=true",
      "shop.pay.entity-profiles.projection-delay=3600000",
      "shop.pay.entity-profiles.projection-in-process=true"
    })
class EntityProfileAccountFlowTest extends PlatformEntityCreationFlowTest {
  @MockitoBean PayEntityProfileApi pay;

  @BeforeEach
  void noProfileWorkspaceYet() {
    when(pay.summaries(any())).thenReturn(Map.of());
  }

  @Test
  void ownerCanMaintainNoStoreEntityAndClientCannotChooseSourceOrActor() throws Exception {
    String token = login();
    String no =
        create(token, "workspace", "NearGo")
            .path("data")
            .path("entity")
            .path("entityNo")
            .asString();
    when(pay.read(eq(no), anyString())).thenReturn(Map.of("entityNo", no, "version", 0));
    var read =
        json.readTree(
            mvc()
                .perform(
                    get("/biz/entity/profile-draft").param("entityNo", no)
                        .header("Authorization", "Bearer " + token))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(read.path("code").asInt()).as(read.toString()).isZero();
    when(pay.save(eq(no), anyMap())).thenReturn(Map.of("entityNo", no, "version", 1));
    var saved =
        json.readTree(
            mvc()
                .perform(
                    post("/biz/entity/profile-draft")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"r1\",\"expectedVersion\":0,\"schemaVersion\":\"TW_ENTITY_1\",\"sourceScope\":\"ATTACK\",\"actorRef\":\"OTHER\",\"fields\":{\"name\":\"NearGo\"},\"documents\":{}}"))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(saved.path("code").asInt()).as(saved.toString()).isZero();
    // 旧路径（pocket 切换前的弃用别名，10-pocket接口对照表）：同一份保存，同一个幂等键重放
    saved =
        json.readTree(
            mvc()
                .perform(
                    post("/biz/entities/" + no + "/profile-draft")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "{\"requestNo\":\"r1\",\"expectedVersion\":0,\"schemaVersion\":\"TW_ENTITY_1\",\"fields\":{\"name\":\"NearGo\"},\"documents\":{}}"))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(saved.path("code").asInt()).as(saved.toString()).isZero();
    var noEntity =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"requestNo\":\"r2\",\"expectedVersion\":0,\"schemaVersion\":\"TW_ENTITY_1\",\"fields\":{},\"documents\":{}}");
    assertThat(noEntity.path("code").asInt()).as("新路径不带主体号").isEqualTo(10400);
    var body = ArgumentCaptor.forClass(Map.class);
    verify(pay, times(2)).save(eq(no), body.capture());
    assertThat(body.getValue().get("sourceScope")).isNotEqualTo("ATTACK");
    assertThat(body.getValue().get("actorRef")).isNotEqualTo("OTHER");
    when(pay.save(eq(no), anyMap()))
        .thenThrow(
            new ServiceCallException(CallOutcome.REMOTE_ERROR, "PAY", 409, "fixture conflict"));
    var conflict =
        json.readTree(
            mvc()
                .perform(
                    post("/biz/entity/profile-draft")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"stale\",\"expectedVersion\":0,\"schemaVersion\":\"TW_ENTITY_1\",\"fields\":{},\"documents\":{}}"))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(conflict.path("code").asInt()).as(conflict.toString()).isEqualTo(10409);
    clearInvocations(pay);
    var denied =
        json.readTree(
            mvc()
                .perform(
                    // 旧路径别名（pocket/ai-shop-bapp 切换后删除）：别人的主体同样拒
                    get("/biz/entities/" + no + "/profile-draft")
                        .header("Authorization", "Bearer " + login()))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(denied.path("code").asInt()).as(denied.toString()).isEqualTo(10403);
    verifyNoInteractions(pay);
  }

  @Test
  void committedEntityDoesNotMaskPendingProfileInitializationAndOriginalInputIsBound()
      throws Exception {
    String token = login();
    String body =
        "{\"requestNo\":\"init-recovery\",\"name\":\"NearGo\",\"legalForm\":\"ENTERPRISE\",\"profileFields\":{\"taxNo\":\"12345678\",\"contactName\":\"Fixture\",\"contactMobile\":\"0912345678\",\"contactEmail\":\"fixture@example.com\"}}";
    when(pay.save(anyString(), anyMap())).thenThrow(new ResourceAccessException("fixture timeout"));
    var failed =
        json.readTree(
            mvc()
                .perform(
                    post("/biz/entities")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(failed.path("code").asInt()).isNotZero();
    when(pay.result(anyString(), anyString(), anyString(), anyString()))
        .thenThrow(
            new ServiceCallException(CallOutcome.REMOTE_ERROR, "PAY", 404, "fixture missing"));
    var recovered =
        json.readTree(
            mvc()
                .perform(
                    get("/biz/entity/create-result").param("requestNo", "init-recovery")
                        .header("Authorization", "Bearer " + token))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(recovered.path("code").asInt()).as(recovered.toString()).isZero();
    assertThat(recovered.path("data").path("profileInitialization").asString())
        .isEqualTo("PENDING");
    String no = recovered.path("data").path("entity").path("entityNo").asString();
    when(pay.save(eq(no), anyMap())).thenReturn(Map.of("entityNo", no, "version", 1));
    var complete =
        json.readTree(
            mvc()
                .perform(
                    post("/biz/entities")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(complete.path("code").asInt()).as(complete.toString()).isZero();
    assertThat(complete.path("data").path("entity").path("entityNo").asString()).isEqualTo(no);
    assertThat(complete.path("data").path("profileInitialization").asString())
        .isEqualTo("COMPLETE");
    var changed =
        json.readTree(
            mvc()
                .perform(
                    post("/biz/entities")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body.replace("Fixture", "Other")))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(changed.path("code").asInt()).isEqualTo(10409);
    assertThat(
            jdbc.queryForMap(
                    "SELECT initial_profile_hash,profile_request_no FROM"
                        + " mch_entity_creation_request WHERE entity_no=?",
                    no)
                .toString())
        .doesNotContain("Fixture", "fixture@example.com", "0912345678");
  }

  @Autowired EntityRegistrationProjection registration;
  @Autowired EntityRegistrationProjectionCoordinator projector;

  @Test
  void approvedRegistrationProjectsOnlyReviewedFactsAndDoesNotCreateOperationalResources()
      throws Exception {
    String token = login();
    String no =
        create(token, "projection", "NearGo")
            .path("data")
            .path("entity")
            .path("entityNo")
            .asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    registration.observe(tenant, no, "TEST-U", "submit-r1");
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(
            Map.of(
                "available",
                true,
                "entityNo",
                no,
                "market",
                "TW",
                "revision",
                1,
                "revisionRef",
                "PM1-R1",
                "name",
                "Reviewed NearGo",
                "legalForm",
                "ENTERPRISE",
                "registrationNo",
                "12345678",
                "evidenceRef",
                "file:entity-profile/" + "a".repeat(32)));
    when(pay.result(eq(no), eq("submit-r1"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 1, "submittedRevisionNo", "PM1-R1"));
    var target = new Target(tenant, no, "TEST-U", "submit-r1");
    projector.project(target);
    projector.project(target);
    assertThat(
            jdbc.queryForMap(
                "SELECT status,verified,biz_qualification FROM mch_entity WHERE entity_no=?", no))
        .containsEntry("status", "ACTIVE")
        .containsEntry("biz_qualification", "REGISTERED");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM mch_qualification WHERE entity_no=? AND"
                    + " qual_type='BUSINESS_LICENSE' AND qual_number='12345678'",
                Integer.class,
                no))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM mch_store WHERE entity_no=?", Integer.class, no))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM mch_payment_merchant WHERE entity_no=?", Integer.class, no))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM mch_entity_plan WHERE entity_no=?", Integer.class, no))
        .isEqualTo(1);
    when(pay.summaries(any()))
        .thenReturn(
            Map.of(
                no,
                Map.of(
                    "platformReview",
                    "REJECTED",
                    "version",
                    5,
                    "approvedVersion",
                    1,
                    "merchantNo",
                    "PM1")));
    var listed =
        json.readTree(
            mvc()
                .perform(get("/biz/entities").header("Authorization", "Bearer " + token))
                .andReturn()
                .getResponse()
                .getContentAsString());
    // S5a：near-pay 主体审核只放 platformReview，不覆盖旧入驻审核的 review
    assertThat(listed.path("data").get(0).path("platformReview").asString()).isEqualTo("REJECTED");
    assertThat(listed.path("data").get(0).path("review").asString()).isEqualTo("APPROVED");
    assertThat(listed.path("data").get(0).path("status").asString()).isEqualTo("ACTIVE");
    jdbc.update("UPDATE mch_entity SET status='SUSPENDED' WHERE entity_no=?", no);
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(
            Map.of(
                "available",
                true,
                "entityNo",
                no,
                "market",
                "TW",
                "revision",
                2,
                "revisionRef",
                "PM1-R2",
                "name",
                "Revised NearGo",
                "legalForm",
                "ENTERPRISE",
                "registrationNo",
                "12345678",
                "evidenceRef",
                "file:entity-profile/" + "b".repeat(32)));
    registration.observe(tenant, no, "TEST-U", "submit-r2");
    when(pay.result(eq(no), eq("submit-r2"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 2, "submittedRevisionNo", "PM1-R2"));
    projector.project(new Target(tenant, no, "TEST-U", "submit-r2"));
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("SUSPENDED");
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?",
                String.class,
                no))
        .isEqualTo("BLOCKED");
  }

  /** 台湾 P0 S5c：被拒 / 需补件回写主体，支付商户号落到 pay_merchant_no，过时结论不覆盖新提交 */
  @Test
  void rejectedAndSupplementReviewsAreProjectedWithTheMerchantNo() throws Exception {
    String token = login();
    String no =
        create(token, "reviewed", "NearGo")
            .path("data")
            .path("entity")
            .path("entityNo")
            .asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    when(pay.approvedRegistration(eq(no), anyString())).thenReturn(Map.of("available", false));

    registration.observe(tenant, no, "TEST-U", "submit-n1");
    when(pay.result(eq(no), eq("submit-n1"), anyString(), anyString()))
        .thenReturn(Map.of("platformReview", "SUPPLEMENT_REQUIRED", "merchantNo", "PM-S5C"));
    projector.project(new Target(tenant, no, "TEST-U", "submit-n1"));
    assertThat(
            jdbc.queryForMap(
                "SELECT pay_onboarding_state,pay_merchant_no FROM mch_entity WHERE entity_no=?", no))
        .containsEntry("pay_onboarding_state", "NEED_MORE")
        .containsEntry("pay_merchant_no", "PM-S5C");
    assertThat(registration.pending()).noneMatch(t -> t.entityNo().equals(no));

    // 补件后重新提交：回到待查；旧那次的结论再到达也不动新提交
    registration.observe(tenant, no, "TEST-U", "submit-n2");
    projector.project(new Target(tenant, no, "TEST-U", "submit-n1"));
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("PENDING");
    when(pay.result(eq(no), eq("submit-n2"), anyString(), anyString()))
        .thenReturn(Map.of("platformReview", "REJECTED", "merchantNo", "PM-S5C"));
    projector.project(new Target(tenant, no, "TEST-U", "submit-n2"));
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("REJECTED");

    // 审核中只记商户号；一对一：另一个商户号报冲突，不覆盖
    registration.observe(tenant, no, "TEST-U", "submit-n3");
    when(pay.result(eq(no), eq("submit-n3"), anyString(), anyString()))
        .thenReturn(Map.of("platformReview", "REVIEWING", "merchantNo", "PM-OTHER"));
    assertThatThrownBy(() -> projector.project(new Target(tenant, no, "TEST-U", "submit-n3")))
        .isInstanceOf(BizException.class);
    assertThat(
            jdbc.queryForMap(
                "SELECT pay_onboarding_state,pay_merchant_no FROM mch_entity WHERE entity_no=?", no))
        .containsEntry("pay_onboarding_state", "PENDING")
        .containsEntry("pay_merchant_no", "PM-S5C");
  }

  @Autowired EntityRegistrationProjectionTimer inProcess;
  @Autowired org.springframework.core.env.Environment environment;

  /** UME166 runs api/ops only: the opt-in timer must project without the worker profile. */
  @Test
  void inProcessTimerProjectsApprovedTargetWithoutWorkerUnderTheSharedLock() throws Exception {
    assertThat(environment.acceptsProfiles(org.springframework.core.env.Profiles.of("worker")))
        .isFalse();
    String token = login();
    String no =
        create(token, "in-process", "NearGo")
            .path("data")
            .path("entity")
            .path("entityNo")
            .asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    registration.observe(tenant, no, "TEST-U", "submit-ip1");
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(registrationFacts(no, 1, "In-process NearGo"));
    when(pay.result(eq(no), eq("submit-ip1"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 1, "submittedRevisionNo", "PM-R1"));
    jdbc.update(
        "UPDATE mch_entity SET pay_next_check_at=0 WHERE entity_no=?", no);

    inProcess.tick();

    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("ACTIVE");
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?",
                String.class,
                no))
        .isEqualTo("APPROVED");
    assertThat(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM shedlock WHERE name='entity-registration-projection'",
                Integer.class))
        .isEqualTo(1);
  }

  @Autowired ai.neargo.shop.spi.invoice.InvoiceEligibilityPort invoiceEligibility;

  /** 台湾发票 P1 S8（IV1）：核准资料的 invoiceUsage 随修订号增加回写 mch_entity.invoice_usage，发票资格据此判断。 */
  @Test
  void approvedInvoiceUsageIsProjectedOnlyWhenTheRevisionAdvances() throws Exception {
    String token = login();
    String no = create(token, "invoice-usage", "NearGo").path("data").path("entity").path("entityNo").asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    assertThat(invoiceEligibility.of(tenant, no))
        .as("never approved")
        .satisfies(e -> {
          assertThat(e.canIssue()).isFalse();
          assertThat(e.reason()).isEqualTo("NOT_APPROVED");
        });

    registration.observe(tenant, no, "TEST-U", "submit-iu1");
    var exempt = new java.util.HashMap<>(registrationFacts(no, 1, "Exempt NearGo"));
    exempt.put("invoiceUsage", "EXEMPT_SMALL");
    when(pay.approvedRegistration(eq(no), anyString())).thenReturn(exempt);
    when(pay.result(eq(no), eq("submit-iu1"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 1, "submittedRevisionNo", "PM-R1"));
    projector.project(new Target(tenant, no, "TEST-U", "submit-iu1"));
    assertThat(jdbc.queryForObject("SELECT invoice_usage FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("EXEMPT_SMALL");
    var blocked = invoiceEligibility.of(tenant, no);
    assertThat(blocked.canIssue()).isFalse();
    assertThat(blocked.reason()).isEqualTo("EXEMPT_SMALL");
    assertThat(blocked.permits(false)).as("enforcement off lets everyone through").isTrue();
    assertThat(blocked.permits(true)).isFalse();

    // 同一修订号再投影一次（即便取值变了）不回写：免用改使用必须走一次修订与审核
    var sameRevision = new java.util.HashMap<>(exempt);
    sameRevision.put("invoiceUsage", "UNIFORM_INVOICE");
    when(pay.approvedRegistration(eq(no), anyString())).thenReturn(sameRevision);
    projector.project(new Target(tenant, no, "TEST-U", "submit-iu1"));
    assertThat(jdbc.queryForObject("SELECT invoice_usage FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("EXEMPT_SMALL");

    registration.observe(tenant, no, "TEST-U", "submit-iu2");
    var uniform = new java.util.HashMap<>(registrationFacts(no, 2, "Uniform NearGo"));
    uniform.put("invoiceUsage", "UNIFORM_INVOICE");
    when(pay.approvedRegistration(eq(no), anyString())).thenReturn(uniform);
    when(pay.result(eq(no), eq("submit-iu2"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 2, "submittedRevisionNo", "PM-R2"));
    projector.project(new Target(tenant, no, "TEST-U", "submit-iu2"));
    var eligible = invoiceEligibility.of(tenant, no);
    assertThat(eligible.invoiceUsage()).isEqualTo("UNIFORM_INVOICE");
    assertThat(eligible.canIssue()).isTrue();
    assertThat(eligible.reason()).isNull();
    assertThat(eligible.sellerTaxId())
        .isEqualTo(jdbc.queryForObject("SELECT pay_registration_no FROM mch_entity WHERE entity_no=?", String.class, no))
        .isNotNull();
    assertThat(eligible.sellerName()).isEqualTo("Uniform NearGo");

    // 改资料送审期间（PENDING）上一次核准仍有效，照开
    registration.observe(tenant, no, "TEST-U", "submit-iu3");
    assertThat(invoiceEligibility.of(tenant, no).canIssue()).isTrue();

    // 新修订没申报（旧 App、schema-version=2 未填）：整列覆盖为未申报
    var undeclared = new java.util.HashMap<>(registrationFacts(no, 3, "Uniform NearGo"));
    undeclared.put("invoiceUsage", null);
    when(pay.approvedRegistration(eq(no), anyString())).thenReturn(undeclared);
    when(pay.result(eq(no), eq("submit-iu3"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 3, "submittedRevisionNo", "PM-R3"));
    projector.project(new Target(tenant, no, "TEST-U", "submit-iu3"));
    assertThat(jdbc.queryForObject("SELECT invoice_usage FROM mch_entity WHERE entity_no=?", String.class, no))
        .isNull();
    assertThat(invoiceEligibility.of(tenant, no).reason()).isEqualTo("NOT_DECLARED");
  }

  Map<String, Object> registrationFacts(String entity, int version, String name) {
    return Map.of(
        "available",
        true,
        "entityNo",
        entity,
        "market",
        "TW",
        "revision",
        version,
        "revisionRef",
        "PM-R" + version,
        "name",
        name,
        "legalForm",
        "ENTERPRISE",
        "registrationNo",
        "12345678",
        "evidenceRef",
        "file:entity-profile/" + "a".repeat(32));
  }

  @Test
  void oldApprovalCannotConsumeNewerObservedSubmissionOrRaceItsGeneration() throws Exception {
    String token = login();
    String no =
        create(token, "projection-generation", "NearGo")
            .path("data")
            .path("entity")
            .path("entityNo")
            .asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    registration.observe(tenant, no, "U", "r1");
    var old = new Target(tenant, no, "U", "r1");
    registration.observe(tenant, no, "U", "r2");
    var latest = new Target(tenant, no, "U", "r2");
    when(pay.result(eq(no), eq("r1"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 1, "submittedRevisionNo", "PM-R1"));
    when(pay.result(eq(no), eq("r2"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 2, "submittedRevisionNo", "PM-R2"));
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(registrationFacts(no, 1, "Approved R1"));
    projector.project(old);
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("PENDING_LICENSE");
    projector.project(latest);
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?",
                String.class,
                no))
        .isEqualTo("PENDING");
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(registrationFacts(no, 2, "Approved R2"));
    projector.project(latest);
    assertThat(
            jdbc.queryForObject("SELECT name FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("Approved R2");
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?",
                String.class,
                no))
        .isEqualTo("APPROVED");
  }

  @Test
  void expiredIdentityAndRevokedRegistrationCannotBeSilentlyReplaced() throws Exception {
    for (String status : List.of("EXPIRED", "REVOKED")) {
      String token = login();
      String no =
          create(token, "history-" + status, "NearGo")
              .path("data")
              .path("entity")
              .path("entityNo")
              .asString();
      String tenant =
          jdbc.queryForObject(
              "SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
      jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
      var now = Timestamp.valueOf(LocalDateTime.now());
      jdbc.update(
          "INSERT INTO"
              + " mch_qualification(tenant_no,qual_no,entity_no,qual_type,qual_name,qual_number,status,created_at,updated_at)"
              + " VALUES(?,?,?,'BUSINESS_LICENSE','Historical',?,?,?,?)",
          tenant,
          "OLD-" + no,
          no,
          status.equals("EXPIRED") ? "87654321" : "12345678",
          status,
          now,
          now);
      registration.observe(tenant, no, "U", "r1");
      when(pay.result(eq(no), anyString(), anyString(), anyString()))
          .thenReturn(Map.of("submittedProfileVersion", 1, "submittedRevisionNo", "PM-R1"));
      when(pay.approvedRegistration(eq(no), anyString()))
          .thenReturn(registrationFacts(no, 1, "Different registration"));
      projector.project(new Target(tenant, no, "U", "r1"));
      assertThat(
              jdbc.queryForObject(
                  "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?",
                  String.class,
                  no))
          .isEqualTo("BLOCKED");
      assertThat(
              jdbc.queryForObject(
                  "SELECT COUNT(*) FROM mch_qualification WHERE entity_no=? AND status='VALID'",
                  Integer.class,
                  no))
          .isZero();
    }
  }

  @Test
  void rejectedNewAttemptStillProjectsPreviouslyApprovedEffectiveRegistration() throws Exception {
    String token = login();
    String no =
        create(token, "rejected-attempt", "NearGo")
            .path("data")
            .path("entity")
            .path("entityNo")
            .asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    registration.observe(tenant, no, "U", "accepted");
    registration.observe(tenant, no, "U", "stale-attempt");
    when(pay.result(eq(no), eq("stale-attempt"), anyString(), anyString()))
        .thenThrow(
            new ServiceCallException(
                CallOutcome.REMOTE_ERROR, "PAY", 404, "fixture missing rejected command"));
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(registrationFacts(no, 1, "Effective approved R1"));
    projector.project(new Target(tenant, no, "U", "stale-attempt"));
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("ACTIVE");
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_approved_revision FROM mch_entity WHERE entity_no=?",
                Long.class,
                no))
        .isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "SELECT pay_onboarding_state FROM mch_entity WHERE entity_no=?",
                String.class,
                no))
        .isEqualTo("PENDING");
  }

  /** 正式库 mch_qualification.qual_no 是 varchar(32)；测试库是 64，列宽只能照正式库断言。 */
  @Test
  void projectedQualificationNumberFitsTheProductionColumnAndOldLongRowsAreReused()
      throws Exception {
    String token = login();
    String fresh = newEntity(token);
    projectApproved(fresh, 1);
    projectApproved(fresh, 2);
    assertThat(projectedNumbers(fresh)).singleElement().asString().hasSizeLessThanOrEqualTo(32);

    String old = newEntity(token);
    projectApproved(old, 1);
    String longNo = "EPQ-" + "a".repeat(40);
    jdbc.update("UPDATE mch_qualification SET qual_no=?,qual_name='旧' WHERE entity_no=?", longNo, old);
    projectApproved(old, 2);
    assertThat(projectedNumbers(old)).containsExactly(longNo);
    assertThat(
            jdbc.queryForObject(
                "SELECT qual_name FROM mch_qualification WHERE entity_no=?", String.class, old))
        .isEqualTo("Approved R2");
  }

  private void projectApproved(String no, int revision) {
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    registration.observe(tenant, no, "U", "r" + revision);
    when(pay.result(eq(no), anyString(), anyString(), anyString()))
        .thenReturn(
            Map.of("submittedProfileVersion", revision, "submittedRevisionNo", "PM-R" + revision));
    when(pay.approvedRegistration(eq(no), anyString()))
        .thenReturn(registrationFacts(no, revision, "Approved R" + revision));
    projector.project(new Target(tenant, no, "U", "r" + revision));
    assertThat(
            jdbc.queryForObject(
                "SELECT status FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("ACTIVE");
  }

  private List<String> projectedNumbers(String no) {
    return jdbc.queryForList(
        "SELECT qual_no FROM mch_qualification WHERE entity_no=?", String.class, no);
  }

  private String newEntity(String token) throws Exception {
    return create(token, "v46-" + java.util.UUID.randomUUID(), "NearGo")
        .path("data")
        .path("entity")
        .path("entityNo")
        .asString();
  }

  /** 09-API设计 §0.6：主体号放进请求体。 */
  private static String withEntity(String body, String entityNo) {
    return "{\"entityNo\":\"" + entityNo + "\"," + body.substring(1);
  }

  @Test
  void entityIdFreePathsAndTheirAliasesReachTheSamePayCalls() throws Exception {
    String token = login();
    String no = newEntity(token);
    when(pay.template(eq(no), anyString())).thenReturn(Map.of("entityNo", no));
    when(pay.result(eq(no), eq("r1"), anyString(), anyString())).thenReturn(Map.of("entityNo", no));
    when(pay.addChannels(eq(no), anyMap())).thenReturn(Map.of("entityNo", no));
    when(pay.upload(eq(no), anyString(), anyString(), eq("u1"), eq("LICENSE"), any()))
        .thenReturn(Map.of("entityNo", no));
    for (var request :
        List.of(
            get("/biz/entity/profile-template").param("entityNo", no),
            get("/biz/entities/" + no + "/profile-template"),
            get("/biz/entity/command").param("entityNo", no).param("requestNo", "r1"),
            get("/biz/entities/" + no + "/commands/r1"),
            multipart("/biz/entity/files")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "a.jpg", "image/jpeg", new byte[] {1, 2}))
                .param("entityNo", no).param("requestNo", "u1").param("purpose", "LICENSE"),
            multipart("/biz/entities/" + no + "/files")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "a.jpg", "image/jpeg", new byte[] {1, 2}))
                .param("requestNo", "u1").param("purpose", "LICENSE"))) {
      var body =
          json.readTree(
              mvc()
                  .perform(request.header("Authorization", "Bearer " + token))
                  .andReturn()
                  .getResponse()
                  .getContentAsString());
      assertThat(body.path("code").asInt()).as(body.toString()).isZero();
    }
    String store = "S4A3-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    jdbc.update("INSERT INTO mch_store (store_no, entity_no, name, status, created_at, updated_at)"
        + " VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", store, no, "Channel store");
    // A3：near-pay 追加渠道必须冻结门店，ai-shop 先拦并点名字段
    var noStore = postJson(token, "/biz/entity/channel-requests",
        withEntity("{\"requestNo\":\"ch0\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\"}", no));
    assertThat(noStore.path("code").asInt()).isEqualTo(10400);
    assertThat(noStore.path("data").path("field").asString()).isEqualTo("storeNo");
    String command = "{\"requestNo\":\"ch1\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\",\"storeNo\":\"" + store + "\"}";
    assertThat(postJson(token, "/biz/entity/channel-requests", withEntity(command, no)).path("code").asInt()).isZero();
    assertThat(postJson(token, "/biz/entities/" + no + "/channel-requests", command).path("code").asInt()).isZero();
    assertThat(postJson(token, "/biz/entity/channel-requests", command).path("code").asInt())
        .as("新路径主体号必填").isEqualTo(10400);
    verify(pay, times(2)).template(eq(no), anyString());
    verify(pay, times(2)).result(eq(no), eq("r1"), anyString(), anyString());
    verify(pay, times(2)).upload(eq(no), anyString(), anyString(), eq("u1"), eq("LICENSE"), any());
    verify(pay, times(2)).addChannels(eq(no), anyMap());
  }

  private tools.jackson.databind.JsonNode postJson(String token, String path, String body)
      throws Exception {
    return json.readTree(
        mvc()
            .perform(
                post(path)
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  @Test
  void channelMaterialsForwardedAndBounded() throws Exception {
    String token = login();
    String no = newEntity(token);
    when(pay.save(eq(no), anyMap())).thenReturn(Map.of("entityNo", no, "version", 1));
    var saved =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"cm1\",\"expectedVersion\":0,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"channelMaterials\":{\"NEWEBPAY\":{\"merchantName\":\"日常選物\",\"methods\":\"CREDIT,MOBILE\"}}}");
    assertThat(saved.path("code").asInt()).as(saved.toString()).isZero();
    var body = ArgumentCaptor.forClass(Map.class);
    verify(pay).save(eq(no), body.capture());
    assertThat(((Map<?, ?>) body.getValue().get("channelMaterials")).containsKey("NEWEBPAY"))
        .isTrue();
    assertThat(
            ((Map<?, ?>) ((Map<?, ?>) body.getValue().get("channelMaterials")).get("NEWEBPAY"))
                .get("merchantName"))
        .isEqualTo("日常選物");
    // 台湾 P0 S6a：渠道码不再写死，目录外的码交 near-pay 按目录拒（这里只拒形状不对的）
    when(pay.save(eq(no), argThat(b -> b != null && b.containsKey("channelMaterials")
            && ((Map<?, ?>) b.get("channelMaterials")).containsKey("PAYPAL"))))
        .thenThrow(new ServiceCallException(CallOutcome.REMOTE_ERROR, "PAY", 400, "channel not in catalog"));
    var unknown =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"cm2\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"channelMaterials\":{\"PAYPAL\":{\"a\":\"b\"}}}");
    assertThat(unknown.path("code").asInt()).as(unknown.toString()).isEqualTo(10400);
    var malformed =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"cm4\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"channelMaterials\":{\"line-pay\":{\"a\":\"b\"}}}");
    assertThat(malformed.path("code").asInt()).as(malformed.toString()).isEqualTo(10400);
    var tooMany = new StringBuilder("{");
    for (int i = 0; i < 21; i++) tooMany.append(i == 0 ? "" : ",").append("\"k" + i + "\":\"v\"");
    tooMany.append("}");
    var bounded =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"cm3\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"channelMaterials\":{\"NEWEBPAY\":"
                + tooMany
                + "}}");
    assertThat(bounded.path("code").asInt()).as(bounded.toString()).isEqualTo(10400);
    verify(pay, times(2)).save(eq(no), anyMap());
  }

  /** 台湾 P0 S7b（契约 K3）：送审带的首店必须在这个主体名下，照片 purpose→photoNo 原样转给 near-pay 冻结 */
  @Test
  void storeAndStorePhotosMustBelongToTheEntity() throws Exception {
    String token = login();
    String no = newEntity(token);
    String store = "S7B-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    jdbc.update("INSERT INTO mch_store (store_no, entity_no, name, status, created_at, updated_at)"
        + " VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)", store, no, "Photo store");
    when(pay.save(eq(no), anyMap())).thenReturn(Map.of("entityNo", no, "version", 1));
    var saved =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"sp1\",\"expectedVersion\":0,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"storeNo\":\"" + store + "\",\"storePhotos\":{\"STORE_FRONT\":\"SP1\",\"STORE_SIGN\":\"SP3\"}}");
    assertThat(saved.path("code").asInt()).as(saved.toString()).isZero();
    var body = ArgumentCaptor.forClass(Map.class);
    verify(pay).save(eq(no), body.capture());
    assertThat(body.getValue().get("storeNo")).isEqualTo(store);
    assertThat(body.getValue().get("storePhotos")).isEqualTo(Map.of("STORE_FRONT", "SP1", "STORE_SIGN", "SP3"));

    var foreign =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"sp2\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"storeNo\":\"NOT-MINE\",\"storePhotos\":{\"STORE_FRONT\":\"SP1\"}}");
    assertThat(foreign.path("code").asInt()).as(foreign.toString()).isEqualTo(10403);
    var photosWithoutStore =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"sp3\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"storePhotos\":{\"STORE_FRONT\":\"SP1\"}}");
    assertThat(photosWithoutStore.path("code").asInt()).as(photosWithoutStore.toString()).isEqualTo(10400);
    var badPurpose =
        postJson(
            token,
            "/biz/entity/profile-draft",
            "{\"entityNo\":\"" + no + "\",\"requestNo\":\"sp4\",\"expectedVersion\":1,\"schemaVersion\":\"TW_ENTITY_2\","
                + "\"storeNo\":\"" + store + "\",\"storePhotos\":{\"SELFIE\":\"SP1\"}}");
    assertThat(badPurpose.path("code").asInt()).as(badPurpose.toString()).isEqualTo(10400);
    verify(pay, times(1)).save(eq(no), anyMap());
  }

  @Test
  void contactUsesTheOwnerAccountAndIsOwnerOnly() throws Exception {
    String token = login();
    String no = newEntity(token);
    jdbc.update(
        "UPDATE mch_account SET display_name=?, login_phone=? WHERE entity_no=?",
        "陳小華",
        "+886912345678",
        no);
    when(pay.contact(eq(no), anyMap())).thenReturn(Map.of("entityNo", no, "contactVersion", 1));
    String spoof =
        "{\"requestNo\":\"c1\",\"expectedContactVersion\":0,\"schemaVersion\":\"TW_ENTITY_2\","
            + "\"contactSource\":\"ACCOUNT\",\"contactName\":\"Spoof\",\"contactMobile\":\"0900000000\","
            + "\"contactEmail\":\"chen@example.com.tw\",\"contactSameAddress\":true,"
            + "\"sourceScope\":\"ATTACK\",\"actorRef\":\"OTHER\"}";
    var saved = postJson(token, "/biz/entity/contact", withEntity(spoof, no));
    assertThat(saved.path("code").asInt()).as(saved.toString()).isZero();
    var body = ArgumentCaptor.forClass(Map.class);
    verify(pay).contact(eq(no), body.capture());
    assertThat(body.getValue().get("contactName")).isEqualTo("陳小華");
    assertThat(body.getValue().get("contactMobile")).isEqualTo("0912345678");
    assertThat(body.getValue().get("contactEmail")).isEqualTo("chen@example.com.tw");
    assertThat(body.getValue().get("expectedContactVersion")).isEqualTo(0L);
    assertThat(body.getValue().get("sourceScope")).isNotEqualTo("ATTACK");
    assertThat(body.getValue().get("actorRef")).isNotEqualTo("OTHER");
    assertThat(BizEntityProfileControllerAccess.localMobile("+886 912-345-678"))
        .isEqualTo("0912345678");
    assertThat(BizEntityProfileControllerAccess.localMobile("15912345678")).isNull();
    var badMobile =
        postJson(
            token,
            "/biz/entities/" + no + "/contact", // 旧路径别名，pocket/ai-shop-bapp 切换后删除
            spoof.replace("\"c1\"", "\"c2\"").replace("0900000000", "123"));
    assertThat(badMobile.path("code").asInt()).as(badMobile.toString()).isEqualTo(10400);
    clearInvocations(pay);
    var denied = postJson(login(), "/biz/entity/contact", withEntity(spoof, no));
    assertThat(denied.path("code").asInt()).as(denied.toString()).isEqualTo(10403);
    verifyNoInteractions(pay);
  }

  @Test
  void revisionDiscardIsForwardedForTheOwner() throws Exception {
    String token = login();
    String no = newEntity(token);
    when(pay.discardRevision(eq(no), anyMap()))
        .thenReturn(Map.of("entityNo", no, "version", 4, "revisionState", "EFFECTIVE"));
    String body =
        "{\"requestNo\":\"d1\",\"expectedVersion\":3,\"schemaVersion\":\"TW_ENTITY_2\"}";
    var done = postJson(token, "/biz/entity/revision-discards", withEntity(body, no));
    assertThat(done.path("code").asInt()).as(done.toString()).isZero();
    var sent = ArgumentCaptor.forClass(Map.class);
    verify(pay).discardRevision(eq(no), sent.capture());
    assertThat(sent.getValue().get("expectedVersion")).isEqualTo(3L);
    when(pay.discardRevision(eq(no), anyMap()))
        .thenThrow(
            new ServiceCallException(CallOutcome.REMOTE_ERROR, "PAY", 409, "not discardable"));
    var refused =
        // 旧路径别名，pocket/ai-shop-bapp 切换后删除
        postJson(token, "/biz/entities/" + no + "/revision-discards", body.replace("d1", "d2"));
    assertThat(refused.path("code").asInt()).as(refused.toString()).isEqualTo(10409);
  }

  @Test
  void previewIsOwnerOnlyAndNotCached() throws Exception {
    String token = login();
    String no = newEntity(token);
    String file = "0123456789abcdef0123456789abcdef";
    byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3};
    when(pay.preview(eq(no), eq(file), anyString(), anyString()))
        .thenReturn(org.springframework.http.ResponseEntity.ok(jpeg));
    var response =
        mvc()
            .perform(
                get("/biz/entity/file/preview").param("entityNo", no).param("file", file)
                    .header("Authorization", "Bearer " + token))
            .andReturn()
            .getResponse();
    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(response.getContentAsByteArray()).isEqualTo(jpeg);
    assertThat(response.getContentType()).startsWith("image/jpeg");
    assertThat(response.getHeader("Cache-Control")).isEqualTo("no-store");
    when(pay.preview(eq(no), eq(file), anyString(), anyString()))
        .thenReturn(org.springframework.http.ResponseEntity.noContent().build());
    var none =
        mvc()
            .perform(
                /* 旧路径别名，pocket/ai-shop-bapp 切换后删除 */ get("/biz/entities/" + no + "/files/" + file + "/preview")
                    .header("Authorization", "Bearer " + token))
            .andReturn()
            .getResponse();
    assertThat(none.getStatus()).isEqualTo(204);
    clearInvocations(pay);
    var bad =
        mvc()
            .perform(
                get("/biz/entity/file/preview").param("entityNo", no).param("file", "not-a-file")
                    .header("Authorization", "Bearer " + token))
            .andReturn()
            .getResponse();
    // Errors come in the API envelope.
    assertThat(json.readTree(bad.getContentAsString()).path("code").asInt()).isEqualTo(10400);
    var denied =
        json.readTree(
            mvc()
                .perform(
                    get("/biz/entity/file/preview").param("entityNo", no).param("file", file)
                        .header("Authorization", "Bearer " + login()))
                .andReturn()
                .getResponse()
                .getContentAsString());
    assertThat(denied.path("code").asInt()).as(denied.toString()).isEqualTo(10403);
    verifyNoInteractions(pay);
  }

  private tools.jackson.databind.JsonNode createAs(String token, Map<String, Object> body) throws Exception {
    return json.readTree(
        mvc()
            .perform(
                post("/biz/entities")
                    .header("Authorization", "Bearer " + token)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsString(body)))
            .andReturn()
            .getResponse()
            .getContentAsString());
  }

  @Test
  void naturalPersonIsCreatedWithoutTaxNumberAndProjectedOnTheirMaskedIdCard() throws Exception {
    String token = login();
    var tooLong =
        createAs(token, Map.of("requestNo", "np-long", "name", "林".repeat(21), "legalForm", "NATURAL_PERSON"));
    assertThat(tooLong.path("code").asInt()).as(tooLong.toString()).isEqualTo(10400);
    var withTax =
        createAs(
            token,
            Map.of(
                "requestNo", "np-tax", "name", "林小美", "legalForm", "NATURAL_PERSON",
                "profileFields",
                Map.of("taxNo", "12345678", "contactName", "林小美", "contactMobile", "0912345678",
                    "contactEmail", "lin@example.test")));
    assertThat(withTax.path("code").asInt()).as("a natural person has no tax number").isEqualTo(10400);
    var created =
        createAs(token, Map.of("requestNo", "np-1", "name", "林小美", "legalForm", "NATURAL_PERSON"));
    assertThat(created.path("code").asInt()).as(created.toString()).isZero();
    String no = created.path("data").path("entity").path("entityNo").asString();
    String tenant =
        jdbc.queryForObject("SELECT tenant_no FROM mch_entity WHERE entity_no=?", String.class, no);
    jdbc.update("UPDATE mch_entity SET market='TW' WHERE entity_no=?", no);
    registration.observe(tenant, no, "TEST-U", "submit-p1");
    var facts = new java.util.HashMap<String, Object>();
    facts.putAll(
        Map.of(
            "available", true, "entityNo", no, "market", "TW", "revision", 1, "revisionRef", "PM9-R1",
            "name", "林小美", "legalForm", "NATURAL_PERSON",
            "evidenceRef", "file:entity-profile/" + "b".repeat(32),
            "identityMasked", "A12****789", "identityHash", "c".repeat(64)));
    when(pay.approvedRegistration(eq(no), anyString())).thenReturn(facts);
    when(pay.result(eq(no), eq("submit-p1"), anyString(), anyString()))
        .thenReturn(Map.of("submittedProfileVersion", 1, "submittedRevisionNo", "PM9-R1"));
    var target = new Target(tenant, no, "TEST-U", "submit-p1");
    projector.project(target);
    projector.project(target);
    assertThat(jdbc.queryForMap("SELECT status,legal_form,biz_qualification FROM mch_entity WHERE entity_no=?", no))
        .containsEntry("status", "ACTIVE")
        .containsEntry("legal_form", "NATURAL_PERSON")
        .containsEntry("biz_qualification", "UNREGISTERED");
    assertThat(jdbc.queryForList(
            "SELECT qual_type,qual_number FROM mch_qualification WHERE entity_no=?", no))
        .singleElement()
        .satisfies(r -> assertThat(r).containsEntry("qual_type", "ID_CARD").containsEntry("qual_number", "A12****789"));
    assertThat(jdbc.queryForObject(
            "SELECT pay_registration_no FROM mch_entity WHERE entity_no=?", String.class, no))
        .isNull();
    // 台湾发票 P1 S8：个人固定 NONE_NATURAL_PERSON（核准资料没带也一样），不能开发票
    assertThat(jdbc.queryForObject("SELECT invoice_usage FROM mch_entity WHERE entity_no=?", String.class, no))
        .isEqualTo("NONE_NATURAL_PERSON");
    assertThat(invoiceEligibility.of(tenant, no).reason()).isEqualTo("NATURAL_PERSON");
    assertThat(jdbc.queryForList("SELECT * FROM mch_qualification WHERE entity_no=?", no).toString())
        .as("the full ID number is never stored by the host")
        .doesNotContain("A123456789");
  }
}
