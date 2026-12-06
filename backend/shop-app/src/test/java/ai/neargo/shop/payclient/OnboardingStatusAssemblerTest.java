package ai.neargo.shop.payclient;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 台湾 P0 S4a（契约 K4）：appState 映射、canReceiveMoney 三条件、隐藏作废行、只拷契约键。 */
class OnboardingStatusAssemblerTest {

  @Test
  void mapsEveryContractStateToTheAppState() {
    var expected = Map.ofEntries(
        Map.entry("WAITING_PLATFORM", "PLATFORM_PROCESSING"), Map.entry("INTERNAL_REVIEW", "PLATFORM_PROCESSING"),
        Map.entry("PROCESSING", "PLATFORM_PROCESSING"), Map.entry("RETRY", "PLATFORM_PROCESSING"),
        Map.entry("PREFILL_PENDING", "PLATFORM_PROCESSING"), Map.entry("PENDING_CREDENTIAL", "PLATFORM_PROCESSING"),
        Map.entry("PENDING_BIND", "PLATFORM_PROCESSING"), Map.entry("CHANNEL_REVIEW", "CHANNEL_REVIEW"),
        Map.entry("SUPPLEMENT_REQUIRED", "SUPPLEMENT_REQUIRED"), Map.entry("NEED_SIGN", "ACTION_REQUIRED"),
        Map.entry("ACTIVE", "ACTIVE"), Map.entry("SUSPENDED", "SUSPENDED"), Map.entry("REJECTED", "REJECTED"),
        // 核准不等于能收钱；不认识的状态一律处理中
        Map.entry("APPROVED", "PLATFORM_PROCESSING"), Map.entry("SOMETHING_NEW", "PLATFORM_PROCESSING"));
    expected.forEach((state, app) -> assertThat(OnboardingStatusAssembler.appState(state)).as(state).isEqualTo(app));
  }

  @Test
  void mapsNearPayStatusAndLayersThePlanOnTop() {
    var draft = Map.of("version", 7, "platformReview", "APPROVED", "submittedRevisionNo", "R3",
        "supplementFields", List.of("bankAccount"), "allowedActions", List.of("EDIT"), "fields", Map.of("taxNo", "secret"));
    var status = Map.of("entityNo", "E1", "storeNo", "S1", "storeStatus", "ACTIVE", "storeCanReceiveMoney", true,
        "channels", List.of(
            Map.ofEntries(Map.entry("code", "LINEPAY"), Map.entry("state", "ACTIVE"), Map.entry("appState", "ACTIVE"),
                Map.entry("accountNoMasked", "****1234"), Map.entry("accountState", "ACTIVE"), Map.entry("bound", true),
                Map.entry("canReceiveMoney", true), Map.entry("apiOnboarding", true), Map.entry("internalNote", "x")),
            Map.of("code", "JKOPAY", "state", "PENDING_BIND", "appState", "PLATFORM_PROCESSING",
                "bound", false, "canReceiveMoney", false, "retryAfter", 1700000000000L),
            Map.of("code", "NEWEBPAY", "state", "SUPERSEDED")));
    var open = OnboardingStatusAssembler.assemble("E1", "S1", draft, status, true);
    assertThat(open).containsEntry("entityNo", "E1").containsEntry("storeNo", "S1").containsEntry("profileVersion", 7)
        .containsEntry("storeCanReceiveMoney", true).containsEntry("planActive", true).doesNotContainKey("fields");
    @SuppressWarnings("unchecked") var entity = (Map<String, Object>) open.get("entity");
    assertThat(entity).containsEntry("review", "APPROVED").containsEntry("submittedRevisionNo", "R3")
        .containsEntry("supplementFields", List.of("bankAccount")).containsEntry("supplementDocuments", List.of())
        .containsEntry("submittedAt", null);
    @SuppressWarnings("unchecked") var rows = (List<Map<String, Object>>) open.get("channels");
    assertThat(rows).extracting(r -> r.get("code")).containsExactly("LINEPAY", "JKOPAY");
    assertThat(rows.get(0)).containsEntry("appState", "ACTIVE").containsEntry("canReceiveMoney", true)
        .containsEntry("merchantNoMasked", "****1234").containsEntry("accountState", "ACTIVE").containsEntry("bound", true)
        .containsEntry("apiOnboarding", true).doesNotContainKey("internalNote").doesNotContainKey("accountNoMasked")
        .containsEntry("timeline", null).containsEntry("nextAction", null).containsEntry("reasonCode", null)
        .containsEntry("supplementFields", null);
    assertThat(rows.get(1)).containsEntry("appState", "PLATFORM_PROCESSING").containsEntry("canReceiveMoney", false)
        .containsEntry("retryAfter", 1700000000000L);

    // 方案未生效（门店还没开）：near-pay 说能收也不算
    var pending = OnboardingStatusAssembler.assemble("E1", "S1", draft, status, false);
    assertThat(pending).containsEntry("storeCanReceiveMoney", false).containsEntry("planActive", false);
  }

  @Test
  void noDraftYetReadsAsNotSubmitted() {
    var none = OnboardingStatusAssembler.assemble("E1", "S1", null, null, true);
    @SuppressWarnings("unchecked") var entity = (Map<String, Object>) none.get("entity");
    assertThat(entity).containsEntry("review", "NONE").containsEntry("allowedActions", List.of());
    assertThat(none).containsEntry("channels", List.of()).containsEntry("storeCanReceiveMoney", false);
  }
}
