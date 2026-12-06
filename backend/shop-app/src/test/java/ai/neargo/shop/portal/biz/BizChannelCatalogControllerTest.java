package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.payclient.PayStoreOnboardingApi;
import ai.neargo.svc.client.CallOutcome;
import ai.neargo.svc.client.ServiceCallException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

/** 台湾 P0 S6b（契约 K1）：入参校验在本地，目录原样转发但不出费率。 */
class BizChannelCatalogControllerTest {
  final PayStoreOnboardingApi pay = mock(PayStoreOnboardingApi.class);
  final BizChannelCatalogController controller = new BizChannelCatalogController(pay);

  @Test
  void forwardsMarketAndLegalFormAndDropsRates() {
    when(pay.channelCatalog("TW", "ENTERPRISE"))
        .thenReturn(Map.of(
            "market", "TW",
            "catalogVersion", "TW_CATALOG_1",
            "channels", List.of(Map.of(
                "code", "LINEPAY", "applicable", true, "feeRate", "0.022", "settlementFee", 15,
                "estimatedReviewDays", Map.of("min", 7, "max", 14)))));
    var data = controller.catalog("TW", "ENTERPRISE");
    assertThat(data).containsEntry("catalogVersion", "TW_CATALOG_1");
    @SuppressWarnings("unchecked")
    var channel = (Map<String, Object>) ((List<?>) data.get("channels")).getFirst();
    assertThat(channel).containsEntry("code", "LINEPAY").containsKey("estimatedReviewDays")
        .doesNotContainKeys("feeRate", "settlementFee");
    when(pay.channelCatalog("TW", null)).thenReturn(Map.of("market", "TW", "channels", List.of()));
    assertThat(controller.catalog("TW", null)).containsEntry("market", "TW");
  }

  @Test
  void rejectsUnsupportedMarketAndLegalFormWithoutCallingPay() {
    assertThatThrownBy(() -> controller.catalog("CN", null))
        .isInstanceOfSatisfying(BizDetailedException.class,
            e -> assertThat(e.details()).containsEntry("reason", "MARKET_UNSUPPORTED"));
    assertThatThrownBy(() -> controller.catalog(null, null)).isInstanceOf(BizDetailedException.class);
    assertThatThrownBy(() -> controller.catalog("TW", "LLC"))
        .isInstanceOfSatisfying(BizDetailedException.class,
            e -> assertThat(e.details()).containsEntry("reason", "INVALID_LEGAL_FORM"));
    verifyNoInteractions(pay);
  }

  @Test
  void payOutageIsADependencyFailureAndTheRouteIsAccountScoped() {
    when(pay.channelCatalog("TW", null))
        .thenThrow(new ServiceCallException(CallOutcome.TIMEOUT, "PAY", 0, "down"));
    assertThatThrownBy(() -> controller.catalog("TW", null))
        .isInstanceOfSatisfying(BizException.class,
            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE));
    assertThat(BizChannelCatalogController.class.getAnnotation(PreAuthorize.class).value())
        .isEqualTo("@perm.merchantAccount()");
  }
}
