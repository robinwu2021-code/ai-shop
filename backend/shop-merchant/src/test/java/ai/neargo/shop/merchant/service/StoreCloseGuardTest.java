package ai.neargo.shop.merchant.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.entity.MchStore;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.impl.MerchantGovernServiceImpl;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;

/** 关店前置检查（TDD-门店状态三维拆分 AC5：close_blocked_by_open_orders） */
class StoreCloseGuardTest {

    @SuppressWarnings("unchecked")
    private static MerchantGovernServiceImpl service(MchStoreMapper mapper, OpenOrderPort port) {
        var service = mock(MerchantGovernServiceImpl.class, CALLS_REAL_METHODS);
        ReflectionTestUtils.setField(service, "storeProfileMapper", mapper);
        ObjectProvider<OpenOrderPort> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(port);
        service.setOpenOrders(provider);
        return service;
    }

    private static MchStore store(boolean isDefault) {
        var s = new MchStore();
        s.setId(1L);
        s.setEntityNo("E1");
        s.setStoreNo("S2");
        s.setStatus(MchStore.ACTIVE);
        s.setIsDefault(isDefault);
        return s;
    }

    @Test
    @DisplayName("有未完成订单或售后 → 70111，data.blockers 列出件数，状态不动")
    void closeBlockedByOpenOrders() {
        var mapper = mock(MchStoreMapper.class);
        when(mapper.selectOne(any())).thenReturn(store(false));
        var port = mock(OpenOrderPort.class);
        when(port.countOpenByStore("S2")).thenReturn(2L);
        when(port.countOpenAfterSalesByStore("S2")).thenReturn(1L);

        assertThatThrownBy(() -> service(mapper, port).closeStore("S2", "撤店", "OP1"))
                .isInstanceOfSatisfying(BizDetailedException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_CLOSE_BLOCKED);
                    assertThat(e.details().get("blockers")).isEqualTo(List.of(
                            Map.of("type", "OPEN_ORDERS", "count", 2L),
                            Map.of("type", "OPEN_AFTER_SALES", "count", 1L)));
                });
        verify(mapper, never()).update(any(), any(Wrapper.class));
    }

    @Test
    @DisplayName("查不了未完成单就不关（终态动作不在不确定时做）")
    void closeRefusedWhenOrderPortMissing() {
        var mapper = mock(MchStoreMapper.class);
        when(mapper.selectOne(any())).thenReturn(store(false));
        assertThatThrownBy(() -> service(mapper, null).closeStore("S2", "撤店", "OP1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE));
        verify(mapper, never()).update(any(), any(Wrapper.class));
    }

    @Test
    @DisplayName("默认店不能直接关：先转默认")
    void defaultStoreCannotClose() {
        var mapper = mock(MchStoreMapper.class);
        when(mapper.selectOne(any())).thenReturn(store(true));
        assertThatThrownBy(() -> service(mapper, mock(OpenOrderPort.class)).closeStore("S2", "撤店", "OP1"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.ORDER_STATE_ILLEGAL));
    }
}
