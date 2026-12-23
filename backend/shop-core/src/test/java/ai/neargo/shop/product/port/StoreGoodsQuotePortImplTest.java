package ai.neargo.shop.product.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.StoreGoodsQuotePort.Quote;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 本店在售实物的门店价：不在售、不是本店的当作没有，服务与虚拟商品说明白卖不了。 */
class StoreGoodsQuotePortImplTest {
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final SaleRestrictionPort restrictions = mock(SaleRestrictionPort.class);
    private final StoreGoodsQuotePortImpl port = new StoreGoodsQuotePortImpl(goods, restrictions);

    @Test
    void quotesPhysicalGoodsOnSaleInThisStoreOnly() {
        given(GoodsTypes.NORMAL, "E1", "S1", true);
        assertThat(port.get("E1", "S1", "SKU")).isEqualTo(new Quote("SKU", "G", "修護霜", 30000, false));
        for (String type : List.of(GoodsTypes.SERVICE, GoodsTypes.VIRTUAL)) {
            given(type, "E1", "S1", true);
            refused(ErrorCode.GOODS_KIND_NOT_SELLABLE);
        }
        given(GoodsTypes.NORMAL, "E1", "S1", false);
        refused(ErrorCode.NOT_FOUND);
        given(GoodsTypes.NORMAL, "E2", "S1", true);
        refused(ErrorCode.NOT_FOUND);
        given(GoodsTypes.NORMAL, "E1", "S2", true);
        refused(ErrorCode.NOT_FOUND);
        when(goods.bookingSnapshot("E1", "S1", "SKU")).thenReturn(null);
        refused(ErrorCode.NOT_FOUND);
    }

    /** 停售只告知、照样给价：已经建好的单要靠它按原价认回来；只设了限量的不算停售 */
    @Test
    void pausedGoodsStillHaveAPrice() {
        given(GoodsTypes.NORMAL, "E1", "S1", true);
        when(restrictions.states("S1", List.of("SKU"))).thenReturn(Map.of("SKU", new SaleRestrictionPort.State(true, null, null)));
        assertThat(port.get("E1", "S1", "SKU")).isEqualTo(new Quote("SKU", "G", "修護霜", 30000, true));
        when(restrictions.states("S1", List.of("SKU"))).thenReturn(Map.of("SKU", new SaleRestrictionPort.State(false, null, 0)));
        assertThat(port.get("E1", "S1", "SKU").salePaused()).isFalse();
    }

    private void given(String type, String entity, String store, boolean onSale) {
        when(goods.bookingSnapshot("E1", "S1", "SKU")).thenReturn(new SkuSnapshot("SKU", "G", entity, "修護霜", null,
                null, type, null, 30000, 10, onSale, List.of(), null, null, null, null, null, store));
    }

    private void refused(ErrorCode code) {
        assertThatThrownBy(() -> port.get("E1", "S1", "SKU")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}
