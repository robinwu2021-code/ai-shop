package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.food.spi.PricingSourceInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Shared internal authentication runs before request parsing; original cart credentials still apply. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {@On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
public class InternalPricingSourceController {
    private final DiningPricingFactsService service;
    public InternalPricingSourceController(DiningPricingFactsService service) { this.service = service; }
    @PostMapping(PricingSourceInternalApi.STAFF_PATH)
    public DiningPriceFacts staff(@Valid @RequestBody PricingSourceInternalApi.StaffCommand c) {
        return service.staff(c.entityNo(), c.storeNo(), c.cartNo(), c.expectedVersion());
    }
    @PostMapping(PricingSourceInternalApi.CUSTOMER_PATH)
    public DiningPriceFacts customer(@Valid @RequestBody PricingSourceInternalApi.CustomerCommand c) {
        return service.customer(c.cartNo(), c.access(), c.expectedVersion());
    }
}
