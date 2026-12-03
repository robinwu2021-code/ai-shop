package ai.neargo.shop.food.server.api;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.dto.TenderReceiptVO;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.spi.DiningTenderInternalApi;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
public class InternalDiningTenderController {
    private final DiningTenderService service;
    public InternalDiningTenderController(DiningTenderService service) { this.service = service; }
    @PostMapping(DiningTenderInternalApi.VIEW_PATH) public CheckTenderVO view(@RequestBody DiningTenderInternalApi.View r) {
        return service.staffTender(r.entity(), r.store(), r.actor(), r.checkNo());
    }
    @PostMapping(DiningTenderInternalApi.COLLECT_PATH) public TenderReceiptVO collect(@RequestBody DiningTenderInternalApi.Collect r) {
        return service.staffCollect(r.entity(), r.store(), r.actor(), r.checkNo(), r.orderNo(), r.request(), r.key());
    }
    @ExceptionHandler(BizException.class) public ResponseEntity<Void> failure(BizException error) {
        int status = switch (error.errorCode()) {
            case BAD_REQUEST -> 400; case FORBIDDEN -> 403; case NOT_FOUND -> 404; case CONFLICT -> 409;
            case PRICING_OWNER_UNSUPPORTED -> 503; default -> 500;
        }; return ResponseEntity.status(status).build();
    }
}
