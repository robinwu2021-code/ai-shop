package ai.neargo.shop.trade.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.trade.entity.OrdCartItem;
import ai.neargo.shop.trade.mapper.TradeMappers.CartItemMapper;
import com.baomidou.mybatisplus.annotation.TableName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 购物车行落在门店交易库的设计表 {@code ord_cart_item}，新行带业务唯一键（TDD-零售域对齐门店交易库 §2.12 R2a）。 */
class CartWritePortImplTest {

    @Test
    void cart_line_entity_maps_to_the_design_table() {
        assertThat(OrdCartItem.class.getAnnotation(TableName.class).value()).isEqualTo("ord_cart_item");
    }

    @Test
    void new_cart_line_gets_a_business_number() {
        CartItemMapper mapper = mock(CartItemMapper.class);
        when(mapper.selectOne(any())).thenReturn(null);

        new CartWritePortImpl(mapper).add("U1", "G1", "S1", 2);

        var row = ArgumentCaptor.forClass(OrdCartItem.class);
        verify(mapper).insert(row.capture());
        assertThat(row.getValue().getCartItemNo()).startsWith(BizKey.CART_ITEM).hasSizeLessThanOrEqualTo(32);
        assertThat(row.getValue().getQty()).isEqualTo(2);
    }
}
