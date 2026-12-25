package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CustomerBatchVO;
import ai.neargo.shop.food.dto.DiningBatchSummaryVO;
import ai.neargo.shop.food.service.DiningBatchQueryService;
import ai.neargo.shop.food.spi.DiningBatchQueryInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Existing internal token security precedes parsing and the original store authority still validates entity ownership. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC)
public class InternalDiningBatchQueryController {
    private final DiningBatchQueryService service;
    public InternalDiningBatchQueryController(DiningBatchQueryService service) { this.service=service; }
    @PostMapping(DiningBatchQueryInternalApi.LIST_PATH)
    public PageData<DiningBatchSummaryVO> list(@Valid @RequestBody DiningBatchQueryInternalApi.Listing request) {
        return service.list(request.entityNo(),request.storeNo(),request.actorNo(),request.query());
    }
    @PostMapping(DiningBatchQueryInternalApi.MINE_PATH)
    public PageData<CustomerBatchVO> mine(@Valid @RequestBody DiningBatchQueryInternalApi.Mine request) {
        return service.listMine(request.buyerNo(),request.page(),request.size());
    }
}
