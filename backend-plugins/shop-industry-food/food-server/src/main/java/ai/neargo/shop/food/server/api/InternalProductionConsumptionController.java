package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.ProductionContracts.ConsumptionVO;
import ai.neargo.shop.food.service.ProductionConsumptionService;
import ai.neargo.shop.food.spi.ProductionConsumptionInternalApi;
import ai.neargo.shop.food.spi.ProductionConsumptionInternalApi.Command;
import ai.neargo.shop.food.spi.ProductionConsumptionInternalApi.ListCommand;

import jakarta.validation.Valid;

import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Original internal service-token chain authenticates callers; service revalidates source event
 * store.
 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {@On(status = 422, codes = ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE)})
public class InternalProductionConsumptionController {
    private final ProductionConsumptionService service;

    public InternalProductionConsumptionController(ProductionConsumptionService service) {
        this.service = service;
    }

    @PostMapping("/internal/food/production/consume")
    public ConsumptionVO consume(@Valid @RequestBody Command c) {
        return service.consume(c.entity(), c.store(), c.actor(), c.sourceEventNo());
    }

    @PostMapping("/internal/food/production/get")
    public ConsumptionVO get(@Valid @RequestBody Command c) {
        return service.get(c.entity(), c.store(), c.actor(), c.sourceEventNo());
    }

    @PostMapping("/internal/food/production/pending")
    public java.util.List<ai.neargo.shop.food.dto.ProductionContracts.PendingVO> pending(
            @Valid @RequestBody ProductionConsumptionInternalApi.PendingCommand c) {
        return service.pending(c.entity(), c.store(), c.actor(), c.query());
    }

    @PostMapping("/internal/food/production/list")
    public PageData<ConsumptionVO> list(@Valid @RequestBody ListCommand c) {
        return service.list(c.entity(), c.store(), c.actor(), c.query());
    }

    @PostMapping("/internal/food/production/adjust")
    public ConsumptionVO adjust(@RequestBody ProductionConsumptionInternalApi.AdjustmentCommand c) {
        return service.adjust(c.entity(), c.store(), c.actor(), c.taskNo(), c.request(), c.key());
    }

    @PostMapping("/internal/food/production/reverse")
    public ConsumptionVO reverse(@RequestBody ProductionConsumptionInternalApi.ReverseCommand c) {
        return service.reverse(
                c.entity(), c.store(), c.actor(), c.sourceEventNo(), c.request(), c.key());
    }
}
