package ai.neargo.shop.merchant.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.merchant.service.impl.StoreShelves;
import ai.neargo.shop.store.entity.PrdStoreCategory;
import ai.neargo.shop.store.mapper.CatalogMappers.StoreCategoryMapper;
import ai.neargo.shop.spi.user.StoreCategoryPort;
import org.springframework.stereotype.Component;

import java.util.List;

/** {@link StoreCategoryPort} 实现。 */
@Component
public class StoreCategoryPortImpl implements StoreCategoryPort {

    private final StoreCategoryMapper mapper;

    public StoreCategoryPortImpl(StoreCategoryMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public List<String> categoryNosOf(String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            return List.of();
        }
        /*
         * 豁免数据域：调用方是 B 端会话（维度 SELF），而这张表按 MERCHANT/entity_no 登记 ——
         * 接上就是 1=0，商家自己的货架当场全空。归属校验由调用链上游的
         * BizContext.requireMerchantNo() + storeNos 完成，不靠这一句。
         */
        return DataScopeContext.executeWithoutScope(() -> mapper.selectList(
                        StoreShelves.of(storeNo)
                                .eq(PrdStoreCategory::getEnabled, 1)
                                .orderByAsc(PrdStoreCategory::getSortNo)))
                .stream().map(PrdStoreCategory::getPlatformCategoryNo).toList();
    }

    @Override
    public List<Shelf> shelvesOf(String storeNo) {
        if (storeNo == null || storeNo.isBlank()) {
            return List.of();
        }
        /*
         * 同样豁免数据域，理由与 categoryNosOf 一样 —— 但这一条的调用方是**买家侧**
         * （门店主页，游客也能进）：那时根本没有商家会话，接上数据域就是 1=0，
         * 店铺页的类目行会永远为空，而页面照常渲染，没有任何报错。
         */
        return DataScopeContext.executeWithoutScope(() -> mapper.selectList(
                        StoreShelves.of(storeNo)
                                .eq(PrdStoreCategory::getEnabled, 1)
                                .orderByAsc(PrdStoreCategory::getSortNo)))
                .stream()
                .map(r -> new Shelf(r.getPlatformCategoryNo(), r.getName(),
                        r.getSortNo() == null ? 999 : r.getSortNo()))
                .toList();
    }
}
