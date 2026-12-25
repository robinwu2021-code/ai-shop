package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.spi.CheckInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Service-token-only transport; no consumer/merchant session endpoints in the independent server. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC)
public class InternalTableOperationController {
    private final CheckService service;
    public InternalTableOperationController(CheckService service) { this.service=service; }
    @PostMapping(CheckInternalApi.OPERATION_PATH)
    public OperationResultVO operation(@Valid @RequestBody CheckInternalApi.OperationLookup c) {
        return service.getTableOperation(c.entityNo(),c.storeNo(),c.operationNo());
    }
}
