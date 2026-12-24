package ai.neargo.shop.product.service;

import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.spi.product.CategoryUsagePort;
import ai.neargo.shop.spi.user.StoreCategoryPort;
import ai.neargo.shop.spi.user.StoreCategoryPort.Shelf;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** 收银商品在本店的分类：名字和顺序跟本店货架走（TDD-收银读端补字段与小修 §2.12） */
@Component
public class RegisterShelves {

    private final StoreCategoryPort stores;
    private final CategoryUsagePort categories;

    public RegisterShelves(StoreCategoryPort stores, CategoryUsagePort categories) {
        this.stores = stores;
        this.categories = categories;
    }

    /** @return 类目号 → 这一页商品用到的货架，名字已经补好；不在本店货架上的类目不在里面 */
    public Map<String, Shelf> of(String storeNo, List<GoodsVO> goods) {
        var used = goods.stream().map(GoodsVO::categoryNo).collect(Collectors.toSet());
        if (used.isEmpty()) {
            return Map.of();
        }
        return stores.shelvesOf(storeNo).stream().filter(shelf -> used.contains(shelf.categoryNo()))
                .collect(Collectors.toMap(Shelf::categoryNo, this::named));
    }

    /** 店主没改名的用平台类目名 */
    private Shelf named(Shelf shelf) {
        return shelf.displayName() != null && !shelf.displayName().isBlank() ? shelf
                : new Shelf(shelf.categoryNo(), categories.nameOf(shelf.categoryNo()), shelf.sort());
    }
}
