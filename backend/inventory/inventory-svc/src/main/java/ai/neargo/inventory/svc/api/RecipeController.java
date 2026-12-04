package ai.neargo.inventory.svc.api;

import ai.neargo.inventory.api.profile.Capability;
import ai.neargo.inventory.domain.service.BusinessProfileService;
import ai.neargo.inventory.domain.service.Caller;
import ai.neargo.inventory.domain.service.CommandService;
import ai.neargo.inventory.domain.service.HostRecipeService;
import ai.neargo.inventory.domain.service.HostRecipeService.Definition;
import ai.neargo.inventory.domain.service.HostRecipeService.Draft;
import ai.neargo.inventory.domain.service.HostRecipeService.Recipe;
import ai.neargo.inventory.guard.InventoryRequestContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * 配方（TDD-进销存独立服务与多业态 §2.34）：餐饮出品扣料按 SKU 与时点取生效配方；维护与发布也在这里。
 *
 * <p>业主取自凭证，要业主档案开了 {@code PRODUCTION} 能力包。三条写命令经命令表按 {@code Idempotency-Key} 幂等
 * （同键同参回首次结果、异参 409）——建草稿 / 改草稿 / 发布都是一次性的状态迁移，回首次快照正是要的。
 */
@RestController
public class RecipeController {

    static final String ROOT = "/api/inventory/v1/recipes";

    private final HostRecipeService recipes;
    private final CommandService commands;
    private final BusinessProfileService profiles;

    public RecipeController(HostRecipeService recipes, CommandService commands, BusinessProfileService profiles) {
        this.recipes = recipes;
        this.commands = commands;
        this.profiles = profiles;
    }

    @PostMapping(ROOT)
    public Recipe create(@RequestBody Draft draft) {
        Caller c = caller();
        return commands.execute(c, "recipe.create", draft, Recipe.class,
                () -> recipes.create(c.ownerId(), actor(c), draft));
    }

    @PutMapping(ROOT + "/{recipeNo}")
    public Recipe replace(@PathVariable String recipeNo, @RequestBody Definition definition) {
        Caller c = caller();
        return commands.execute(c, "recipe.replace", new Replace(recipeNo, definition), Recipe.class,
                () -> recipes.replace(c.ownerId(), actor(c), recipeNo, definition));
    }

    @PostMapping(ROOT + "/{recipeNo}/publish")
    public Recipe publish(@PathVariable String recipeNo, @RequestBody(required = false) PublishReq req) {
        Caller c = caller();
        Instant from = req == null ? null : req.effectiveFrom();
        return commands.execute(c, "recipe.publish", new PublishCommand(recipeNo, from), Recipe.class,
                () -> recipes.publish(c.ownerId(), actor(c), recipeNo, from));
    }

    /** 按 SKU 批量取某时点生效的版本（只读，用 POST 是因为 SKU 表放请求体） */
    @PostMapping(ROOT + "/effective")
    public List<Recipe> effective(@RequestBody Lookup req) {
        return recipes.effective(owner(), req.storeNo(), req.skuNos(), req.recipeCode(), req.at());
    }

    @GetMapping(ROOT)
    public List<Recipe> history(@RequestParam String storeNo, @RequestParam String skuNo,
                                @RequestParam(required = false) String recipeCode) {
        return recipes.history(owner(), storeNo, skuNo, recipeCode);
    }

    @GetMapping(ROOT + "/{recipeNo}")
    public Recipe get(@PathVariable String recipeNo) {
        return recipes.get(owner(), recipeNo);
    }

    private Caller caller() {
        Caller c = InventoryRequestContext.caller();
        profiles.requireCapability(c.ownerId(), Capability.PRODUCTION);
        return c;
    }

    private String owner() {
        String owner = InventoryRequestContext.principal().ownerId();
        profiles.requireCapability(owner, Capability.PRODUCTION);
        return owner;
    }

    private static String actor(Caller c) {
        return c.actor() == null ? c.systemCode() : c.actor();
    }

    /** 空 = 当前时刻 */
    public record PublishReq(Instant effectiveFrom) {
    }

    record PublishCommand(String recipeNo, Instant effectiveFrom) {
    }

    record Replace(String recipeNo, Definition definition) {
    }

    public record Lookup(String storeNo, List<String> skuNos, String recipeCode, Instant at) {
    }
}
