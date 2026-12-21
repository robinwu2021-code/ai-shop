package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.SalesQuotaClaimSource;
import ai.neargo.shop.food.dto.SalesQuotaClaimVO;
import java.time.Instant;
import java.util.List;

/**
 * Local admission joins the caller's existing FOOD batch transaction. No core RPC belongs inside that transaction.
 * The batch owner freezes input and returned references, including an empty claim list; a frozen retry does not
 * re-evaluate newly created rules. This service deduplicates original source references, then claims every
 * overlapping active quota. It never replenishes a consumed sales limit automatically after refund.
 */
public interface SalesQuotaClaimService {
    List<SalesQuotaClaimVO> reserve(String entityNo, String storeNo, String batchNo, String orderSource,
                                  String fulfillment, List<SalesQuotaClaimSource> sources);
    List<SalesQuotaClaimVO> release(String entityNo, String storeNo, String batchNo);
    List<SalesQuotaClaimVO> consume(String entityNo, String storeNo, String batchNo);

    /**
     * 补做：占用停在「已占」超过给定时刻、而批次已经有了结果的，按批次收尾——批次已受理的转成已消耗，
     * 批次已取消或失败的释放。批次还在途的不动。返回处理了几个批次。只有本地实现提供。
     */
    default int settleStale(Instant before, int limit) {
        throw new UnsupportedOperationException();
    }
}
