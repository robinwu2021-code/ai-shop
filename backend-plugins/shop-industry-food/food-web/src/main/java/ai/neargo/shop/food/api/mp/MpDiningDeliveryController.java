package ai.neargo.shop.food.api.mp;

import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.food.config.ConditionalOnFoodWebEnabled;
import ai.neargo.shop.food.config.FoodWebAutoConfiguration;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartCommands;
import ai.neargo.shop.food.dto.DiningDeliveryContracts.DeliverySnapshot;
import ai.neargo.shop.food.service.DiningDeliveryService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Profile;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Keeps the MpDiningDeliveryController protocol scoped to original restaurant facts and lifecycle
 * authority.
 */
@RestController
@Profile("api")
@ConditionalOnFoodWebEnabled
@Conditional(FoodWebAutoConfiguration.PolicyEnabled.class)
@Validated
public class MpDiningDeliveryController {
    private final DiningDeliveryService service;

    public MpDiningDeliveryController(DiningDeliveryService service) {
        this.service = service;
    }

    @PostMapping("/mp/x/food/cart-delivery/get")
    public DeliverySnapshot get(@Valid @RequestBody CartCommands.CustomerGet req,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token) {
        return service.getCustomer(req.cartNo(), access(req.sessionNo(), token));
    }

    @PostMapping("/mp/x/food/cart-delivery/save")
    public DeliverySnapshot save(@Valid @RequestBody CartCommands.CustomerDeliverySave req,
            @RequestHeader(value = "X-Food-Session", required = false) @Size(max = 128) String token,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 128) String key) {
        return service.saveCustomer(req.cartNo(), access(req.sessionNo(), token), req.delivery(), key);
    }

    private CartAccess access(String session, String token) {
        return new CartAccess(
                session,
                token,
                SecurityUtils.currentUser()
                        .filter(u -> u.isConsumer())
                        .map(u -> u.userNo())
                        .orElse(null));
    }
}
