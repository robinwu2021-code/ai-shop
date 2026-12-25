package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.service.DiningOrderService;

/** 下单模块：送单没落定的，按原请求向零售补查。恢复任务、平台处理、店员「再查一次」用同一段。 */
public final class OriginalOrderRecovery {
    private OriginalOrderRecovery() {}

    /** 按原请求补查一次下单结果；零售从来没有这张单的，标失败。回批次现在的状态。 */
    public static String recover(DiningOrderService orders, String entity, String store, String batchNo) {
        try {
            var result = orders.recoverOriginal(entity, store, batchNo);
            return result == null ? null : result.status();
        } catch (BizException absent) {
            if (absent.errorCode() != ErrorCode.NOT_FOUND || !orders.settleRejected(entity, store, batchNo))
                throw absent;
            return "FAILED";
        }
    }
}
