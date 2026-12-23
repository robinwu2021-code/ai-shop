package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import ai.neargo.shop.food.service.UnpaidPickupService;
import ai.neargo.shop.food.spi.UnpaidPickupInternalApi;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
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

    @ExceptionHandler(BizException.class)
    public ResponseEntity<Void> businessFailure(BizException failure) {
        int status = switch (failure.errorCode()) {
            case BAD_REQUEST -> 400;
            case NOT_FOUND -> 404;
            case CONFLICT -> 409;
            case FOOD_RETURN_PENDING -> 423;
            case PRICING_OWNER_UNSUPPORTED -> 503;
            default -> 500;
        };
        return ResponseEntity.status(status).build();
    }
}
