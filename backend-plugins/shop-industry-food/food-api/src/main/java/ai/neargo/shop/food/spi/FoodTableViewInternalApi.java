package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.TableBillVO;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.dto.TableContracts.TableViewVO;

import java.util.Set;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 桌面同步的内部接口（独立部署时网关侧的推送连接与消费者调餐饮核心，TDD-餐饮点餐事件与旁路 P3）。 */
public interface FoodTableViewInternalApi {
    String ROOT = "/internal/food/table";

    record Batch(String entityNo, String batchNo) {}

    /** 批次对应的预点单；包一层是为了空值也能原样回来。 */
    record CheckOfBatch(String checkNo) {}

    /** 先付堂食批次所在的桌；同上，空值也要能原样回来。 */
    record TableOfBatch(String tableNo) {}

    /** 批次的取餐方式；同上，空值也要能原样回来。 */
    record FulfillmentOfBatch(String fulfillment) {}

    record Store(String entityNo, String storeNo) {}

    @PostExchange(ROOT + "/access")
    TableAccessVO access(@RequestBody CartAccess access);

    @PostExchange(ROOT + "/view")
    TableViewVO view(@RequestBody CartAccess access);

    @PostExchange(ROOT + "/bill")
    TableBillVO bill(@RequestBody CartAccess access);

    @PostExchange(ROOT + "/check-of-batch")
    CheckOfBatch checkOfBatch(@RequestBody Batch request);

    @PostExchange(ROOT + "/table-of-batch")
    TableOfBatch tableOfBatch(@RequestBody Batch request);

    @PostExchange(ROOT + "/fulfillment-of-batch")
    FulfillmentOfBatch fulfillmentOfBatch(@RequestBody Batch request);

    @PostExchange(ROOT + "/prepay-dining-tables")
    Set<String> prepayDiningTables(@RequestBody Store request);
}
