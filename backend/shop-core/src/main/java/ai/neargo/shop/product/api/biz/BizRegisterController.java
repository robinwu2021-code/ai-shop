package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.PageBounds;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.policy.GoodsViewStatuses;
import ai.neargo.shop.product.service.MerchantGoodsListService;
import ai.neargo.shop.product.service.RegisterShelves;
import ai.neargo.shop.product.service.SkuIdentityService.BarcodeVO;
import ai.neargo.shop.product.service.SkuListPrices;
import ai.neargo.shop.spi.user.StoreCategoryPort.Shelf;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 门店收银台仅提供当前门店在售商品的销售字段。 */
@Profile("api")
@RestController
public class BizRegisterController {
    private final MerchantGoodsListService goodsList;
    private final SkuListPrices listPrices;
    private final RegisterShelves shelves;

    public BizRegisterController(MerchantGoodsListService goodsList, SkuListPrices listPrices,
                                 RegisterShelves shelves) {
        this.goodsList = goodsList;
        this.listPrices = listPrices;
        this.shelves = shelves;
    }

    /**
     * @param price         一个 {@code saleUnit} 的价
     * @param salePaused    本店临时停售中，商品仍在架
     * @param saleLimitLeft 本店今天的限量还剩几件，没设限量为空
     * @param saleUnit      计价单位，如 件、斤
     * @param barcodes      全部在用的条码与包装数量，主码在前；{@code barcode} 仍是主码
     * @param merchantSkuCode 商家自有货号，没填过为空
     */
    public record RegisterSku(String skuNo, List<String> optionValues, String barcode, long price, int stock,
                              boolean salePaused, Integer saleLimitLeft, String saleUnit, List<BarcodeVO> barcodes,
                              String merchantSkuCode) {}

    /**
     * @param type    商品类型：实物、服务等，收银端据此分开实物与服务项目
     * @param weighed 是否称重商品；空 = 没填过，按计件处理
     * @param categoryName 本店货架上的分类名；不在本店货架上为空
     * @param categorySort 店主排的分类顺序，小的在前；不在本店货架上为空
     */
    public record RegisterProduct(String goodsNo, String title, String cover, List<RegisterSku> skus, String type,
                                  Boolean weighed, String categoryNo, String categoryName, Integer categorySort) {
        /**
         * @param catalogPrices 本店此刻的目录内售价，SKU 号 → 价
         * @param shelves       本店货架，类目号 → 名字与顺序
         */
        static RegisterProduct from(GoodsVO item, Map<String, Long> catalogPrices, Map<String, Shelf> shelves) {
            List<RegisterSku> skus = item.skus() == null ? List.of() : item.skus().stream()
                    .map(s -> new RegisterSku(s.skuNo(), s.optionValues(), s.barcode(),
                            SkuListPrices.pick(catalogPrices.get(s.skuNo()), s.storePrice(), s.price()).orZero(), s.stock(),
                            Boolean.TRUE.equals(s.salePaused()), s.saleLimitLeft(), s.saleUnit(), s.barcodes(),
                            s.merchantSkuCode()))
                    .toList();
            Shelf shelf = item.categoryNo() == null ? null : shelves.get(item.categoryNo());
            return new RegisterProduct(item.goodsNo(), item.title(), item.cover(), skus, item.type(),
                    item.weighed(), item.categoryNo(), shelf == null ? null : shelf.displayName(),
                    shelf == null ? null : shelf.sort());
        }
    }

    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()")
    @GetMapping("/biz/register/products")
    public PageData<RegisterProduct> registerProducts(@RequestHeader("X-Store-No") String store,
            @RequestParam(defaultValue = "1") long page, @RequestParam(defaultValue = "50") long size) {
        var result = goodsList.list(BizContext.requireMerchantNo(), null, null, GoodsViewStatuses.ON_SALE,
                store, PageBounds.page(page), PageBounds.size(size, 50));
        var catalogPrices = listPrices.catalogPrices(store, result.records().stream().filter(g -> g.skus() != null)
                .flatMap(g -> g.skus().stream()).map(GoodsVO.SkuVO::skuNo).toList());
        var shelf = shelves.of(store, result.records());
        return PageData.of(result.records().stream().map(g -> RegisterProduct.from(g, catalogPrices, shelf)).toList(),
                result.total(), result.page(), result.size());
    }
}
