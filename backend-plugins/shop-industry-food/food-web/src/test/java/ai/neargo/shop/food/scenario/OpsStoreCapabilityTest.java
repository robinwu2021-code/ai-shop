package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.api.ops.OpsStoreCapabilityController;
import ai.neargo.shop.food.api.ops.OpsStoreCapabilityController.Get;
import ai.neargo.shop.food.api.ops.OpsStoreCapabilityController.Save;
import ai.neargo.shop.food.dto.SaveTradingOptionsReq;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.StoreTradingOptionsVO;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

/** 平台只能动自己数据范围里、真属于那个商家的门店；读与改各用各的权限。 */
class OpsStoreCapabilityTest {
    private final StoreOperationService service = mock(StoreOperationService.class);
    private final StoreDirectoryPort stores = mock(StoreDirectoryPort.class);
    private final OpsStoreCapabilityController controller = new OpsStoreCapabilityController(service, stores);
    private final SaveTradingOptionsReq open = new SaveTradingOptionsReq(true, 120, false, 4L);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void login(String merchant) {
        var user = new LoginUser(Realm.OPERATOR, SubjectKind.OPS, "OP", "support", List.of(), List.of(), "MAIN",
                DataScopeSpec.of(ScopeDim.MERCHANT, Set.of(merchant)));
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }

    private void storeOf(String entity) {
        when(stores.cards(List.of("S"))).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard(
                "S", "store", entity, null, "ACTIVE", true, null, null, null, null, 0, 0)));
    }

    @Test
    void savesUnderTheOperatorAndReturnsWhatIsNowInForce() {
        login("M1");
        storeOf("M1");
        when(service.getPolicy(eq("M1"), eq("S"), any())).thenReturn(new StoreOperationPolicyResultVO(
                "P", "UTC", 240, "PREPAY", List.of("PREPAY_DINE_IN", "PREPAY_DINING_MINUTES:120"), 5));
        assertThat(controller.save(new Save("M1", "S", open), "KEY"))
                .isEqualTo(new StoreTradingOptionsVO("M1", "S", "PREPAY", true, 120, false, 5));
        verify(service).saveTradingOptions("M1", "S", "OP", open, "KEY");
    }

    @Test
    void anotherMerchantOrABorrowedStoreIsRefusedBeforeAnyRead() {
        login("M1");
        assertThatThrownBy(() -> controller.save(new Save("M2", "S", open), "KEY")).isInstanceOf(BizException.class);
        storeOf("M2");
        assertThatThrownBy(() -> controller.get(new Get("M1", "S"))).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> controller.save(new Save("M1", "S", open), "KEY")).isInstanceOf(BizException.class);
        verifyNoInteractions(service);
    }

    @Test
    void readingAndChangingNeedDifferentPermissionsAndTheBodyIsFlat() throws Exception {
        assertThat(OpsStoreCapabilityController.class.getMethod("get", Get.class).getAnnotation(PreAuthorize.class)
                .value()).contains(Perms.SYSTEM_INDUSTRY_READ);
        assertThat(OpsStoreCapabilityController.class.getMethod("save", Save.class, String.class)
                .getAnnotation(PreAuthorize.class).value()).contains(Perms.SYSTEM_INDUSTRY_UPDATE);
        assertThat(new ObjectMapper().readValue("{\"entityNo\":\"M1\",\"storeNo\":\"S\",\"prepayDineIn\":true,"
                + "\"prepayDiningMinutes\":120,\"postpayDeferRetailOrder\":false,\"version\":4}", Save.class))
                .isEqualTo(new Save("M1", "S", open));
    }
}
