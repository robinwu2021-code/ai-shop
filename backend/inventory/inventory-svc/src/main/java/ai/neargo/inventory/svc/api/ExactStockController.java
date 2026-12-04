package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.api.profile.Capability;
import ai.neargo.inventory.domain.service.BusinessProfileService;
import ai.neargo.inventory.domain.service.HostDemandPlanService;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Plan;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Receipt;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Scope;
import ai.neargo.inventory.domain.service.HostDemandPlanService.Target;
import ai.neargo.inventory.domain.service.HostDemandPlanService.WithdrawalReceipt;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService.MaterialFact;
import ai.neargo.inventory.domain.service.HostMaterialCatalogService.SkuMaterialFact;
import ai.neargo.inventory.domain.service.HostProductionService;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 物料目录 / 精确需求计划 / 生产扣料（TDD-进销存独立服务与多业态 §2.32）：商城餐饮与生产场景在远程形态下的落点，
 * 请求体与商城内部接口 {@code /internal/inventory/{catalog,demand-plan,production}} 逐字段相同。
 *
 * <p>业主取自凭证；计划与扣料要业主档案开了 {@code PRODUCTION} 能力包。领域动作按 operationRef / 事件号幂等
 * （同号同参回放、异参 409），<b>不再经命令表</b> —— 与 {@link SystemReservationController} 同一条理由：
 * 回放要回当前状态，命令表只会回首次快照。
 */
@RestController
public class ExactStockController {

    static final String ROOT = "/api/inventory/v1/";

    private final HostMaterialCatalogService catalog;
    private final HostDemandPlanService plans;
    private final HostProductionService production;
    private final BusinessProfileService profiles;

    public ExactStockController(HostMaterialCatalogService catalog, HostDemandPlanService plans,
                                HostProductionService production, BusinessProfileService profiles) {
        this.catalog = catalog;
        this.plans = plans;
        this.production = production;
        this.profiles = profiles;
    }

    // ---------------------------------------------------------------- 物料目录（只读，用 POST 是因为键表放请求体）

    @PostMapping(ROOT + "materials/batch")
    public List<MaterialFact> materials(@RequestBody MaterialLookup req) {
        return catalog.materials(owner(), req.entityNo(), req.itemIds());
    }

    @PostMapping(ROOT + "materials/by-sku")
    public List<SkuMaterialFact> skuMaterials(@RequestBody SkuLookup req) {
        return catalog.skuMaterials(owner(), req.entityNo(), req.storeNo(), req.skuNos());
    }

    // ---------------------------------------------------------------- 精确需求计划

    @PostMapping(ROOT + "demand-plans/reserve")
    public Receipt reserve(@RequestBody Reserve c) {
        return plans.reserve(production(), c.plan(), c.ttlSeconds(), c.lifecycleVersion());
    }

    @PostMapping(ROOT + "demand-plans/withdraw")
    public WithdrawalReceipt withdraw(@RequestBody Withdraw c) {
        return plans.withdraw(production(), c.plan(), c.operationRef(), c.lifecycleVersion());
    }

    @PostMapping(ROOT + "demand-plans/query")
    public Receipt query(@RequestBody Reference c) {
        return plans.query(production(), c.scope());
    }

    @PostMapping(ROOT + "demand-plans/accept-unpaid")
    public Receipt acceptUnpaid(@RequestBody Reference c) {
        return plans.acceptUnpaid(production(), c.scope());
    }

    @PostMapping(ROOT + "demand-plans/allocate-paid")
    public Receipt allocatePaid(@RequestBody Reference c) {
        return plans.allocatePaid(production(), c.scope());
    }

    @PostMapping(ROOT + "demand-plans/issue-delta")
    public Receipt issueDelta(@RequestBody Change c) {
        return plans.issue(production(), c.scope(), c.operationRef(), c.planHash(), c.phase(), c.targets());
    }

    @PostMapping(ROOT + "demand-plans/issue")
    public Receipt issue(@RequestBody Change c) {
        return plans.issueTo(production(), c.scope(), c.operationRef(), c.planHash(), c.phase(), c.targets());
    }

    @PostMapping(ROOT + "demand-plans/release")
    public Receipt release(@RequestBody Change c) {
        return plans.releaseTo(production(), c.scope(), c.operationRef(), c.planHash(), c.targets());
    }

    @PostMapping(ROOT + "demand-plans/supplement")
    public Receipt supplement(@RequestBody Change c) {
        return plans.supplement(production(), c.scope(), c.operationRef(), c.planHash(), c.targets());
    }

    @PostMapping(ROOT + "demand-plans/reverse")
    public Receipt reverse(@RequestBody Reverse c) {
        return plans.reverse(production(), c.scope(), c.operationRef(), c.originalOperationRef(), c.planHash());
    }

    // ---------------------------------------------------------------- 生产扣料

    @PostMapping(ROOT + "production/consume")
    public HostProductionService.Receipt consume(@RequestBody HostProductionService.Command c) {
        return production.consume(production(), c);
    }

    @PostMapping(ROOT + "production/query")
    public HostProductionService.Receipt queryProduction(@RequestBody HostProductionService.Command c) {
        return production.query(production(), c);
    }

    @PostMapping(ROOT + "production/reverse")
    public HostProductionService.Receipt reverseProduction(@RequestBody HostProductionService.Reverse c) {
        return production.reverse(production(), c);
    }

    private static String owner() {
        return InventoryRequestContext.principal().ownerId();
    }

    private String production() {
        String owner = owner();
        profiles.requireCapability(owner, Capability.PRODUCTION);
        return owner;
    }

    public record MaterialLookup(String entityNo, List<String> itemIds) {
    }

    public record SkuLookup(String entityNo, String storeNo, List<String> skuNos) {
    }

    public record Reserve(Plan plan, long ttlSeconds, int lifecycleVersion) {
    }

    public record Withdraw(Plan plan, String operationRef, int lifecycleVersion) {
    }

    public record Reference(Scope scope) {
    }

    public record Change(Scope scope, String operationRef, String planHash, String phase, List<Target> targets) {
    }

    public record Reverse(Scope scope, String operationRef, String originalOperationRef, String planHash) {
    }
}
