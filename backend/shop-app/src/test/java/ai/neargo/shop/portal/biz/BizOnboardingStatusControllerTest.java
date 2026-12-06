package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.merchant.service.MerchantEntityService;
import ai.neargo.shop.payclient.PayEntityProfileApi;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** 台湾 P0 S4a（契约 K4）：所选门店且属该主体；合成草稿与本店渠道状态；回查限流给 REFRESH_THROTTLED。 */
class BizOnboardingStatusControllerTest {
  final MerchantEntityService entities = mock(MerchantEntityService.class);
  final StoreSnapshotReader stores = mock(StoreSnapshotReader.class);
  final PayEntityProfileApi profiles = mock(PayEntityProfileApi.class);
  final PayStoreOnboardingApi pay = mock(PayStoreOnboardingApi.class);
  final StoreSyncProperties properties = mock(StoreSyncProperties.class);
  final BizOnboardingStatusController controller =
      new BizOnboardingStatusController(entities, stores, profiles, pay, properties);

  @BeforeEach
  void selectedStore() {
    var user = new LoginUser(Realm.MERCHANT, SubjectKind.USR, "U1", "o", List.of(), List.of(), null, null);
    SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    BizContext.set(new BizContext("E1", Set.of(), Set.of()).withStore("S1"));
    when(properties.sourceScope()).thenReturn("SCOPE");
    store("S1", "E1", "ACTIVE");
    when(profiles.read("E1", "SCOPE")).thenReturn(Map.of("version", 3, "platformReview", "REVIEWING"));
  }

  @AfterEach
  void clear() {
    SecurityContextHolder.clearContext();
    BizContext.clear();
  }

  void store(String no, String entity, String status) {
    when(stores.read(no)).thenReturn(Optional.of(new StoreSnapshotReader.Snapshot(1, no, entity, "n", null, "TW",
        "s", null, null, null, null, null, status, false, 1)));
  }

  @Test
  @SuppressWarnings("unchecked")
  void readsTheSelectedStoresChannelsAndTheEntityDraft() {
    when(pay.storeChannelStatus("SCOPE", "E1", "S1"))
        .thenReturn(Map.of("channels", List.of(Map.of("code", "LINEPAY", "state", "ACTIVE", "canReceiveMoney", true))));
    var data = controller.status("E1", "S1");
    verify(entities).detail("U1", "E1");
    assertThat(data).containsEntry("profileVersion", 3).containsEntry("storeCanReceiveMoney", true);
    assertThat((Map<String, Object>) data.get("entity")).containsEntry("review", "REVIEWING");
  }

  @Test
  void storeMustBeTheSelectedOneAndBelongToTheEntity() {
    assertThatThrownBy(() -> controller.status("E1", "S2"))
        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    store("S1", "E9", "ACTIVE");
    assertThatThrownBy(() -> controller.status("E1", "S1"))
        .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    verifyNoInteractions(pay);
  }

  @Test
  void pendingOpenStoreCannotReceiveYet() {
    store("S1", "E1", "PENDING_OPEN");
    when(pay.storeChannelStatus("SCOPE", "E1", "S1"))
        .thenReturn(Map.of("channels", List.of(Map.of("code", "LINEPAY", "state", "ACTIVE"))));
    assertThat(controller.status("E1", "S1")).containsEntry("storeCanReceiveMoney", false).containsEntry("planActive", false);
  }

  @Test
  @SuppressWarnings("unchecked")
  void refreshForwardsActorAndRequestAndOnlyAllThrottledIsThrottled() {
    var body = ArgumentCaptor.forClass(Map.class);
    when(pay.refreshStoreChannelStatus(body.capture()))
        .thenReturn(Map.of(
            "status", Map.of("channels", List.of(Map.of("code", "JKOPAY", "state", "CHANNEL_REVIEW", "appState", "CHANNEL_REVIEW"))),
            "refresh", List.of(Map.of("channel", "JKOPAY", "result", "REFRESHED"),
                Map.of("channel", "LINEPAY", "result", "THROTTLED", "retryAfterSeconds", 30))));
    var data = controller.refresh(new BizOnboardingStatusController.Refresh("E1", "S1", "RQ1"));
    assertThat(body.getValue()).containsEntry("sourceScope", "SCOPE").containsEntry("actorRef", "U1")
        .containsEntry("entityNo", "E1").containsEntry("storeNo", "S1").containsEntry("requestNo", "RQ1");
    assertThat((List<Map<String, Object>>) data.get("channels")).singleElement()
        .satisfies(c -> assertThat(c).containsEntry("appState", "CHANNEL_REVIEW"));

    reset(pay);
    when(pay.refreshStoreChannelStatus(any())).thenReturn(Map.of(
        "status", Map.of("channels", List.of()),
        "refresh", List.of(Map.of("channel", "JKOPAY", "result", "THROTTLED", "retryAfterSeconds", 42),
            Map.of("channel", "LINEPAY", "result", "THROTTLED", "retryAfterSeconds", 17),
            Map.of("channel", "NEWEBPAY", "result", "SKIPPED"))));
    assertThatThrownBy(() -> controller.refresh(new BizOnboardingStatusController.Refresh("E1", "S1", "RQ2")))
        .isInstanceOfSatisfying(BizDetailedException.class, e -> {
          assertThat(e.errorCode()).isEqualTo(ErrorCode.TOO_MANY_REQUESTS);
          assertThat(e.details()).isEqualTo(Map.of("reason", "REFRESH_THROTTLED", "retryAfterSeconds", 17));
        });
  }

  @Test
  void onlySkippedOrNothingIsNotThrottled() {
    assertThat(BizOnboardingStatusController.allThrottled(List.of(Map.of("result", "SKIPPED")))).isNull();
    assertThat(BizOnboardingStatusController.allThrottled(List.of())).isNull();
    assertThat(BizOnboardingStatusController.allThrottled(null)).isNull();
    assertThat(BizOnboardingStatusController.allThrottled(List.of(Map.of("result", "THROTTLED"),
        Map.of("result", "FAILED")))).isNull();
  }
}
