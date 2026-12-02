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
import java.util.List;

/**
 * B 端商家自建规格的管理（列表、改名、停用）与类目规格覆盖。
 *
 * <p>作用域全部来自 {@link BizContext#requireMerchantNo()} —— <b>路径与入参里
 * 一律不接受 merchantNo</b>。接受了就等于把「我是谁」交给调用方声明，
 * 而那正是越权访问的入口。（由原 {@code BizGoodsController} 按资源拆出，路径与权限不变。）
 */
@Profile("api")
@RestController
public class BizMySpecDimController {

    private final ai.neargo.shop.product.service.SpecLibraryService specLibrary;
    private final ai.neargo.shop.product.service.MerchantSpecDimService merchantSpecDims;

    public BizMySpecDimController(ai.neargo.shop.product.service.SpecLibraryService specLibrary,
                                 ai.neargo.shop.product.service.MerchantSpecDimService merchantSpecDims) {
        this.specLibrary = specLibrary;
        this.merchantSpecDims = merchantSpecDims;
    }

    /**
     * 「我的规格」：这家店自己建的维度 + 用量 + 配额。
     *
     * <p>此前商家<b>只能建、不能管</b> —— 建品页里输一个名字就落进规格库，
     * 之后没有任何地方看得到它。建错了（打错字、想换个叫法）只能一直留着，
     * 还占着配额，而配额用完那句报错也说不清是被什么占了。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/my-spec-dims")
    public List<ai.neargo.shop.product.service.SpecLibraryService.MerchantDimVO> myDims() {
        return merchantSpecDims.myDims(BizContext.requireMerchantNo());
    }

    /**
     * 保存本店对某个类目规格的覆盖：**用哪几个、什么顺序、叫什么**。
     *
     * <p>改名只改展示（dimNo 不变），所以跨店比价照常成立。
     * 传空数组 = 清掉覆盖、完全跟平台走。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/spec-override/{categoryNo}")
    public List<ai.neargo.shop.product.dto.SpecTemplateVO> saveOverrides(
            @PathVariable String categoryNo, @RequestBody SpecOverrideReq req) {
        String merchantNo = BizContext.requireMerchantNo();
        specLibrary.saveOverrides(merchantNo, categoryNo,
                req.dims() == null ? List.of() : req.dims().stream()
                        .map(d -> new ai.neargo.shop.product.service.SpecLibraryService.OverrideCommand(
                                d.dimNo(), !Boolean.FALSE.equals(d.enabled()), d.label(),
                                d.values() == null ? List.of() : d.values().stream()
                                        .map(v -> new ai.neargo.shop.product.service.SpecLibraryService
                                                .ValueOverrideCommand(v.code(),
                                                !Boolean.FALSE.equals(v.enabled())))
                                        .toList()))
                        .toList());
        // 回最新的合并结果：端上照它重渲染，省一次往返，也免得两边各算一遍合并规则
        return specLibrary.templatesForCategory(merchantNo, categoryNo);
    }

    public record SpecOverrideReq(List<DimOverrideReq> dims) {
    }

    public record DimOverrideReq(String dimNo, Boolean enabled, String label,
                                 List<ValueOverrideReq> values) {
    }

    public record ValueOverrideReq(String code, Boolean enabled) {
    }

    /** 改名。**不影响已建商品** —— 商品存的是规格快照 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/my-spec-dims/{dimNo}/rename")
    public ai.neargo.shop.product.service.SpecLibraryService.SpecDimVO renameMyDim(
            @PathVariable String dimNo, @RequestBody RenameDimReq req) {
        return merchantSpecDims.rename(BizContext.requireMerchantNo(), dimNo, req.name());
    }

    /**
     * 停用 / 启用。**停用不是删除** —— 历史商品的规格组要靠它解释自己是什么，
     * 真删之后那些规格就成了没有出处的字符串。停用后只是建品时挑不到。
     */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/my-spec-dims/{dimNo}/archive")
    public ai.neargo.shop.product.service.SpecLibraryService.SpecDimVO archiveMyDim(
            @PathVariable String dimNo, @RequestBody @jakarta.validation.Valid ArchiveDimReq req) {
        return merchantSpecDims.archive(BizContext.requireMerchantNo(), dimNo, req.archived());
    }

    public record RenameDimReq(String name) {
    }

    public record ArchiveDimReq(@jakarta.validation.constraints.NotNull Boolean archived) {
    }
}
