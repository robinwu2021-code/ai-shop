package ai.neargo.shop.beauty.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.beauty.api.biz.BeautyStoreAdmission;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.method.HandlerMethod;

/** 只有服务业门店能用商家端的美业接口（TDD-美业准入兼容与监控 AC2、AC3）。 */
class BeautyStoreAdmissionTest {
    private final StoreDirectoryPort stores = mock(StoreDirectoryPort.class);
    private final BeautyStoreAdmission admission = new BeautyStoreAdmission(
            new StaticListableBeanFactory(Map.of("stores", stores)).getBeanProvider(StoreDirectoryPort.class));

    @AfterEach
    void clear() {
        BizContext.clear();
    }

    @Test
    void refusesOtherIndustriesWithAReason() {
        store("RETAIL");
        assertThatThrownBy(() -> enter(mock(HandlerMethod.class)))
                .isInstanceOfSatisfying(BizDetailedException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN);
                    assertThat(failure.details()).isEqualTo(Map.of("reason", "STORE_NOT_BEAUTY"));
                });
    }

    @Test
    void admitsServiceStoresAndOldStoresWithoutAType() {
        store("SERVICE");
        assertThat(enter(mock(HandlerMethod.class))).isTrue();
        store(null);
        assertThat(enter(mock(HandlerMethod.class))).isTrue();
    }

    @Test
    void leavesUnknownPathsAndMissingStoresToTheHost() {
        store("RETAIL");
        assertThat(enter(new Object())).isTrue();
        BizContext.clear();
        assertThat(enter(mock(HandlerMethod.class))).isTrue();
    }

    private boolean enter(Object handler) {
        return admission.preHandle(null, null, handler);
    }

    private void store(String type) {
        when(stores.businessTypeOf("A")).thenReturn(Optional.ofNullable(type));
        BizContext.set(new BizContext("E", Set.of(), Set.of(), Set.of("A"), "A", false, Map.of(), Map.of()));
    }
}
