package ai.neargo.shop.product.api.biz;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.auth.BizPerms;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.product.dto.GoodsVO;
import ai.neargo.shop.product.service.MerchantGoodsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import java.util.List;

/**
 * B 端商品读取：类目树、商品列表与详情、草稿、标准商品。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizGoodsQueryController {

    private final ai.neargo.shop.product.service.MerchantGoodsQueryService goodsQuery;
    private final ai.neargo.shop.product.service.MerchantGoodsListService goodsList;
    private final ai.neargo.shop.product.service.CategoryTreeService categoryTrees;
    private final ai.neargo.shop.product.service.StandardGoodsService spuStdService;

    public BizGoodsQueryController(ai.neargo.shop.product.service.MerchantGoodsQueryService goodsQuery,
                                  ai.neargo.shop.product.service.MerchantGoodsListService goodsList,
                                  ai.neargo.shop.product.service.CategoryTreeService categoryTrees,
                                  ai.neargo.shop.product.service.StandardGoodsService spuStdService) {
        this.goodsQuery = goodsQuery;
        this.goodsList = goodsList;
        this.categoryTrees = categoryTrees;
        this.spuStdService = spuStdService;
    }

    public record RegisterSku(String skuNo, List<String> optionValues, String barcode, long price, int stock) {}

    public record RegisterProduct(String goodsNo, String title, String cover, List<RegisterSku> skus) {
        static RegisterProduct from(GoodsVO item) {
            List<RegisterSku> skus = item.skus() == null ? List.of() : item.skus().stream()
                    .map(s -> new RegisterSku(s.skuNo(), s.optionValues(), s.barcode(),
                            s.storePrice() == null ? s.price() : s.storePrice(), s.stock()))
                    .toList();
            return new RegisterProduct(item.goodsNo(), item.title(), item.cover(), skus);
        }
    }

    @PreAuthorize("@perm.memberOfSelectedStore(#store) and @apiActionGuard.check()")
    @GetMapping("/biz/register/products")
    public PageData<RegisterProduct> registerProducts(@RequestHeader("X-Store-No") String store,
            @RequestParam(defaultValue = "1") long page, @RequestParam(defaultValue = "50") long size) {
        var result = goodsList.list(BizContext.requireMerchantNo(), null, null, "ON_SALE",
                store, Math.max(1, page), Math.max(1, Math.min(size, 50)));
        return PageData.of(result.records().stream().map(RegisterProduct::from).toList(),
                result.total(), result.page(), result.size());
    }

    /**
     * 类目树 —— 商家编辑商品时选类目用。
     *
     * <p>与 C 端的 {@code GET /mp/category/tree} 是**同一份数据的两个入口**，
     * 而不是让 B 端去调 {@code /mp/**}：端上有前缀守卫（C 端只调 /mp、B 端只调 /biz），
     * 它挡的正是「两个端混用同一条路径」——那样将来给 C 端加个社区过滤，
     * 会连带改掉商家的类目选择器，而没有任何测试会发现。
     */
    @GetMapping("/biz/category/tree")
    public List<ai.neargo.shop.product.dto.CategoryVO> categoryTree() {
        return categoryTrees.tree();
    }

    /**
     * 我的商品列表。
     *
     * @param status ON_SALE / OFF_SALE / AUDITING / REJECTED；空表示全部。
     *               <b>包含下架与被驳回的</b> —— 看不到被驳回的商品，店主就不知道要改什么
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/goods")
    public PageData<GoodsVO> list(@RequestParam(required = false) String status,
                                  @RequestParam(required = false) String keyword,
                                  @RequestParam(required = false) String categoryNo,
                                  @RequestParam(defaultValue = "1") long page,
                                  @RequestParam(defaultValue = "20") long size) {
        /*
         * `keyword` 此前**写死传 null** —— service 一直支持按标题模糊搜（见接口注释），
         * 只有这个端点没往下传，于是 B 端商品页没有搜索。
         * 商品少的时候看不出来；实测 194 条的账号，找一个商品要滚三十屏。
         */
        /*
         * `categoryNo` 此前也**写死传 null**（与 keyword 是同一种遗漏，那个已经修过）。
         * 类目变必填之后按类目找货是商家的主路径 —— 一个卖 200 件货的店，
         * 没有类目筛就只能靠滚动。
         */
        /*
         * 带上当前门店：多门店商家的上下架落在门店行上，而列表此前只回显主体级 onSale ——
         * A 店店长点完「下架」，B 店还在卖、主体 on_sale 仍是 true，
         * 刷新后那件货还写着「在售」，他会以为没点上然后再点一次。
         */
        return goodsList.list(BizContext.requireMerchantNo(), categoryNo, keyword, status,
                BizContext.current().currentStoreNo(), page, Math.min(size, 50));
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.STOCK + "')")
    @GetMapping("/biz/goods/{goodsNo}")
    public GoodsVO detail(@PathVariable String goodsNo) {
        return goodsQuery.detail(BizContext.requireMerchantNo(), goodsNo, BizContext.current().currentStoreNo());
    }

    /**
     * 读草稿（双版本，编辑页回填用）。返回的就是保存时收进来的那份提交体镜像
     * （{@code SaveCommand}），端上直接回填表单。<b>无草稿返回 {@code null}</b>
     * （信封里 data 为 null）—— 对编辑页那是常态，读线上即可，不是错误。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/goods/{goodsNo}/draft")
    public MerchantGoodsService.SaveCommand draft(@PathVariable String goodsNo) {
        return goodsQuery.draft(BizContext.requireMerchantNo(), goodsNo);
    }

    /**
     * 标准品搜索 —— 建品页「从标准品开始」用（TDD-标准品库）。
     *
     * <p>按标题/别名模糊匹配或完整条码精确匹配，只返回启用中的。<b>搜不到不是错误</b>：
     * 标准库对「张姐家的酱菜」永远无效，而那类货正是这个平台的一部分主力 ——
     * 端上必须让「搜不到 → 直接自建」这条路一样顺，不能因为多了标准品，
     * 自建品反而变成一个要先失败一次才能走到的分支。
     *
     * <p>判 {@code biz:goods}：它是建品链路的一环，只能改库存的角色用不上。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/spu-std")
    public List<ai.neargo.shop.product.dto.SpuStdVO> spuStd(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String categoryNo,
            @RequestParam(defaultValue = "20") int limit) {
        return spuStdService.search(keyword, categoryNo, limit);
    }
}
