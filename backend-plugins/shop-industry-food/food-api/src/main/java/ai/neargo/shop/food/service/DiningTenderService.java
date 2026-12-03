package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.dto.CollectTenderReq;
import ai.neargo.shop.food.dto.TenderReceiptVO;

/** Staff in-person settlement of a check's accepted postpay root orders, one full order at a time. */
public interface DiningTenderService {
    CheckTenderVO staffTender(String entity, String store, String actor, String checkNo);

    TenderReceiptVO staffCollect(String entity, String store, String actor, String checkNo, String orderNo,
            CollectTenderReq request, String key);
}
