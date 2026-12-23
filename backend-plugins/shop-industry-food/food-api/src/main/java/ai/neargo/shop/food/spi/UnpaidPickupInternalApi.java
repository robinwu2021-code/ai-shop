package ai.neargo.shop.food.spi;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.UnpaidPickupVO;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 店员后付外带里没收到钱的；归属、权限在调用方核过。 */
public interface UnpaidPickupInternalApi {
    String ROOT = "/internal/food/unpaid-pickups";

    record Page(String entity, String store, String actor, int page, int size) { }

    record Cancel(String entity, String store, String actor, String batchNo, long version, String reason,
            String key) { }

    @PostExchange(ROOT + "/list")
    PageData<UnpaidPickupVO> list(@RequestBody Page request);

    @PostExchange(ROOT + "/cancel")
    UnpaidPickupVO.Cancelled cancel(@RequestBody Cancel request);
}
