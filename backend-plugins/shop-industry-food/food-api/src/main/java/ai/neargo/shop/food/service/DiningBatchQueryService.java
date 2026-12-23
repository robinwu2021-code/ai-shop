package ai.neargo.shop.food.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CustomerBatchVO;
import ai.neargo.shop.food.dto.DiningBatchSummaryVO;
import ai.neargo.shop.food.dto.ListDiningBatchesQuery;

/** 有界的批次列表。店员列表不含订单与付款状态；顾客列表带零售订单状态，一次批量取。 */
public interface DiningBatchQueryService {
    PageData<DiningBatchSummaryVO> list(String entityNo,String storeNo,String actorNo,ListDiningBatchesQuery query);

    /** 这位顾客自己下的先付单，跨门店，新的在前；{@code size} 最大 50。 */
    default PageData<CustomerBatchVO> listMine(String buyerNo,int page,int size) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
}
