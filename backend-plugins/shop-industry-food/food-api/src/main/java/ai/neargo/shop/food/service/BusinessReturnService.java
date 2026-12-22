package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CancelReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CreateReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ListReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RejectReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnSummaryVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;

/** Employee business return intentions reserve only local original quantities, never money or inventory. */
public interface BusinessReturnService {
    ReturnVO create(String entity,String store,String actor,String batch,CreateReq request,String key);
    ReturnVO get(String entity,String store,String number);
    ReturnVO cancel(String entity,String store,String actor,String number,CancelReq request,String key);
    PageData<ReturnSummaryVO> list(String entity,String store,ListReq request);
    /** 厨房还没处理的申请才能驳回；驳回后菜照做、应收不变，占住的数量放回。 */
    ReturnVO reject(String entity,String store,String actor,RejectReq request,String key);
    /** 厨房缺货停做 → 生成一张厨房已处理、等人批准的退菜。同一个事件、同一份数量只生成一次。 */
    void shortage(ShortageFact fact);
}
