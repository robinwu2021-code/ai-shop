package ai.neargo.shop.food.service;

import ai.neargo.shop.common.PageData;
import java.time.Instant;
import ai.neargo.shop.food.dto.ActionLogVO;
import ai.neargo.shop.food.dto.CancelCheckReq;
import ai.neargo.shop.food.dto.CheckCancelVO;
import ai.neargo.shop.food.dto.CheckDetailVO;
import ai.neargo.shop.food.dto.CheckLinesVO;
import ai.neargo.shop.food.dto.CheckResultVO;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.CombineTablesReq;
import ai.neargo.shop.food.dto.ListCheckActionsQuery;
import ai.neargo.shop.food.dto.ListChecksQuery;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.OpenSharedCheckReq;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.OperationVO;
import ai.neargo.shop.food.dto.SaveCheckSeatsReq;
import ai.neargo.shop.food.dto.TransferCheckReq;

/** Reception and table topology; never changes the ownership of retail transactions or payments. */
public interface CheckService {
    CheckResultVO openCheck(String entityNo,String storeNo,String actorNo,OpenCheckReq req,String idempotencyKey);
    /** 订位到店开台（内部调用）：与散客开台同样先占桌、后建帐单、失败补偿，占台截止到订位时段末。排队入座直接用 {@link #openCheck}。 */
    default CheckResultVO openReservedCheck(String entity, String store, String actor, OpenCheckReq request,
            String key, Instant reservedUntil) {
        throw new UnsupportedOperationException("Atomic reservation arrival unavailable");
    }
    PageData<CheckVO> listChecks(String entityNo,String storeNo,ListChecksQuery query);
    CheckDetailVO getCheck(String entityNo,String storeNo,String checkNo);
    /** 帐单下当前归属的菜品行，带菜名与出品状态（TDD-餐饮帐单菜品行）。 */
    CheckLinesVO listLines(String entityNo,String storeNo,String checkNo);
    CheckResultVO saveSeats(String entityNo,String storeNo,String checkNo,String actorNo,SaveCheckSeatsReq req,String key);
    OperationVO clearCheck(String entityNo,String storeNo,String checkNo,String actorNo,ClearCheckReq req,String key);
    /** 作废已放台、还开着的帐单，留原因与操作人；有欠款时要写明按坏帐作废，金额记进操作记录。 */
    CheckCancelVO cancelCheck(String entityNo,String storeNo,String checkNo,String actorNo,CancelCheckReq req,String key);
    OperationResultVO transferCheck(String entityNo,String storeNo,String checkNo,String actorNo,TransferCheckReq req,String key);
    OperationResultVO combineTables(String entityNo,String storeNo,String checkNo,String actorNo,CombineTablesReq req,String key);
    CheckResultVO openSharedCheck(String entityNo,String storeNo,String tableNo,String actorNo,OpenSharedCheckReq req,String key);
    OperationResultVO getTableOperation(String entityNo,String storeNo,String operationNo);
    PageData<ActionLogVO> listActions(String entityNo,String storeNo,String checkNo,ListCheckActionsQuery query);
}
