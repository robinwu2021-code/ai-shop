package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.dto.CollectTenderReq;
import ai.neargo.shop.food.dto.TenderReceiptVO;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

public interface DiningTenderInternalApi {
    String ROOT = "/internal/food/tender";
    String VIEW_PATH = ROOT + "/staff/view";
    String COLLECT_PATH = ROOT + "/staff/collect";
    record View(String entity, String store, String actor, String checkNo) { }
    record Collect(String entity, String store, String actor, String checkNo, String orderNo,
            CollectTenderReq request, String key) { }
    @PostExchange(VIEW_PATH) CheckTenderVO staffTender(@RequestBody View request);
    @PostExchange(COLLECT_PATH) TenderReceiptVO staffCollect(@RequestBody Collect request);
}
