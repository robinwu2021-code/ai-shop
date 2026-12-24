package ai.neargo.shop.food.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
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
import java.math.BigDecimal;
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
    /** 人工再试一次缺货退菜；还是退不出对应的钱就抛原来的错误码。 */
    default void retryShortage(ShortageFact fact) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /** 这次停做的数量已经有退菜对应了。 */
    default boolean shortageSettled(ShortageFact fact) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /**
     * 从没进过厨房的批次，把剩下的数量建成一张等人批准的退菜；已有出品单时回冲突。
     * 同一条异常只建一张；没有剩余可退时回空。
     */
    default String returnUncooked(String entity,String store,String actor,String batchNo,String exceptionNo,
            String reason) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /** 这条异常转来的退菜，撤回、驳回的不算；没有回空。只读，可以在批次锁里调。 */
    default String uncookedReturn(String entity,String store,String exceptionNo) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /** @param rejected 驳回的，否则是撤回 */
    record Withdrawal(String returnNo,boolean rejected,String actorNo,java.time.Instant at,String reason) {}
    /** 这些退菜里已经撤回、驳回的。 */
    default List<Withdrawal> withdrawals(List<String> returnNos) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /**
     * 餐饮退菜在这张门店订单上发起的每一笔退款，按零售的最新结果；没退成的、要去终端退还没去的不在里面。
     *
     * @param refundNos 零售给这些退款的单号，与退款事件里的 {@code refundOrderNo} 同号
     * @param unknown 有退款发出去了还不知道结果，金额也说不准
     * @param done 已经退成的各笔金额
     * @param processing 通道还在处理的各笔金额
     */
    record OwnRefunds(List<String> refundNos,boolean unknown,List<Long> done,List<Long> processing) {}
    /** 退菜按 {@code batchNos} 和预点单（可空）找；会向零售查询，不能在事务里调。 */
    default OwnRefunds ownRefunds(String entity,String store,String storeOrderNo,List<String> batchNos,String checkNo) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /**
     * 门店订单已在别处整单退完：把这批里算在那张单上、还没开始做的菜建成一张退菜，不再退钱，批准后停做、放回库存。
     * 做过的不在里面。同一批重复调，接着上一张没停完的，不会停两次。会向零售查询，不能在事务里调。
     *
     * @param currency 那张单的币种
     */
    default RefundedStop stopRefunded(String entity,String store,String storeOrderNo,String batchNo,String currency) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /**
     * 没收到钱、已经作废的外带：把还没开始做的菜建成一张退菜，不退钱，批准后停做。做过的不在里面。
     * 同一批重复调，接着上一张没停完的，不会停两次。店员撤回过的不再停。不能在事务里调。
     */
    default RefundedStop stopWrittenOff(String entity,String store,String batchNo,String currency) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
    /**
     * @param returnNo 等批准的那张退菜；没有要停的为空
     * @param version 批准时带上
     * @param waiting 还有菜现在停不了（店员的退菜没定案、上一张还在停），之后要再试
     */
    record RefundedStop(String returnNo,Long version,boolean waiting) {}
    /**
     * 这批里算在那张门店订单上、还没上完也没停掉的菜。会向零售查询，不能在事务里调。
     *
     * @param startedQty 已经开始做、还没上的；其余的还没开始
     */
    record Unfinished(String taskNo,long version,String foodLineNo,BigDecimal qty,BigDecimal startedQty) {}
    default List<Unfinished> unfinished(String entity,String store,String storeOrderNo,String batchNo) {
        throw BizException.of(ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
    }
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
