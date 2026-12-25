package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CheckResultVO;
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
@InternalFailureStatus(base = Base.BASIC, on = {@On(status = 409, codes = ErrorCode.FOOD_TABLE_RESERVED)})
public class InternalTableSharingController {
    private final CheckService service;
    public InternalTableSharingController(CheckService service) { this.service=service; }
    @PostMapping(CheckInternalApi.SHARE_PATH)
    public CheckResultVO share(@Valid @RequestBody CheckInternalApi.ShareCommand c) {
        return service.openSharedCheck(c.entityNo(),c.storeNo(),c.tableNo(),c.actorNo(),c.request(),c.idempotencyKey());
    }
}
