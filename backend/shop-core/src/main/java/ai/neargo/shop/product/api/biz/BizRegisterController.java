package ai.neargo.shop.product.api.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.policy.GoodsViewStatuses;
import ai.neargo.shop.product.service.MerchantGoodsListService;
import java.util.List;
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

    public BizRegisterController(MerchantGoodsListService goodsList) {
        this.goodsList = goodsList;
    }

    public record RegisterSku(String skuNo, List<String> optionValues, String barcode, long price, int stock) {}

    /** @param type 商品类型：实物、服务等，收银端据此分开实物与服务项目 */
    public record RegisterProduct(String goodsNo, String title, String cover, List<RegisterSku> skus, String type) {
        static RegisterProduct from(GoodsVO item) {
            List<RegisterSku> skus = item.skus() == null ? List.of() : item.skus().stream()
                    .map(s -> new RegisterSku(s.skuNo(), s.optionValues(), s.barcode(),
                            s.storePrice() == null ? s.price() : s.storePrice(), s.stock()))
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
        return PageData.of(result.records().stream().map(RegisterProduct::from).toList(),
                result.total(), result.page(), result.size());
    }
}
