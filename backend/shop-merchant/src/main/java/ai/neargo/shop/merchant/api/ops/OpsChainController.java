package ai.neargo.shop.merchant.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.merchant.chain.OpsChainQueryService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台端 · 连锁与品牌（n_base 四域 WP7，09 §7，AC14）。只读：连锁的建立、改主体、成员进出都是商家集团自己的事。
 *
 * <p>路径不带编号（09 §0.6）：单个连锁的编号走查询串。替代原 {@code /ops/customers/chains}（按品牌列门店，
 * 品牌与连锁拆开后读不出连锁主体与直营 / 加盟）。
 */
@Profile("ops")
@RestController
@Validated
public class OpsChainController {

    private final OpsChainQueryService chains;

    public OpsChainController(OpsChainQueryService chains) {
        this.chains = chains;
    }

    @GetMapping("/ops/chains")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public PageData<OpsChainQueryService.ChainRow> chains(
            @RequestParam(required = false) @Size(max = 64) String keyword,
            @RequestParam(required = false) @Size(max = 64) String managementNo,
            @RequestParam(required = false) @Size(max = 64) String brandNo,
            @RequestParam(required = false) @Pattern(regexp = "ACTIVE|INACTIVE") String status,
            @RequestParam(defaultValue = "1") @Min(1) long page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return chains.chains(keyword, managementNo, brandNo, status, page, size);
    }

    @GetMapping("/ops/chain")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public OpsChainQueryService.ChainDetail chain(@RequestParam @NotBlank @Size(max = 64) String chainNo) {
        return chains.chain(chainNo);
    }

    @GetMapping("/ops/chain/stores")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public List<OpsChainQueryService.ChainMember> stores(@RequestParam @NotBlank @Size(max = 64) String chainNo) {
        return chains.stores(chainNo);
    }

    @GetMapping("/ops/brands")
    @PreAuthorize("@perm.can('" + Perms.MERCHANT_READ + "')")
    public PageData<OpsChainQueryService.BrandRow> brands(
            @RequestParam(required = false) @Size(max = 64) String keyword,
            @RequestParam(required = false) @Size(max = 64) String managementNo,
            @RequestParam(defaultValue = "1") @Min(1) long page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) long size) {
        return chains.brands(keyword, managementNo, page, size);
    }
}
