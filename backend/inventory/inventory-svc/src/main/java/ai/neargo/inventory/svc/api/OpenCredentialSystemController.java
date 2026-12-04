package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.api.InventoryError;
import ai.neargo.inventory.api.InventoryException;
import ai.neargo.inventory.domain.entity.InvOwner;
import ai.neargo.inventory.domain.service.OpenApiCredentialService;
import ai.neargo.inventory.domain.service.ServicePlatformService;
import ai.neargo.inventory.domain.support.InvEnums;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.Set;

/**
 * 开放接口凭证的系统级动作（TDD-进销存独立服务与多业态 §2.31 AC-31.3 / AC-31.4）。
 *
 * <p>开放接口仍由宿主对外（服务不对外）：宿主收到第三方的 AppKey / Secret 后到这里校验，换回这把钥匙属于本系统的哪本账，
 * 再按账本转发 {@code /console/platform}。凭证在请求体里、不进路径与查询串；本服务不记请求体。
 * 只认系统凭证（入口守卫），只认本系统、写入方为 SVC 的账本 —— 其余一律与「钥匙不对」同一个 401，不透露钥匙存在。
 */
@RestController
public class OpenCredentialSystemController {

    private static final String BASE = "/api/inventory/v1/system/open-credentials";
    /** 开放接口只有这两档；不让系统凭证拿它去校验别的范围（如服务凭证） */
    private static final Set<String> SCOPES = Set.of("read", "stock:sync");

    private final OpenApiCredentialService credentials;
    private final ServicePlatformService platform;

    public OpenCredentialSystemController(OpenApiCredentialService credentials, ServicePlatformService platform) {
        this.credentials = credentials;
        this.platform = platform;
    }

    @PostMapping(BASE + "/verify")
    public Verified verify(@RequestBody Verify req) {
        if (req.scope() == null || !SCOPES.contains(req.scope())) {
            throw InventoryException.of(InventoryError.BAD_REQUEST, "scope");
        }
        InvOwner owner = ours(credentials.ownerOf(req.appKey(), req.appSecret(), req.scope()));
        if (owner == null) {
            throw InventoryException.of(InventoryError.UNAUTHORIZED);
        }
        return new Verified(owner.getExternalRef(), owner.getExternalType());
    }

    /** 运营端吊销只有凭证号：核对它属于本系统的账再吊（内嵌时期只按凭证号吊） */
    @PostMapping(BASE + "/{credentialId}/revoke")
    public Map<String, String> revoke(@PathVariable String credentialId) {
        if (ours(credentials.ownerIdOfCredential(credentialId)) == null) {
            throw InventoryException.of(InventoryError.NOT_FOUND, "credential");
        }
        credentials.revoke(credentialId);
        return Map.of("credentialId", credentialId);
    }

    private InvOwner ours(String ownerId) {
        if (ownerId == null) {
            return null;
        }
        InvOwner owner = platform.owner(ownerId);
        return InventoryRequestContext.caller().systemCode().equals(owner.getSystemCode())
                && InvEnums.WriteAuthority.SVC.equals(owner.getWriteAuthority()) ? owner : null;
    }

    /** @param scope {@code read} / {@code stock:sync}。{@code toString} 不带密钥：万一被谁打进日志也不漏 */
    public record Verify(String appKey, String appSecret, String scope) {
        @Override
        public String toString() {
            return "Verify[appKey=" + appKey + ", scope=" + scope + "]";
        }
    }

    public record Verified(String ownerRef, String ownerType) {
    }
}
