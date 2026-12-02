package ai.neargo.shop.portal.biz;

import ai.neargo.shop.merchant.chain.ChainFranchiseService;
import ai.neargo.shop.merchant.chain.ChainOperationModels.InvitationDecision;
import ai.neargo.shop.merchant.chain.ChainScopeResolver;
import ai.neargo.shop.merchantbridge.ManagementAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 入连锁邀请（门店侧，n_base 四域 WP6，09 §5.3）：加盟主对当前门店（{@code X-Store-No}）收到的邀请接受或拒绝。
 * 只有门店所在集团的所有人能做；接受 = 跨集团授权 + 连锁成员 + 合约生效同单。
 */
@Profile("api")
@RestController
@Validated
@PreAuthorize("@managementAccess.authenticated()")
public class BizStoreChainInvitationController {

    private static final String STORE = ChainScopeResolver.STORE_HEADER;

    private final ManagementAccess access;
    private final ChainFranchiseService franchises;

    public BizStoreChainInvitationController(ManagementAccess access, ChainFranchiseService franchises) {
        this.access = access;
        this.franchises = franchises;
    }

    @PostMapping("/biz/store/chain-invitations/accept")
    public Map<String, Object> accept(@RequestHeader(STORE) String store, @RequestBody @Valid InvitationDecision body,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 64) String key) {
        return franchises.accept(access.actor(), store, body.franchiseNo(), key);
    }

    @PostMapping("/biz/store/chain-invitations/decline")
    public Map<String, Object> decline(@RequestHeader(STORE) String store, @RequestBody @Valid InvitationDecision body,
            @RequestHeader("Idempotency-Key") @Size(min = 1, max = 64) String key) {
        return franchises.decline(access.actor(), store, body.franchiseNo(), key);
    }
}
