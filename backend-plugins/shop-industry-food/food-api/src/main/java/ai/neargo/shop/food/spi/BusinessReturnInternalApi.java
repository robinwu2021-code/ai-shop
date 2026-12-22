package ai.neargo.shop.food.spi;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CancelReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CreateReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ListReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RejectReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnSummaryVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** Explicit local return protocol has no financial after-sale operation. */
public interface BusinessReturnInternalApi {
    String CREATE="/internal/food/business-returns/create";
    String GET="/internal/food/business-returns/get";
    String CANCEL="/internal/food/business-returns/cancel";
    String LIST="/internal/food/business-returns/list";
    String REJECT="/internal/food/business-returns/reject";
    String SHORTAGE="/internal/food/business-returns/shortage";
    @PostExchange(CREATE) ReturnVO create(@RequestBody CreateCommand command);
    @PostExchange(GET) ReturnVO get(@RequestBody Lookup query);
    @PostExchange(CANCEL) ReturnVO cancel(@RequestBody CancelCommand command);
    @PostExchange(LIST) PageData<ReturnSummaryVO> list(@RequestBody ListQuery query);
    @PostExchange(REJECT) ReturnVO reject(@RequestBody RejectCommand command);
    @PostExchange(SHORTAGE) void shortage(@RequestBody ShortageFact fact);
    record ListQuery(@NotBlank String entityNo,@NotBlank String storeNo,@Valid @NotNull ListReq query) { }
    record RejectCommand(@NotBlank String entityNo,@NotBlank String storeNo,@NotBlank String actorNo,
            @Valid @NotNull RejectReq definition,@NotBlank String idempotencyKey) { }
    record CreateCommand(@NotBlank String entityNo,@NotBlank String storeNo,@NotBlank String actorNo,
            @NotBlank String batchNo,@Valid @NotNull CreateReq definition,@NotBlank String idempotencyKey) { }
    record Lookup(@NotBlank String entityNo,@NotBlank String storeNo,@NotBlank String returnNo) { }
    record CancelCommand(@NotBlank String entityNo,@NotBlank String storeNo,@NotBlank String actorNo,
            @NotBlank String returnNo,@Valid @NotNull CancelReq definition,@NotBlank String idempotencyKey) { }
}
