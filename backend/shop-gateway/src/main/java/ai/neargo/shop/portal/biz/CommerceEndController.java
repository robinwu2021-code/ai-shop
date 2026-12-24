package ai.neargo.shop.portal.biz;

import ai.neargo.commerce.api.access.*;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.commercebridge.ShopCommerceEndContextAdapter;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@Profile("api")
@ConditionalOnProperty(name = "commerce.enabled", havingValue = "true")
public class CommerceEndController {
    private static final org.slf4j.Logger log =
            org.slf4j.LoggerFactory.getLogger(CommerceEndController.class);
    private final ShopCommerceEndContextAdapter bridge;
    private final EndAccessFacade access;

    CommerceEndController(ShopCommerceEndContextAdapter bridge, EndAccessFacade access) {
        this.bridge = bridge;
        this.access = access;
    }

    public record Enter(String endCode, String clientId) {}

    @PreAuthorize("@perm.canAnyBiz(@commerceRoutePolicy.entryDuties(#body.endCode()))")
    @PostMapping("/biz/stores/{storeNo}/end-sessions")
    public EndContextToken issue(@PathVariable String storeNo, @RequestBody Enter body) {
        try {
            return access.issueEndContext(bridge.command(storeNo, body.endCode(), body.clientId()));
        } catch (AccessDenied denied) {
            // 签发拒绝走全局异常处理，不留日志；与「角色不够」同码，没有这一行就分不出拒在哪
            log.warn("业务端签发拒绝 {} · 门店 {} · {}", body.endCode(), storeNo, denied.status());
            throw denied;
        }
    }

    @PreAuthorize("@perm.canAnyBiz(@commerceRoutePolicy.entryDuties(#endCode))")
    @GetMapping("/biz/stores/{storeNo}/end-access")
    public AccessDecision status(
            @PathVariable String storeNo,
            @RequestParam String endCode,
            @RequestParam String clientId) {
        var decision = access.inspect(bridge.command(storeNo, endCode, clientId));
        if (decision.status() == AccessStatus.ACCOUNT_INVALID
                || decision.status() == AccessStatus.CHECK_UNAVAILABLE)
            throw new AccessDenied(decision);
        return decision;
    }

    @PreAuthorize("@perm.canBiz('" + BizPerms.RECEIVE + "')")
    @GetMapping("/biz/stores/{storeNo}/pos/access")
    public Map<String, String> pos(@PathVariable String storeNo) {
        return Map.of("storeNo", storeNo, "endCode", "APP_POS");
    }
}
