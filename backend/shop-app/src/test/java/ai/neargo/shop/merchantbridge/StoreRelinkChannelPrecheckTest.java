package ai.neargo.shop.merchantbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 台湾 P0 S9b：店上有渠道绑定或在途进件时，换主体预检报 STORE_HAS_CHANNELS；near-pay 没报就按未知拦。 */
class StoreRelinkChannelPrecheckTest {
  final PaySourceLinkApi api = mock(PaySourceLinkApi.class);

  StoreRelinkPrecheck.Inspection inspect(PaySourceLinkApi.StoreRelinkCheck pay) {
    var local = mock(StoreRelinkLocalPolicy.class);
    when(local.inspect("T", "U", "E1", "S1", "E2", null))
        .thenReturn(new StoreRelinkLocalPolicy.Check(Map.of("version", 3L), List.of(), 0));
    var snapshots = mock(StoreSnapshotReader.class);
    when(snapshots.read("S1")).thenReturn(Optional.of(new StoreSnapshotReader.Snapshot(
        42, "S1", "E1", "e", null, "TW", "s", null, null, null, null, null, "ACTIVE", false, 1)));
    var properties = mock(StoreSyncProperties.class);
    when(properties.sourceScope()).thenReturn("SCOPE");
    when(api.relinkCheck("SCOPE", "E1", "42", "S1")).thenReturn(pay);
    var provider = new StaticListableBeanFactory(Map.of("pay", api)).getBeanProvider(PaySourceLinkApi.class);
    return new StoreRelinkPrecheck(local, provider, properties, snapshots, true).inspect("T", "U", "E1", "S1", "E2");
  }

  static PaySourceLinkApi.StoreRelinkCheck pay(Boolean bound, Boolean inFlight) {
    return new PaySourceLinkApi.StoreRelinkCheck(true, false, false, false, false, List.of(), bound, inFlight);
  }

  @Test
  void cleanStoreIsAllowed() {
    var result = inspect(pay(false, false));
    assertThat(result.allowed()).isTrue();
    assertThat(result.blockers()).isEmpty();
    assertThat(result.storeVersion()).isEqualTo(3L);
  }

  @Test
  void boundChannelsOrInFlightOnboardingBlock() {
    assertThat(inspect(pay(true, false)).blockers()).containsExactly("STORE_HAS_CHANNELS");
    var inFlight = inspect(pay(false, true));
    assertThat(inFlight.allowed()).isFalse();
    assertThat(inFlight.blockers()).containsExactly("STORE_HAS_CHANNELS");
    assertThat(inspect(pay(true, true)).blockers()).containsExactly("STORE_HAS_CHANNELS");
  }

  @Test
  void anOlderPayThatDoesNotReportChannelsIsNotTakenAsClean() {
    var old = inspect(new PaySourceLinkApi.StoreRelinkCheck(true, false, false, false, false, List.of()));
    assertThat(old.allowed()).isFalse();
    assertThat(old.blockers()).containsExactly("CHANNEL_STATE_UNKNOWN");
    // near-pay 自己在 blockers 里报的照样透传、去重
    var reported = inspect(new PaySourceLinkApi.StoreRelinkCheck(
        true, false, false, false, false, List.of("STORE_HAS_CHANNELS"), true, false));
    assertThat(reported.blockers()).containsExactly("STORE_HAS_CHANNELS");
  }
}
