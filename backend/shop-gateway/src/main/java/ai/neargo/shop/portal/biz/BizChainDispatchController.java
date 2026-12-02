package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchant.chain.ChainDispatchService;
import ai.neargo.shop.merchant.chain.ChainDispatchService.DispatchCreate;
import ai.neargo.shop.merchant.chain.ChainDispatchService.DispatchRef;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 连锁 · 总部下发（n_base 四域 09 §5.3，pocket Z08/Z09）。
 *
 * <p>作用域编号不进路径：当前连锁由 {@link ChainScopeResolver} 按 {@code X-Chain-No} → {@code X-Store-No} 所在连锁 → 唯一可管连锁
 * 解析（与 {@link BizChainController} 同一处）；下发号走查询串或请求体。权限按连锁资源 {@code chain.goods.release} 在服务里判，
 * 这里只要求是商户会话 —— 总部的人不一定是哪家门店的成员。
 */
@Profile("api")
@RestController
@Validated
@PreAuthorize("@managementAccess.authenticated()")
public class BizChainDispatchController {

    private static final String CHAIN = ChainScopeResolver.CHAIN_HEADER;
    private static final String STORE = ChainScopeResolver.STORE_HEADER;

    private final ManagementAccess access;
    private final ChainDispatchService dispatches;
    private final ChainScopeResolver resolver;

    public BizChainDispatchController(ManagementAccess access, ChainDispatchService dispatches, ChainScopeResolver resolver) {
        this.access = access;
        this.dispatches = dispatches;
        this.resolver = resolver;
    }

    private String current(String chain, String store) {
        return resolver.chain(access.actor(), chain, store);
    }

    @GetMapping("/biz/chain/dispatches")
    public List<Map<String, Object>> list(@RequestHeader(value = CHAIN, required = false) String chain,
                                          @RequestHeader(value = STORE, required = false) String store) {
        return dispatches.list(access.actor(), current(chain, store));
    }

    /** 新建下发 → {@code dispatchNo}；按分组下发取本连锁这些分组的成员店 */
    @PostMapping("/biz/chain/dispatches")
    public Map<String, Object> create(@RequestHeader(value = CHAIN, required = false) String chain,
                                      @RequestHeader(value = STORE, required = false) String store,
                                      @Valid @RequestBody DispatchCreate c,
                                      @RequestHeader("Idempotency-Key") String key) {
        return dispatches.create(access.actor(), current(chain, store), c, key);
    }

    /** 同一请求体试算每店影响，不落库 */
    @PostMapping("/biz/chain/dispatches/preview")
    public Map<String, Object> preview(@RequestHeader(value = CHAIN, required = false) String chain,
                                       @RequestHeader(value = STORE, required = false) String store,
                                       @Valid @RequestBody DispatchCreate c) {
        return dispatches.preview(access.actor(), current(chain, store), c);
    }

    @GetMapping("/biz/chain/dispatch-progress")
    public Map<String, Object> progress(@RequestHeader(value = CHAIN, required = false) String chain,
                                        @RequestHeader(value = STORE, required = false) String store,
                                        @RequestParam String dispatchNo) {
        return dispatches.progress(access.actor(), current(chain, store), dispatchNo);
    }

    @PostMapping("/biz/chain/dispatches/nudge")
    public Map<String, Object> nudge(@RequestHeader(value = CHAIN, required = false) String chain,
                                     @RequestHeader(value = STORE, required = false) String store,
                                     @Valid @RequestBody DispatchRef c) {
        return dispatches.nudge(access.actor(), current(chain, store), c.dispatchNo());
    }

    @PostMapping("/biz/chain/dispatches/withdraw")
    public Map<String, Object> withdraw(@RequestHeader(value = CHAIN, required = false) String chain,
                                        @RequestHeader(value = STORE, required = false) String store,
                                        @Valid @RequestBody DispatchRef c) {
        return dispatches.withdraw(access.actor(), current(chain, store), c.dispatchNo());
    }
}
