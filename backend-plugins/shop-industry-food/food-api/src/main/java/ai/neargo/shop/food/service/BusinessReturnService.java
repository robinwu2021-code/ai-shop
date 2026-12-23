package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CancelReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CreateReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerApplyReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ListReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RejectReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnSummaryVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.dto.CartAccess;
import java.util.List;

/** 退菜申请：只占住本批次的数量，不动钱也不动库存；付过钱的在批准时才退（{@link BusinessReturnApprovalService}）。 */
public interface BusinessReturnService {
    ReturnVO create(String entity,String store,String actor,String batch,CreateReq request,String key);
    ReturnVO get(String entity,String store,String number);
    ReturnVO cancel(String entity,String store,String actor,String number,CancelReq request,String key);
    PageData<ReturnSummaryVO> list(String entity,String store,ListReq request);
    /** 厨房还没处理的申请才能驳回；驳回后菜照做、应收不变，占住的数量放回。 */
    ReturnVO reject(String entity,String store,String actor,RejectReq request,String key);
    /** 厨房缺货停做 → 生成一张厨房已处理、等人批准的退菜。同一个事件、同一份数量只生成一次。 */
    void shortage(ShortageFact fact);
    /** 顾客凭扫码会话（或登录）申请退自己桌的菜，等店员批准；不需要登录。 */
    CustomerReturnVO customerApply(CartAccess access,CustomerApplyReq request,String key);
    CustomerReturnVO customerGet(CartAccess access,String returnNo);
    /** 这批点单的退菜申请单号，新的在前，都能用 {@link #customerGet} 查到。归属由调用方核过。 */
    default List<String> returnNos(String entity,String store,String batchNo) {
        return List.of();
    }
    /** 只能撤自己申请的、店里还没处理的。 */
    CustomerReturnVO customerCancel(CartAccess access,String returnNo,String key);
}
