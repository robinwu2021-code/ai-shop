package ai.neargo.shop.portal.biz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BizStoredValueRechargeControllerTest {

    private final StoredValueRechargeService recharges = mock(StoredValueRechargeService.class);
    private final BizStoredValueRechargeController api = new BizStoredValueRechargeController(recharges, null);

    @AfterEach
    void clear() {
        BizContext.clear();
    }

    @Test
    @DisplayName("列表默认看当前门店；可以换成自己能管的店，管不了的店拒绝")
    void listStaysInMyStores() {
        BizContext.set(new BizContext("M1", Set.of(), Set.of(), Set.of("S1", "S2"), "S1", false));
        api.list(null, null, null, 20);
        verify(recharges).list("M1", "S1", null, null, 20);
        api.list("S2", "MB1", "WAIT_COLLECTION", 50);
        verify(recharges).list("M1", "S2", "MB1", "WAIT_COLLECTION", 50);
        assertThatThrownBy(() -> api.list("S3", null, null, 20)).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verifyNoMoreInteractions(recharges);
    }
}
