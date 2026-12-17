package ai.neargo.shop.merchant.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.merchant.service.RoleCatalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Catalog operations never update local grants. */
@Profile("ops")
@RestController
public class OpsRoleTemplateController {
    private final RoleCatalog catalog;

    public OpsRoleTemplateController(RoleCatalog catalog) {
        this.catalog = catalog;
    }

    public record Change(@NotBlank @Size(max = 32) String templateCode, @NotNull @PositiveOrZero Long expectedVersion,
                         @NotBlank @Size(max = 255) String reason, RoleCatalog.Meta meta,
                         String name, List<String> points, String availability, String audience,
                         @Size(max = 1000) List<String> entities) {}

    @GetMapping("/ops/biz-role-templates")
    @PreAuthorize("@perm.can('" + Perms.TEMPLATE_READ + "')")
    public List<RoleCatalog.Template> inventory() {
        return catalog.inventory();
    }

    @GetMapping("/ops/biz-role-template/history")
    @PreAuthorize("@perm.can('" + Perms.TEMPLATE_READ + "')")
    public List<RoleCatalog.Template> history(@RequestParam String templateCode) {
        return catalog.history(templateCode);
    }

    @GetMapping("/ops/biz-role-template/audit")
    @PreAuthorize("@perm.can('" + Perms.TEMPLATE_READ + "')")
    public List<RoleCatalog.Event> audit(@RequestParam String templateCode) {
        return catalog.audit(templateCode);
    }

    @PostMapping("/ops/biz-role-template/draft")
    @PreAuthorize("@perm.can('" + Perms.TEMPLATE_EDIT + "')")
    public void draft(@Valid @RequestBody Change cmd) {
        catalog.draft(cmd.meta(), cmd.reason(), SecurityUtils.currentUserNo(), cmd.templateCode(), cmd.name(), cmd.points(), cmd.expectedVersion());
    }

    @PostMapping("/ops/biz-role-template/publish")
    @PreAuthorize("@perm.can('" + Perms.TEMPLATE_PUBLISH + "')")
    public void publish(@Valid @RequestBody Change cmd) {
        catalog.publish(cmd.reason(), SecurityUtils.currentUserNo(), cmd.templateCode(), cmd.expectedVersion());
    }

    @PutMapping("/ops/biz-role-template/availability")
    @PreAuthorize("@perm.can('" + Perms.TEMPLATE_PUBLISH + "')")
    public void availability(@Valid @RequestBody Change cmd) {
        catalog.availability(cmd.reason(), SecurityUtils.currentUserNo(), cmd.templateCode(), cmd.availability(),
                cmd.audience(), cmd.entities(), cmd.expectedVersion());
    }
}
