package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.spi.DiningTenderInternalApi;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {@On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
public class InternalDiningTenderController {
    private final DiningTenderService service;
    public InternalDiningTenderController(DiningTenderService service) { this.service = service; }
    @PostMapping(DiningTenderInternalApi.VIEW_PATH) public CheckTenderVO view(@RequestBody DiningTenderInternalApi.View r) {
        return service.staffTender(r.entity(), r.store(), r.actor(), r.checkNo());
    }
}
