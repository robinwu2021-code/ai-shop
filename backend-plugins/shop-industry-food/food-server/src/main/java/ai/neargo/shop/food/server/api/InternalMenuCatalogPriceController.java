package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.MenuCatalogPriceContracts.Facts;
import ai.neargo.shop.food.dto.MenuCatalogPriceContracts.Query;
import ai.neargo.shop.food.policy.MenuCatalogPricePolicy;
import ai.neargo.shop.food.service.MenuCatalogPriceService;
import ai.neargo.shop.food.spi.MenuCatalogPriceInternalApi;

import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Existing FOOD security authenticates first; only original scope may be requested, not financial
 * facts.
 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {@On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
public class InternalMenuCatalogPriceController {
    private final MenuCatalogPriceService service;

    public InternalMenuCatalogPriceController(MenuCatalogPriceService service) {
        this.service = service;
    }

    @PostMapping(MenuCatalogPriceInternalApi.CAPTURE_PATH)
    public Facts capture(@RequestBody Query query) {
        MenuCatalogPricePolicy.validateQuery(query);
        return service.capture(query);
    }
}
