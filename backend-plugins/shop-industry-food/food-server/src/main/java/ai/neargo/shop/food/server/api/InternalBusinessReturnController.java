package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.InternalFailureStatus.Base;
import ai.neargo.shop.common.InternalFailureStatus.On;
import ai.neargo.shop.common.InternalFailureStatus;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnSummaryVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.spi.BusinessReturnInternalApi;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Conditional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Separate return source types prevent local business requests from entering the financial after-sale protocol. */
@RestController
@Validated
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
@InternalFailureStatus(base = Base.BASIC, on = {
        @On(status = 402, codes = ErrorCode.FOOD_RETURN_REFUND_EXCEEDS),
        @On(status = 406, codes = ErrorCode.FOOD_PORTION_QTY_INVALID),
        @On(status = 422, codes = ErrorCode.PRICING_OWNER_UNSUPPORTED),
        @On(status = 423, codes = ErrorCode.FOOD_RETURN_DIFFERENT_BILLS),
        @On(status = 424, codes = ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE),
        @On(status = 425, codes = ErrorCode.FOOD_RETURN_COMPONENT_SETTLED),
        @On(status = 428, codes = ErrorCode.FOOD_LINE_SPLIT)})
public class InternalBusinessReturnController {
    private final BusinessReturnService service;
    public InternalBusinessReturnController(BusinessReturnService service) { this.service=service; }
    @PostMapping(BusinessReturnInternalApi.CREATE)
    public ReturnVO create(@Valid @RequestBody BusinessReturnInternalApi.CreateCommand command) {
        return service.create(command.entityNo(),command.storeNo(),command.actorNo(),command.batchNo(),
                command.definition(),command.idempotencyKey());
    }
    @PostMapping(BusinessReturnInternalApi.GET)
    public ReturnVO get(@Valid @RequestBody BusinessReturnInternalApi.Lookup query) {
        return service.get(query.entityNo(),query.storeNo(),query.returnNo());
    }
    @PostMapping(BusinessReturnInternalApi.CANCEL)
    public ReturnVO cancel(@Valid @RequestBody BusinessReturnInternalApi.CancelCommand command) {
        return service.cancel(command.entityNo(),command.storeNo(),command.actorNo(),command.returnNo(),
                command.definition(),command.idempotencyKey());
    }
    @PostMapping(BusinessReturnInternalApi.LIST)
    public PageData<ReturnSummaryVO> list(@Valid @RequestBody BusinessReturnInternalApi.ListQuery query) {
        return service.list(query.entityNo(),query.storeNo(),query.query());
    }
    @PostMapping(BusinessReturnInternalApi.REJECT)
    public ReturnVO reject(@Valid @RequestBody BusinessReturnInternalApi.RejectCommand command) {
        return service.reject(command.entityNo(),command.storeNo(),command.actorNo(),command.definition(),
                command.idempotencyKey());
    }
    @PostMapping(BusinessReturnInternalApi.SHORTAGE)
    public void shortage(@Valid @RequestBody ShortageFact fact) { service.shortage(fact); }
    @PostMapping(BusinessReturnInternalApi.CUSTOMER_APPLY)
    public CustomerReturnVO customerApply(@Valid @RequestBody BusinessReturnInternalApi.CustomerApplyCommand command) {
        return service.customerApply(command.access(),command.definition(),command.idempotencyKey());
    }
    @PostMapping(BusinessReturnInternalApi.CUSTOMER_GET)
    public CustomerReturnVO customerGet(@Valid @RequestBody BusinessReturnInternalApi.CustomerReference query) {
        return service.customerGet(query.access(),query.returnNo());
    }
    @PostMapping(BusinessReturnInternalApi.CUSTOMER_CANCEL)
    public CustomerReturnVO customerCancel(
            @Valid @RequestBody BusinessReturnInternalApi.CustomerCancelCommand command) {
        return service.customerCancel(command.access(),command.returnNo(),command.idempotencyKey());
    }
}
