package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import ai.neargo.shop.food.service.UnpaidPickupService;
import ai.neargo.shop.food.spi.UnpaidPickupInternalApi;
import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {
        @On(status = 423, codes = ErrorCode.FOOD_RETURN_PENDING),
        @On(status = 500, codes = ErrorCode.FORBIDDEN),
        @On(status = 503, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED)})
public class InternalUnpaidPickupController {
    private final UnpaidPickupService service;

    public InternalUnpaidPickupController(UnpaidPickupService service) {
        this.service = service;
    }

    @PostMapping(UnpaidPickupInternalApi.ROOT + "/list")
    public PageData<UnpaidPickupVO> list(@RequestBody UnpaidPickupInternalApi.Page r) {
        return service.list(r.entity(), r.store(), r.actor(), r.page(), r.size());
    }

    @PostMapping(UnpaidPickupInternalApi.ROOT + "/cancel")
    public UnpaidPickupVO.Cancelled cancel(@RequestBody UnpaidPickupInternalApi.Cancel r) {
        return service.cancel(r.entity(), r.store(), r.actor(), r.batchNo(), r.version(), r.reason(), r.key());
    }
}
