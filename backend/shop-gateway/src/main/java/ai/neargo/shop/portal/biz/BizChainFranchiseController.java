package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchant.chain.ChainFranchiseService;
import ai.neargo.shop.merchant.chain.ChainOperationModels;
import ai.neargo.shop.merchant.chain.ChainOperationModels.FranchiseInvite;
import ai.neargo.shop.merchant.chain.ChainOperationModels.FranchisePatch;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 加盟合约（总部侧，n_base 四域 WP6，09 §5.3）：查 / 改当前连锁里一家店的合约，向别的集团的门店发加盟邀请。
 * 当前连锁由 {@link ChainScopeResolver} 解析；门店号走查询串或请求体。
 */
@Profile("api")
@RestController
@Validated
@PreAuthorize("@managementAccess.authenticated()")
public class BizChainFranchiseController {

    private static final String CHAIN = ChainScopeResolver.CHAIN_HEADER;
    private static final String STORE = ChainScopeResolver.STORE_HEADER;

    private final ManagementAccess access;
    private final ChainScopeResolver resolver;
    private final ChainFranchiseService franchises;

    public BizChainFranchiseController(ManagementAccess access, ChainScopeResolver resolver, ChainFranchiseService franchises) {
        this.access = access;
        this.resolver = resolver;
        this.franchises = franchises;
    }

    private String current(String chain, String store) {
        return resolver.chain(access.actor(), chain, store);
    }

    @GetMapping("/biz/chain/franchise")
    public Map<String, Object> detail(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store,
            @RequestParam @Pattern(regexp = ChainOperationModels.NO) String storeNo) {
        return franchises.detail(access.actor(), current(chain, store), storeNo);
    }

    @PostMapping("/biz/chain/franchise/update")
    public Map<String, Object> update(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store, @RequestBody @Valid FranchisePatch body) {
        return franchises.patch(access.actor(), current(chain, store), body);
    }

    /** @deprecated 用 {@code POST /biz/chain/franchise/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PatchMapping("/biz/chain/franchise")
    public Map<String, Object> patch(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store, @RequestBody @Valid FranchisePatch body) {
        return franchises.patch(access.actor(), current(chain, store), body);
    }

    @PostMapping("/biz/chain/franchise-invitations")
    public Map<String, Object> invite(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store, @RequestBody @Valid FranchiseInvite body,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 64) String key) {
        return franchises.invite(access.actor(), current(chain, store), body, key);
    }
}
