package ai.neargo.shop.trade.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.spi.trade.SubOrderBuyerPort.Placement;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 来单提醒：只有餐饮的门店销售单（后付结帐单）算「已经提醒过」，先付单与别的来源付清都要提醒。 */
class SubOrderPlacementTest {
    private final StoreOrderMapper orders = mock(StoreOrderMapper.class);

    @BeforeAll
    static void columns() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), OrdSubOrder.class);
    }

    @ParameterizedTest
    @CsvSource({
        "FOOD, STORE_SALE, true",
        "FOOD, LEGACY_FUNDED, false",
        "BEAUTY, STORE_SALE, false",
        "RETAIL, STORE_SALE, false",
        ", STORE_SALE, false"
    })
    void onlyTheBillOfAnAlreadyPlacedOrderIsAnnounced(String caller, String admission, boolean announced) {
        var order = new OrdSubOrder();
        order.setCaller(caller);
        order.setAdmissionKind(admission);
        order.setFulfillment(Fulfillments.DINE_IN);
        when(orders.selectOne(any())).thenReturn(order);
        assertThat(new SubOrderBuyerPortImpl(orders, mock(OrderItemMapper.class)).placementOf("SO1"))
                .contains(new Placement(Fulfillments.DINE_IN, announced));
    }
}
