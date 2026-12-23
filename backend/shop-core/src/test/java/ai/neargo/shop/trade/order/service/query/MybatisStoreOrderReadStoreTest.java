package ai.neargo.shop.trade.order.service.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdStatusLog;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

/** 顾客端读单条件只含当前账号，父单也要是同一账号的。 */
class MybatisStoreOrderReadStoreTest {
    private final StoreOrderMapper orders = mock(StoreOrderMapper.class);
    private final PaymentMapper payments = mock(PaymentMapper.class);
    private final MybatisStoreOrderReadStore store =
            new MybatisStoreOrderReadStore(orders, payments, mock(OrderItemMapper.class),
                    mock(OrderStatusLogMapper.class), mock(MerchantQueryPort.class));

    @BeforeAll
    static void tables() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (var type : List.of(OrdSubOrder.class, OrdOrder.class, OrdItem.class, OrdStatusLog.class)) {
            TableInfoHelper.initTableInfo(assistant, type);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void readableConditionMatchesOnlyTheAccount() {
        store.findReadable("SO1", new CustomerReadScope("U1"));

        ArgumentCaptor<LambdaQueryWrapper<OrdSubOrder>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(orders).selectOne(query.capture());
        String sql = query.getValue().getSqlSegment();
        assertThat(sql).contains("p.customer_kind='USER'", "p.guest_no IS NULL").doesNotContain("GUEST");
        assertThat(query.getValue().getParamNameValuePairs().values())
                .containsOnly("MAIN", "U1", "SO1");
    }

    @Test
    void parentMustBelongToTheSameAccount() {
        var child = new OrdSubOrder();
        child.setTenantNo("MAIN");
        child.setStoreOrderNo("SO1");
        child.setPayGroupNo("PG1");
        child.setCustomerKind("USER");
        child.setUserNo("U1");
        var parent = new OrdOrder();
        parent.setTenantNo("MAIN");
        parent.setPayGroupNo("PG1");
        parent.setCustomerKind("USER");
        parent.setUserNo("U1");
        when(orders.selectOne(any())).thenReturn(child);
        when(payments.selectList(any())).thenReturn(List.of(parent));

        assertThat(store.findReadable("SO1", new CustomerReadScope("U1")).payment()).isSameAs(parent);

        parent.setUserNo("U2");
        assertThat(store.findReadable("SO1", new CustomerReadScope("U1"))).isNull();
    }
}
