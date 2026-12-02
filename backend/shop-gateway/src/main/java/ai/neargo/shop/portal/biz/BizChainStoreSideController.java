package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.merchant.chain.ChainDispatchService;
import ai.neargo.shop.merchant.chain.ChainDispatchService.DispatchApply;
import ai.neargo.shop.merchant.chain.ChainPeerService;
import ai.neargo.shop.merchant.chain.ChainPeerService.PeerStockQuery;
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
 * 连锁 · 门店侧（n_base 四域 09 §5.2，pocket）：当前门店（{@code X-Store-No}）看所在连锁、同连锁他店，收总部下发并套用。
 *
 * <p>与 {@link BizChainController} 分开：那边是「对当前连锁做管理」，按管理授权判（受托管理员不必是门店成员）；
 * 这里是「门店自己在用」，按门店角色判 —— 门店成员即可看概况，商品权限（{@code biz:goods}）才能看他店库存与套用下发。
 * 门店号只取会话已核过的当前门店，不接受请求里另报一家。
 */
@Profile("api")
@RestController
@Validated
public class BizChainStoreSideController {

    private final ManagementAccess access;
    private final ChainPeerService peers;
    private final ChainDispatchService dispatches;

    public BizChainStoreSideController(ManagementAccess access, ChainPeerService peers, ChainDispatchService dispatches) {
        this.access = access;
        this.peers = peers;
        this.dispatches = dispatches;
    }

    /** 所在连锁（ChainRef）与同连锁他店；不在连锁 → 70120 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store)")
    @GetMapping("/biz/chain/overview")
    public Map<String, Object> overview(@RequestHeader(ChainScopeResolver.STORE_HEADER) String store) {
        return peers.overview(access.actor(), store);
    }

    /** 同连锁他店概况；不在本连锁 → 70126 */
    @PreAuthorize("@perm.memberOfSelectedStore(#store)")
    @GetMapping("/biz/chain/peer")
    public Map<String, Object> peer(@RequestHeader(ChainScopeResolver.STORE_HEADER) String store,
                                    @RequestParam String storeNo) {
        return peers.peer(access.actor(), store, storeNo);
    }

    /** 他店这些 SKU 的可售量（调货前） */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/chain/peer-stock")
    public List<Map<String, Object>> peerStock(@Valid @RequestBody PeerStockQuery q) {
        return peers.peerStock(access.actor(), BizContext.requireStoreNo(), q);
    }

    /** 本店收到的总部下发 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/chain/store-dispatches")
    public List<Map<String, Object>> storeDispatches() {
        return dispatches.storeList(access.actor(), BizContext.requireStoreNo());
    }

    /** 一次下发的明细（首次打开记已读） */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @GetMapping("/biz/chain/store-dispatch")
    public Map<String, Object> storeDispatch(@RequestParam String dispatchNo) {
        return dispatches.storeDetail(access.actor(), BizContext.requireStoreNo(), dispatchNo);
    }

    /** 套用；{@code keep[]} 只在总部允许保留本地价时可填 */
    @PreAuthorize("@perm.canBiz('" + BizPerms.GOODS + "')")
    @PostMapping("/biz/chain/store-dispatches/apply")
    public Map<String, Object> apply(@Valid @RequestBody DispatchApply c, @RequestHeader("Idempotency-Key") String key) {
        return dispatches.apply(access.actor(), BizContext.requireStoreNo(), c, key);
    }
}
