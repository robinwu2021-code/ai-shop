package ai.neargo.shop.product.api.biz;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.auth.BizPerms;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.product.dto.SpecTemplateVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.List;

/**
 * B 端规格维度与取值：类目可用维度、门店在用维度、维度取值，新建自建维度与取值。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizSpecDimController {

    private final ai.neargo.shop.product.service.SpecLibraryService specLibrary;
    private final ai.neargo.shop.product.service.MerchantSpecDimService merchantSpecDims;
    private final ai.neargo.shop.product.service.MerchantSpecValueService merchantSpecValues;

    public BizSpecDimController(ai.neargo.shop.product.service.SpecLibraryService specLibrary,
                               ai.neargo.shop.product.service.MerchantSpecDimService merchantSpecDims,
                               ai.neargo.shop.product.service.MerchantSpecValueService merchantSpecValues) {
        this.specLibrary = specLibrary;
        this.merchantSpecDims = merchantSpecDims;
        this.merchantSpecValues = merchantSpecValues;
    }

    /**
     * 在某个维度下加一个<b>自己的</b>规格值：「我这袋是 750g，平台没这一档」。
     *
     * <p>它挂在<b>平台维度</b>上，所以与平台值天然同轴 —— 于是「谁家 750g 的米更便宜」
     * 这种问题第一次成立。撞上平台已有的那一档时不新建，直接把那一档返回给他。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/spec-values")
    public AddSpecValueResp addSpecValue(@RequestBody AddSpecValueReq req) {
        var v = merchantSpecValues.add(BizContext.requireMerchantNo(), req.dimNo(),
                req.label(), req.numericValue());
        /*
         * **只回端上真用得着的三样。**把 ops 那个胖 VO（scope/entityNo/sort/status/
         * merchantCount…）原样发给商家端，等于让契约去接一堆它永远不读的字段 ——
         * 而契约守卫数的正是这个差集。
         */
        return new AddSpecValueResp(v.valueNo(), v.code(), v.label());
    }

    /**
     * 「加一个规格组」能挑的维度：本类目已配的 → 平台通用 → 这家店自建的。
     *
     * <p>与 {@code /biz/spec-templates} 的差别是范围：那个只给本类目配好的几条
     * （选完类目自动预填用它），这个多给平台通用维度 —— 让商家<b>先看后挑</b>，
     * 而不是像从前那样对着一个空输入框凭记忆敲维度名。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/spec-dims")
    public List<ai.neargo.shop.product.dto.SpecTemplateVO> pickableDims(
            @RequestParam(required = false) String categoryNo) {
        return specLibrary.pickableDims(BizContext.requireMerchantNo(), categoryNo);
    }

    /**
     * 这家店按**货架类目**能用到的规格 —— 「我的规格」那一页的主体。
     *
     * <p>不给平台那 13 个通用维度：一家只卖蔬菜和肉的店看到「尺码」「口径」「时长」
     * 是纯噪音，而噪音会让他觉得这一页与自己无关。按他真正摆出来的类目给，
     * 每一行他都认得。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/store-spec-dims")
    public List<ai.neargo.shop.product.service.SpecLibraryService.StoreCategorySpecVO> dimsByStore(
            @RequestParam(required = false) String storeNo) {
        return specLibrary.dimsByStore(BizContext.requireMerchantNo(),
                storeNo == null || storeNo.isBlank() ? BizContext.current().currentStoreNo() : storeNo);
    }

    /**
     * 某个维度下平台有的全部档位 —— 给「＋」那个弹框做候选。
     *
     * <p>类目通常只裁了其中几档，而商家要加的往往正是没裁进来的那一档。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/spec-dims/{dimNo}/values")
    public List<ai.neargo.shop.product.dto.SpecTemplateVO.Option> valuesOfDim(
            @PathVariable String dimNo) {
        return specLibrary.valuesOfDim(BizContext.requireMerchantNo(), dimNo);
    }

    /**
     * 自建一个规格维度（平台没有的，如「辣度」）。
     *
     * <p><b>只在这家店可见，不参与跨店聚合</b> —— 端上要把这句话说给商家听。
     * 与平台维度重名时直接返回平台那个：他要的是「按这个维度分规格」，
     * 而不是拥有一个自己的颜色维度 —— 后者只会让他的货从聚合里掉出去。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/spec-dims")
    public ai.neargo.shop.product.dto.SpecTemplateVO addSpecDim(@RequestBody AddSpecDimReq req) {
        var d = merchantSpecDims.add(BizContext.requireMerchantNo(),
                req.name(), req.labels(), req.usageType());
        /*
         * 回**规格模板**的形状而不是规格库的胖 VO：端上拿到它就往规格组里塞，
         * 与「套用模板」走的是同一段代码 —— 两种形状会让那段代码分叉。
         */
        return new ai.neargo.shop.product.dto.SpecTemplateVO(d.dimNo(),
                ai.neargo.shop.product.entity.PrdSpecDim.MERCHANT, null, null, d.name(),
                d.values().stream()
                        .map(v -> new ai.neargo.shop.product.dto.SpecTemplateVO.Option(v.code(), v.label()))
                        .toList(),
                // 自建维度不是主维度：主维度是类目绑定上的判据，商家自建的没有绑定
                BizContext.requireMerchantNo(), false,
                // 自建维度走枚举 chip（端上照旧选值）—— TEXT 是平台合规维度的专属性质
                ai.neargo.shop.product.entity.PrdSpecDim.ENUM);
    }

    /** @param code 平台值有码，自有值暂时没有（提升为平台值时才发） */
    public record AddSpecValueResp(String valueNo, String code, String label) {
    }

    public record AddSpecValueReq(String dimNo, String label, java.math.BigDecimal numericValue) {
    }

    /** @param labels 首批取值，可为空 —— 建完维度再一个个加也行 */
    /**
     * @param usageType {@code SALE}（默认，销售规格）/ {@code PROP}（商品参数）。
     *                  不传按 SALE —— 老客户端建的一直是销售规格，行为不变。
     */
    public record AddSpecDimReq(String name, List<String> labels, String usageType) {
    }
}
