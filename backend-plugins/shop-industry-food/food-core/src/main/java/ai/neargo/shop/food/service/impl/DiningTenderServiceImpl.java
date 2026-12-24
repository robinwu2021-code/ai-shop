package ai.neargo.shop.food.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CheckTenderVO;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.service.DiningTenderService;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import java.util.ArrayList;
import java.util.List;

/**
 * 一桌后付的帐单（只读）：现在归这桌的后付批次各自的应收，和结帐同一段计算。收款在结帐建的门店订单上（订单改造 V2）。
 */
public class DiningTenderServiceImpl implements DiningTenderService {
    private final DiningPostpayCheckout postpay;

    public DiningTenderServiceImpl(DiningPostpayCheckout postpay) {
        this.postpay = postpay;
    }

    @Override
    public CheckTenderVO staffTender(String entity, String store, String actor, String checkNo) {
        for (var key : List.of(entity, store, actor, checkNo)) CartInputPolicy.key(key);
        var lines = new ArrayList<CheckTenderVO.Order>();
        String currency = null;
        long due = 0;
        long paid = 0;
        var owned = postpay.ownedBatches(entity, store, actor, checkNo);
        for (var batch : owned.batches()) {
            var actual = batch.order();
            if (currency != null && !currency.equals(actual.currency())) throw BizException.of(ErrorCode.CONFLICT);
            currency = actual.currency();
            if ("PAID".equals(actual.status())) paid += batch.dueMinor();
            else due += batch.dueMinor();
            lines.add(new CheckTenderVO.Order(batch.batchNo(), actual.orderNo(), actual.subOrderNo(),
                    actual.status(), actual.currency(), batch.dueMinor()));
        }
        due += owned.feeMinor();
        boolean allPaid = !lines.isEmpty() && lines.stream().allMatch(line -> "PAID".equals(line.status()));
        return new CheckTenderVO(checkNo, currency, postpay.collectable(due, currency), paid, allPaid, lines);
    }
}
