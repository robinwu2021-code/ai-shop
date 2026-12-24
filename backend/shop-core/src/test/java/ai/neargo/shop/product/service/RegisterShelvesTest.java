package ai.neargo.shop.product.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.spi.product.CategoryUsagePort;
import ai.neargo.shop.spi.user.StoreCategoryPort;
import ai.neargo.shop.spi.user.StoreCategoryPort.Shelf;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 收银商品在本店叫什么分类、排第几（TDD-收银读端补字段与小修 §2.12，D37） */
class RegisterShelvesTest {

    private final StoreCategoryPort stores = mock(StoreCategoryPort.class);
    private final CategoryUsagePort categories = mock(CategoryUsagePort.class);
    private final RegisterShelves shelves = new RegisterShelves(stores, categories);

    /** 改过名用店主的，没改用平台的；不在货架上的没有；货架上这一页没有商品的不去问 */
    @Test
    void namesComeFromTheStoreShelfFirst() {
        when(stores.shelvesOf("S1")).thenReturn(List.of(new Shelf("VEG", "本地时鲜", 1), new Shelf("DRINK", null, 2),
                new Shelf("SNACK", " ", 3), new Shelf("TOY", null, 4)));
        when(categories.nameOf("DRINK")).thenReturn("饮料");
        when(categories.nameOf("SNACK")).thenReturn("零食");

        assertThat(shelves.of("S1", List.of(goods("VEG"), goods("DRINK"), goods("DRINK"), goods("SNACK"),
                goods("BOOK"), goods(null)))).isEqualTo(Map.of(
                "VEG", new Shelf("VEG", "本地时鲜", 1),
                "DRINK", new Shelf("DRINK", "饮料", 2),
                "SNACK", new Shelf("SNACK", "零食", 3)));

        verify(categories).nameOf("DRINK");
        verify(categories).nameOf("SNACK");
        verifyNoMoreInteractions(categories);
    }

    @Test
    void anEmptyPageAsksNothing() {
        assertThat(shelves.of("S1", List.of())).isEmpty();
        verifyNoInteractions(stores, categories);
    }

    private static GoodsVO goods(String categoryNo) {
        var goods = mock(GoodsVO.class);
        when(goods.categoryNo()).thenReturn(categoryNo);
        return goods;
    }
}
