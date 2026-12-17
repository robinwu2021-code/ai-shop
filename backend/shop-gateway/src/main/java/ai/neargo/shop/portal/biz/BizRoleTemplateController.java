package ai.neargo.shop.portal.biz;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.service.RoleCatalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Only the authenticated owner can import recommendations into this entity. */
@Profile("api")
@RestController
public class BizRoleTemplateController {
    private final RoleCatalog catalog;

    private final RoleTemplatePolicy policy;

    public BizRoleTemplateController(RoleCatalog catalog, RoleTemplatePolicy policy) {
        this.policy = policy;
        this.catalog = catalog;
    }

    private String ownerEntity() {
        String entity = BizContext.requireMerchantNo();
        if (!BizContext.current().owner()) throw BizException.of(ErrorCode.FORBIDDEN);
        BizContext.requireStoreNo();
        return entity;
    }

    @GetMapping("/biz/role-templates")
    @PreAuthorize("@apiActionGuard.check()")
    public List<RoleCatalog.Template> templates() {
        String entity = ownerEntity();
        return catalog.available(policy.current(), entity);
    }

    public record Adoption(@NotBlank @Size(max = 32) String templateCode, @Positive int rev,
                           @Size(max = 16) String name, @NotBlank @Size(max = 64) String requestNo) {}

    @PostMapping("/biz/role-template/adopt")
    @PreAuthorize("@apiActionGuard.check()")
    public Map<String, String> adopt(@Valid @RequestBody Adoption cmd) {
        String entity = ownerEntity();
        String role = catalog.adopt(policy.current(), entity, SecurityUtils.currentUserNo(), cmd.templateCode(),
                cmd.rev(), cmd.name(), cmd.requestNo());
        return Map.of("roleCode", role);
    }

    @GetMapping("/biz/role-template/diff")
    @PreAuthorize("@apiActionGuard.check()")
    public RoleCatalog.Diff diff(@RequestParam String roleCode) {
        String entity = ownerEntity();
        return catalog.diff(policy.current(), entity, roleCode);
    }

    public record Selection(@NotBlank String roleCode, @Positive int rev, long expectedVersion, boolean acceptName,
                            List<String> add, List<String> remove, @NotBlank @Size(max = 64) String requestNo) {}

    @PostMapping("/biz/role-template/apply")
    @PreAuthorize("@apiActionGuard.check()")
    public void apply(@Valid @RequestBody Selection cmd) {
        String entity = ownerEntity();
        catalog.apply(policy.current(), entity, SecurityUtils.currentUserNo(), cmd.roleCode(), cmd.rev(), cmd.expectedVersion(),
                cmd.acceptName(), cmd.add(), cmd.remove(), cmd.requestNo());
    }
}
