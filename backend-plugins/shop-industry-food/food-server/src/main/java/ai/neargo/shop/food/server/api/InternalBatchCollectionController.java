package ai.neargo.shop.food.server.api;

import ai.neargo.shop.food.config.ConditionalOnFoodEnabled;
import ai.neargo.shop.food.config.FoodPersistenceConfiguration.PersistenceEnabled;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionInternalApi;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;

import org.springframework.context.annotation.Conditional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 服务身份由 food-server 的内部安全链统一核对。 */
@RestController
@ConditionalOnFoodEnabled
@Conditional(PersistenceEnabled.class)
public class InternalBatchCollectionController {
    private final IndustryBatchCollectionPort collections;

    public InternalBatchCollectionController(IndustryBatchCollectionPort collections) {
        this.collections = collections;
    }

    @PostMapping(IndustryBatchCollectionInternalApi.LIST)
    public List<IndustryBatchCollectionPort.Batch> list(@RequestBody IndustryBatchCollectionInternalApi.Query query) {
        return collections.collections(query.entityNo(), query.storeNo(), query.batchNos());
    }
}
