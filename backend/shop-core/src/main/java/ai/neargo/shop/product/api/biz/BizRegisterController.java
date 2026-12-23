package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.policy.GoodsViewStatuses;
import ai.neargo.shop.product.service.MerchantGoodsListService;
import ai.neargo.shop.product.service.SkuListPrices;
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

    public BizRegisterController(MerchantGoodsListService goodsList, SkuListPrices listPrices) {
        this.goodsList = goodsList;
        this.listPrices = listPrices;
    }

    public record RegisterSku(String skuNo, List<String> optionValues, String barcode, long price, int stock) {}

    /** @param type 商品类型：实物、服务等，收银端据此分开实物与服务项目 */
    public record RegisterProduct(String goodsNo, String title, String cover, List<RegisterSku> skus, String type) {
        /** @param catalogPrices 本店此刻的目录内售价，SKU 号 → 价 */
        static RegisterProduct from(GoodsVO item, Map<String, Long> catalogPrices) {
            List<RegisterSku> skus = item.skus() == null ? List.of() : item.skus().stream()
                    .map(s -> new RegisterSku(s.skuNo(), s.optionValues(), s.barcode(),
                            SkuListPrices.pick(catalogPrices.get(s.skuNo()), s.storePrice(), s.price()).orZero(), s.stock()))
                    .toList();
            return new RegisterProduct(item.goodsNo(), item.title(), item.cover(), skus, item.type());
        }
    }

    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()")
    @GetMapping("/biz/register/products")
    public PageData<RegisterProduct> registerProducts(@RequestHeader("X-Store-No") String store,
            @RequestParam(defaultValue = "1") long page, @RequestParam(defaultValue = "50") long size) {
        var result = goodsList.list(BizContext.requireMerchantNo(), null, null, GoodsViewStatuses.ON_SALE,
                store, Math.max(1, page), Math.max(1, Math.min(size, 50)));
        var catalogPrices = listPrices.catalogPrices(store, result.records().stream().filter(g -> g.skus() != null)
                .flatMap(g -> g.skus().stream()).map(GoodsVO.SkuVO::skuNo).toList());
        return PageData.of(result.records().stream().map(g -> RegisterProduct.from(g, catalogPrices)).toList(),
                result.total(), result.page(), result.size());
    }
}
