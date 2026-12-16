package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.CheckTenderVO;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

public interface DiningTenderInternalApi {
    String ROOT = "/internal/food/tender";
    String VIEW_PATH = ROOT + "/staff/view";
    record View(String entity, String store, String actor, String checkNo) { }
    @PostExchange(VIEW_PATH) CheckTenderVO staffTender(@RequestBody View request);
}
