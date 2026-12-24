package ai.neargo.shop.storedvalue.service;

import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.ConfirmVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.MyPaymentVO;
import ai.neargo.shop.storedvalue.dto.StoredValuePaymentVOs.PaymentVO;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.Recovered;
import java.util.List;

/**
 * 用储值余额付门店订单。店员发起，不扣也不冻结；顾客本人确认后：占住余额 → 订单收下 → 扣掉（不收就放开）。
 * 确认之后中途断了由恢复任务接着做。
 */
public interface StoredValuePaymentService {

    PaymentVO create(CreateCmd cmd);

    PaymentVO get(String entityNo, String storeNo, String paymentNo);

    /** 店员撤回还没确认的 */
    PaymentVO cancel(String entityNo, String storeNo, String paymentNo);

    /** 整笔退回余额。没有储值退款权限的要带店长授权单 */
    PaymentVO refund(RefundCmd cmd);

    /** 等我确认的 */
    List<MyPaymentVO> mine(String userNo);

    MyPaymentVO myPayment(String userNo, String paymentNo);

    /** @param amountMinor 顾客在页面上看到的金额，和要扣的不一样就拒绝 */
    ConfirmVO confirm(String userNo, String paymentNo, long amountMinor);

    MyPaymentVO reject(String userNo, String paymentNo);

    /** 已确认、停在中间的做完 */
    Recovered recover(int limit);

    /** @param operatorNo 员工号；授权单认的是它 */
    record RefundCmd(String entityNo, String storeNo, String operatorNo, boolean canRefund, String paymentNo,
                     String reason, String grantNo) {
    }

    /**
     * @param operatorNo 收款的员工号
     * @param scannedBy  扫会员码的登录号；{@code customerRef} 只认解析它的那个登录人，店主的登录号与员工号不同
     */
    record CreateCmd(String entityNo, String storeNo, String operatorNo, String scannedBy, String requestId,
                     String storeOrderNo, String customerRef, String memberNo, long amountMinor) {
    }
}
