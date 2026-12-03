package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.settle.PaymentOperationPort;

/**
 * 独立支付形态下的收银台支付操作：准备 / 发起 / 查询 / 线下确认都记在本地支付账，near-pay 还没有对应接口，本形态下线
 * （TDD-主应用只用独立支付服务 §1.1）。
 */
public class StandalonePaymentOperationPort implements PaymentOperationPort {

    @Override public PaymentOperationView prepare(PaymentOperationReq request) { throw unavailable(); }
    @Override public PaymentOperationView initiate(String operationNo) { throw unavailable(); }
    @Override public PaymentOperationView query(String operationNo) { throw unavailable(); }
    @Override public PaymentOperationView confirmOffline(OfflinePaymentReceiptReq request) { throw unavailable(); }

    private static BizException unavailable() {
        return BizException.of(ErrorCode.PAY_STANDALONE_UNAVAILABLE, "收银台支付操作");
    }
}
