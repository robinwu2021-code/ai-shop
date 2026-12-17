package ai.neargo.shop.merchant.api.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.dto.RoleVO;
import ai.neargo.shop.merchant.service.MerchantRoleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 平台端 · 预置 B 端角色的权限码（O-D5-01，TDD-B端角色授权单一真源）。
 *
 * <p>判权只读 {@code mch_role_point}，代码里的静态角色表已不再兜底 ——
 * 于是预置角色要加一个码，改的是库，由运营在这里改，而不是发版。
 * 商家对预置角色只读（{@code /biz/role/{roleCode}} 拒 403），要不同的组合就复制为自定义角色。
 */
@Profile("ops")
@RestController
@Validated
public class OpsBizRoleController {

    private final MerchantRoleService roleService;

    public OpsBizRoleController(MerchantRoleService roleService) {
        this.roleService = roleService;
    }

    /** 预置角色（不含 OWNER）各自的权限码 + 可授的码表，供运营端编辑界面勾选 */
    @GetMapping("/ops/biz-roles")
    @PreAuthorize("@perm.can('" + Perms.IAM_ROLE_GRANT + "') or @perm.can('" + Perms.TEMPLATE_READ + "')")
    public MerchantRoleService.BuiltinRoles builtinRoles() {
        return roleService.builtinRoles();
    }

    /** 旧版本写入口冻结，避免未迁移主体被批量修改。 */
    @PutMapping("/ops/biz-role/points")
    @PreAuthorize("@perm.can('" + Perms.IAM_ROLE_GRANT + "')")
    public RoleVO replacePoints(@RequestBody @Valid PointsReq req) {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }

    /**
     * 路径里不放编号（09 §0.6），角色码在请求体。
     *
     * @param points 权限码；不含 {@code biz:store:admin} 与通配
     */
    public record PointsReq(@NotBlank @Size(max = 32) String roleCode, @NotEmpty @Size(max = 200) List<String> points) {
    }
}
