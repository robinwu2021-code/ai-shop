package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.storedvalue.dto.StoredValueRechargeVOs.RechargeVO;
import java.util.List;

/**
 * 办理储值：建单 → 店员确认收到钱 → 记收款 → 入账。确认收到钱之后只往前做，中途断了由恢复任务接着做。
 */
public interface StoredValueRechargeService {

    /** 建单，还没收钱。同一个请求号重发返回原来那张 */
    RechargeVO create(CreateCmd cmd);

    /** 确认收到现金或转账，并入账。入账没做完时返回 {@code SUBMITTED}，恢复任务会补 */
    RechargeVO receive(ReceiveCmd cmd);

    /** 没收钱的单取消 */
    RechargeVO cancel(CloseCmd cmd);

    /** 撤销一笔没用过的充值：扣回余额，冲正收款 */
    RechargeVO reverse(CloseCmd cmd);

    RechargeVO get(String entityNo, String storeNo, String rechargeNo);

    /**
     * 一家店的储值单，新的在前。
     *
     * @param memberNo 只看这位会员的；空 = 全部。没绑手机号的会员报 {@code SV_CUSTOMER_UNBOUND}
     * @param status   只看这个状态的；空 = 全部
     */
    List<RechargeVO> list(String entityNo, String storeNo, String memberNo, String status, int limit);

    /** 把停在中间的单做完；每张单独做，一张做不成不挡后面的 */
    Recovered recover(int limit);

    record CreateCmd(String entityNo, String storeNo, String operatorNo, String requestId, String planNo,
                     String customerRef, String memberNo) {
    }

    /** @param method {@code CASH} 或 {@code TRANSFER} */
    record ReceiveCmd(String entityNo, String storeNo, String operatorNo, String rechargeNo, String method,
                      long amountMinor, String note, String deviceNo) {
    }

    record CloseCmd(String entityNo, String storeNo, String operatorNo, String rechargeNo, String reason) {
    }

    /** @param stuck 超过 10 分钟还没做完的 */
    record Recovered(int done, int failed, long stuck) {
    }
}
