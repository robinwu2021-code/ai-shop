package ai.neargo.shop.product.api.biz;

import org.springframework.web.bind.annotation.RestController;
import org.springframework.context.annotation.Profile;
import ai.neargo.shop.auth.BizPerms;
import org.springframework.security.access.prepost.PreAuthorize;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.product.dto.SpecTemplateVO;
import ai.neargo.shop.product.service.MerchantGoodsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import java.util.List;

/**
 * B 端建品页的规格模板与可选属性：类目装配 / 品类推荐 + 商家常用，存常用规格。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizSpecTemplateController {

    private final ai.neargo.shop.product.service.SpecLibraryService specLibrary;
    private final ai.neargo.shop.product.service.MerchantSpecTemplateService specTemplates;

    public BizSpecTemplateController(ai.neargo.shop.product.service.SpecLibraryService specLibrary,
                                    ai.neargo.shop.product.service.MerchantSpecTemplateService specTemplates) {
        this.specLibrary = specLibrary;
        this.specTemplates = specTemplates;
    }

    /**
     * 规格模板。<b>判 {@code biz:goods} 而不是 {@code biz:stock}</b> ——
     * 它是建品链路的一环，只能改库存的角色（配送员、客服）不该读写它。
     *
     * <p>这两条此前**一个权限注解都没有**，而同一个控制器里其余端点都判了 ——
     * 于是任何持有 B 端会话的子账号都能给这家店建规格模板。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/spec-templates")
    public List<SpecTemplateVO> specTemplates(@RequestParam(required = false) String categoryType,
                                              @RequestParam(required = false) String categoryNo) {
        return specTemplates.specTemplates(BizContext.requireMerchantNo(), categoryType, categoryNo);
    }

    /**
     * 这一类的**商品参数**（产地、保质期、材质…）。
     *
     * <p>与 {@code /biz/spec-templates} 分成两条端点，而不是加个 usage 参数：
     * 它们在界面上是两块、语义也不同（一个分 SKU 一个不分），
     * 合成一条的话端上每次都要先过滤一遍，而漏过滤的后果是
     * 「产地」被当成规格建出来 —— 那正是这一期要消灭的东西。
     */
    /**
     * 能加进这一类的**商品参数**候选（本类目已配 + 平台通用 + 自建）。
     *
     * <p>与 {@code /biz/spec-props} 的差别是视角：那个回答「这一类有哪些参数」，
     * 这个回答「还能加哪些」—— 与销售规格那侧的 spec-templates / spec-dims 同一对关系。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/pickable-props")
    public List<SpecTemplateVO> pickableProps(@RequestParam(required = false) String categoryNo) {
        return specLibrary.pickableProps(BizContext.requireMerchantNo(), categoryNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/spec-props")
    public List<SpecTemplateVO> specProps(@RequestParam(required = false) String categoryNo) {
        return specLibrary.propsForCategory(BizContext.requireMerchantNo(), categoryNo);
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/spec-templates")
    public SpecTemplateVO saveSpecTemplate(@RequestBody SaveTemplateReq req) {
        return specTemplates.saveSpecTemplate(BizContext.requireMerchantNo(), req.name(),
                req.options() == null ? List.of() : req.options().stream()
                        .map(o -> new MerchantGoodsService.SpecOption(o.code(), o.label()))
                        .toList());
    }

    public record SaveTemplateReq(String name, List<OptionReq> options) {
    }

    public record OptionReq(String code, String label) {
    }
}
