package ai.neargo.shop.portal.ops;

import ai.neargo.shop.auth.Perms;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.inventory.config.ConditionalOnInventoryService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 远程形态下明确不可用的运营端进销存入口（TDD-进销存独立服务与多业态 §2.33 AC-33.8）：回 403，不悄悄 404、不连本地库。
 *
 * <ul>
 *   <li>{@code repair-projection} / {@code recon}：平台库 → 内嵌进销存库的一次性存量搬运与它的 G3 对差闸门，
 *       比的是 INIT 入库单与 {@code prd_*}。远程形态的账从一开始就在服务上，没有可搬的本地库；
 *       单商家的「商城 vs 服务」对差走商家后台 {@code stock-reconcile}（§2.29）。</li>
 *   <li>{@code link-health}：两条方向里「进销存 → 平台」读的是内嵌 {@code inv_outbox}；远程是事件流拉取（§2.29），
 *       口径不同，待定（M23）。</li>
 * </ul>
 */
@Profile("ops")
@RestController
@ConditionalOnInventoryService
public class OpsInventoryRemoteUnavailableController {

    @PreAuthorize("@perm.can('" + Perms.INVENTORY_PROJECTION_REPAIR + "')")
    @PostMapping("/ops/inventory/repair-projection")
    public void repair() {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }

    @PreAuthorize("@perm.can('" + Perms.INVENTORY_STOCK_READ + "')")
    @GetMapping("/ops/inventory/recon")
    public void recon() {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }

    @PreAuthorize("@perm.can('" + Perms.INVENTORY_STOCK_READ + "')")
    @GetMapping("/ops/inventory/link-health")
    public void linkHealth() {
        throw BizException.of(ErrorCode.FORBIDDEN);
    }
}
