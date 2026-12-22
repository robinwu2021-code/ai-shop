package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchant.chain.ChainHqRoleService;
import ai.neargo.shop.merchant.chain.ChainOperationModels.StoreGroupItem;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchant.chain.StoreGroupService;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 连锁门店分组与总部角色（n_base 四域 WP6，09 §5.3）。当前连锁由 {@link ChainScopeResolver} 按
 * {@code X-Chain-No} → {@code X-Store-No} 所在连锁 → 唯一可管连锁 解析；路径里不放编号。
 */
@Profile("api")
@RestController
@Validated
@PreAuthorize("@managementAccess.authenticated()")
public class BizChainStoreGroupController {

    private static final String CHAIN = ChainScopeResolver.CHAIN_HEADER;
    private static final String STORE = ChainScopeResolver.STORE_HEADER;

    private final ManagementAccess access;
    private final ChainScopeResolver resolver;
    private final StoreGroupService groups;
    private final ChainHqRoleService roles;

    public BizChainStoreGroupController(ManagementAccess access, ChainScopeResolver resolver, StoreGroupService groups,
            ChainHqRoleService roles) {
        this.access = access;
        this.resolver = resolver;
        this.groups = groups;
        this.roles = roles;
    }

    private String current(String chain, String store) {
        return resolver.chain(access.actor(), chain, store);
    }

    @GetMapping("/biz/chain/store-groups")
    public List<Map<String, Object>> list(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store) {
        return groups.list(access.actor(), current(chain, store));
    }

    /** 整组覆盖：不在列表里的分组删除 */
    @PostMapping("/biz/chain/store-groups/update")
    public List<Map<String, Object>> update(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store,
            @RequestBody @NotNull @Size(max = 200) List<@NotNull @Valid StoreGroupItem> body,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 64) String key) {
        return groups.replace(access.actor(), current(chain, store), body, key);
    }

    /** @deprecated 用 {@code POST /biz/chain/store-groups/update}（TDD-零售接口方法合规） */
    @Deprecated
    @PutMapping("/biz/chain/store-groups")
    public List<Map<String, Object>> replace(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store,
            @RequestBody @NotNull @Size(max = 200) List<@NotNull @Valid StoreGroupItem> body,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 64) String key) {
        return groups.replace(access.actor(), current(chain, store), body, key);
    }

    @GetMapping("/biz/chain/hq-roles")
    public List<Map<String, Object>> hqRoles(@RequestHeader(value = CHAIN, required = false) String chain,
            @RequestHeader(value = STORE, required = false) String store) {
        return roles.list(access.actor(), current(chain, store));
    }
}
