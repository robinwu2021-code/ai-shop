package ai.neargo.shop.spi.trade;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

/** {@link IndustryBatchCollectionPort} 在餐饮独立部署时的传输。 */
public interface IndustryBatchCollectionInternalApi {
    String LIST = "/internal/food/batch-collection/list";

    record Query(String entityNo, String storeNo, List<String> batchNos) { }

    @PostExchange(LIST)
    List<IndustryBatchCollectionPort.Batch> list(@RequestBody Query query);
}
