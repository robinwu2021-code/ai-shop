package ai.neargo.shop.food.server.api;

import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.spi.FoodTableViewInternalApi;
import ai.neargo.shop.svc.InternalHttp;
import ai.neargo.shop.svc.InternalServiceResponses;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** 桌面同步的内部接口（TDD-餐饮点餐事件与旁路 P3）：网关侧的推送连接与同步消费者调过来。 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(FoodPersistenceConfiguration.PersistenceEnabled.class)
public class InternalFoodTableViewController {
    private final FoodTableViewService service;
    private final String token;

    public InternalFoodTableViewController(
            FoodTableViewService service, @Value("${shop.services.internal-token:}") String token) {
        this.service = service;
        this.token = token;
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/access")
    public ResponseEntity<?> access(
            @RequestBody CartAccess access,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> service.customerAccess(access));
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/view")
    public ResponseEntity<?> view(
            @RequestBody CartAccess access,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> service.customerView(access));
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/bill")
    public ResponseEntity<?> bill(
            @RequestBody CartAccess access,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> service.customerBill(access));
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/check-of-batch")
    public ResponseEntity<?> checkOfBatch(
            @RequestBody FoodTableViewInternalApi.Batch c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> new FoodTableViewInternalApi.CheckOfBatch(
                service.checkOfBatch(c.entityNo(), c.batchNo())));
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/table-of-batch")
    public ResponseEntity<?> tableOfBatch(
            @RequestBody FoodTableViewInternalApi.Batch c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> new FoodTableViewInternalApi.TableOfBatch(
                service.tableOfBatch(c.entityNo(), c.batchNo())));
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/fulfillment-of-batch")
    public ResponseEntity<?> fulfillmentOfBatch(
            @RequestBody FoodTableViewInternalApi.Batch c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given, () -> new FoodTableViewInternalApi.FulfillmentOfBatch(
                service.fulfillmentOfBatch(c.entityNo(), c.batchNo())));
    }

    @PostMapping(FoodTableViewInternalApi.ROOT + "/prepay-dining-tables")
    public ResponseEntity<?> prepayDiningTables(
            @RequestBody FoodTableViewInternalApi.Store c,
            @RequestHeader(value = InternalHttp.TOKEN_HEADER, required = false) String given) {
        return InternalServiceResponses.invoke(token, given,
                () -> service.prepayDiningTables(c.entityNo(), c.storeNo()));
    }
}
